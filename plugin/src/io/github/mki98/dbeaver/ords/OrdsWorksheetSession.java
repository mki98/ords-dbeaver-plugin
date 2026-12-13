package io.github.mki98.dbeaver.ords;

import java.sql.CallableStatement;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.jkiss.dbeaver.DBException;
import org.jkiss.dbeaver.ext.oracle.model.OracleDataSource;
import org.jkiss.dbeaver.model.exec.DBCExecutionContext;
import org.jkiss.dbeaver.model.exec.DBCExecutionPurpose;
import org.jkiss.dbeaver.model.exec.jdbc.JDBCSession;
import org.jkiss.dbeaver.model.runtime.DBRProgressMonitor;
import org.jkiss.dbeaver.model.struct.DBSInstance;

/** Isolated Oracle JDBC session and execution engine for the Handler SQL worksheet. */
final class OrdsWorksheetSession {
    static final int MAX_ROWS = 1000;
    private static final int MAX_DBMS_OUTPUT_CHARS = 200_000;

    record ResultTable(List<String> columns, List<List<String>> rows, boolean truncated) { }

    record OutParamValue(String name, String value) { }

    record ExecutionResult(
            ResultTable resultTable,
            List<OutParamValue> outParams,
            List<String> dbmsOutputLines,
            String summary,
            String errorMessage,
            boolean uncommitted) { }

    private OracleDataSource activeDataSource;
    private DBCExecutionContext context;
    private JDBCSession session;
    private boolean autoCommit = false;
    private boolean uncommitted = false;

    synchronized boolean isAutoCommit() {
        return autoCommit;
    }

    synchronized boolean isUncommitted() {
        return uncommitted;
    }

    synchronized boolean isOpen() {
        try {
            return session != null && !session.isClosed();
        } catch (SQLException e) {
            return false;
        }
    }

    synchronized void setAutoCommit(boolean autoCommit) throws SQLException {
        this.autoCommit = autoCommit;
        if (session != null && !session.isClosed()) {
            session.setAutoCommit(autoCommit);
            if (autoCommit) {
                uncommitted = false;
            }
        }
    }

    synchronized void commit() throws SQLException {
        if (session != null && !session.isClosed()) {
            session.commit();
        }
        uncommitted = false;
    }

    synchronized void rollback() throws SQLException {
        if (session != null && !session.isClosed()) {
            session.rollback();
        }
        uncommitted = false;
    }

    synchronized ExecutionResult execute(DBRProgressMonitor monitor, OrdsTemplate template,
                                         List<OrdsWorksheetSql.StatementSpan> statements,
                                         Map<String, OrdsWorksheetSql.BindSpec> binds)
            throws DBException, SQLException {
        Connection conn = ensureOpen(monitor, template);
        ExecutionResult result = executeOnConnection(conn, statements, binds, autoCommit, uncommitted);
        uncommitted = result.uncommitted();
        return result;
    }

    private Connection ensureOpen(DBRProgressMonitor monitor, OrdsTemplate template) throws DBException, SQLException {
        OracleDataSource currentDs = OrdsHandlerWriter.activeDataSource(template.getDataSource());
        if (session != null) {
            boolean stale = activeDataSource != currentDs;
            if (!stale) {
                try {
                    stale = session.isClosed();
                } catch (SQLException e) {
                    stale = true;
                }
            }
            if (stale) {
                closeQuietly();
            }
        }
        if (session == null) {
            DBSInstance instance = OrdsHandlerWriter.requireInstance(currentDs);
            DBCExecutionContext parent = instance.getDefaultContext(monitor, true);
            context = instance.openIsolatedContext(monitor, "ORDS Handler Worksheet", parent);
            try {
                session = (JDBCSession) context.openSession(monitor, DBCExecutionPurpose.USER,
                        "ORDS Handler Worksheet");
                session.setAutoCommit(autoCommit);
                activeDataSource = currentDs;
                uncommitted = false;
            } catch (Throwable t) {
                closeQuietly();
                if (t instanceof DBException dbEx) throw dbEx;
                if (t instanceof SQLException sqlEx) throw sqlEx;
                throw new DBException("Could not open isolated worksheet session: " + t.getMessage(), t);
            }
        }
        return session;
    }

    synchronized void close() {
        closeQuietly();
    }

    private void closeQuietly() {
        if (session != null) {
            try {
                if (!autoCommit && !session.isClosed()) {
                    session.rollback();
                }
            } catch (Throwable ignored) {
            }
            try {
                session.close();
            } catch (Throwable ignored) {
            }
            session = null;
        }
        if (context != null) {
            try {
                context.close();
            } catch (Throwable ignored) {
            }
            context = null;
        }
        activeDataSource = null;
        uncommitted = false;
    }

    static ExecutionResult executeOnConnection(Connection connection,
                                               List<OrdsWorksheetSql.StatementSpan> statements,
                                               Map<String, OrdsWorksheetSql.BindSpec> binds,
                                               boolean autoCommit,
                                               boolean initiallyUncommitted) {
        long startNanos = System.nanoTime();
        boolean currentUncommitted = !autoCommit && initiallyUncommitted;
        ResultTable lastTable = null;
        Map<String, OutParamValue> outValues = new LinkedHashMap<>();
        List<String> logLines = new ArrayList<>();
        List<String> dbmsLines = new ArrayList<>();
        String errorMessage = null;

        boolean oracle = isOracleConnection(connection);
        if (oracle) {
            enableDbmsOutput(connection);
        }

        try {
            for (OrdsWorksheetSql.StatementSpan span : statements) {
                OrdsWorksheetSql.TransactionCommand tx = OrdsWorksheetSql.transactionCommand(span.sql());
                if (tx == OrdsWorksheetSql.TransactionCommand.COMMIT) {
                    if (autoCommit) {
                        logLines.add("Auto-Commit is enabled; COMMIT skipped.");
                    } else {
                        connection.commit();
                        currentUncommitted = false;
                        logLines.add("Commit complete.");
                    }
                    continue;
                }
                if (tx == OrdsWorksheetSql.TransactionCommand.ROLLBACK) {
                    if (autoCommit) {
                        logLines.add("Auto-Commit is enabled; ROLLBACK skipped.");
                    } else {
                        connection.rollback();
                        currentUncommitted = false;
                        logLines.add("Rollback complete.");
                    }
                    continue;
                }

                OrdsWorksheetSql.RewrittenSql rewritten = OrdsWorksheetSql.rewriteNamedBinds(span.sql());
                List<String> positional = rewritten.positionalBindNames();
                boolean needsCallable = span.plsql() || hasOutOrCursorBind(positional, binds);

                if (positional.isEmpty() && !span.plsql()) {
                    try (Statement stmt = connection.createStatement()) {
                        boolean hasRs = stmt.execute(span.sql());
                        if (hasRs) {
                            try (ResultSet rs = stmt.getResultSet()) {
                                lastTable = readResultTable(rs, MAX_ROWS);
                                logLines.add(formatRowSummary(lastTable));
                            }
                        } else {
                            int count = stmt.getUpdateCount();
                            logLines.add(count >= 0 ? count + " row(s) affected." : "Statement executed.");
                        }
                    }
                } else if (!needsCallable) {
                    try (PreparedStatement ps = connection.prepareStatement(rewritten.sql())) {
                        for (int i = 0; i < positional.size(); i++) {
                            OrdsWorksheetSql.BindSpec spec = resolveBind(positional.get(i), binds);
                            bindInput(ps, i + 1, spec);
                        }
                        boolean hasRs = ps.execute();
                        if (hasRs) {
                            try (ResultSet rs = ps.getResultSet()) {
                                lastTable = readResultTable(rs, MAX_ROWS);
                                logLines.add(formatRowSummary(lastTable));
                            }
                        } else {
                            int count = ps.getUpdateCount();
                            logLines.add(count >= 0 ? count + " row(s) affected." : "Statement executed.");
                        }
                    }
                } else {
                    try (CallableStatement call = connection.prepareCall(rewritten.sql())) {
                        for (int i = 0; i < positional.size(); i++) {
                            OrdsWorksheetSql.BindSpec spec = resolveBind(positional.get(i), binds);
                            String dir = spec.direction();
                            if ("IN".equals(dir) || "INOUT".equals(dir)) {
                                bindInput(call, i + 1, spec);
                            }
                            if ("OUT".equals(dir) || "INOUT".equals(dir)) {
                                registerOut(call, i + 1, spec);
                            }
                        }
                        boolean hasRs = call.execute();
                        if (hasRs) {
                            try (ResultSet rs = call.getResultSet()) {
                                lastTable = readResultTable(rs, MAX_ROWS);
                            }
                        }
                        for (int i = 0; i < positional.size(); i++) {
                            OrdsWorksheetSql.BindSpec spec = resolveBind(positional.get(i), binds);
                            String dir = spec.direction();
                            if ("OUT".equals(dir) || "INOUT".equals(dir)) {
                                if ("RESULTSET".equals(spec.type())) {
                                    Object cursor = call.getObject(i + 1);
                                    if (cursor instanceof ResultSet rs) {
                                        try (ResultSet closeable = rs) {
                                            lastTable = readResultTable(closeable, MAX_ROWS);
                                            outValues.put(spec.name().toUpperCase(Locale.ROOT),
                                                    new OutParamValue(spec.name(),
                                                            "<ResultSet: " + lastTable.rows().size() + " row(s)>"));
                                        }
                                    } else {
                                        outValues.put(spec.name().toUpperCase(Locale.ROOT),
                                                new OutParamValue(spec.name(), String.valueOf(cursor)));
                                    }
                                } else {
                                    String val = formatOutValue(call, i + 1, spec);
                                    outValues.put(spec.name().toUpperCase(Locale.ROOT),
                                            new OutParamValue(spec.name(), val));
                                }
                            }
                        }
                        logLines.add(span.plsql() ? "PL/SQL block executed." : "Statement executed.");
                    }
                }

                if (!autoCommit) {
                    if (OrdsWorksheetSql.isImplicitCommitDdl(span.sql())) {
                        currentUncommitted = false;
                    } else if (OrdsWorksheetSql.isDmlOrPlsql(span.sql())) {
                        currentUncommitted = true;
                    }
                }
            }
        } catch (SQLException | IllegalArgumentException e) {
            errorMessage = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        } finally {
            if (oracle) {
                drainDbmsOutput(connection, dbmsLines);
            }
        }

        long elapsedMs = Math.max(1L, (System.nanoTime() - startNanos) / 1_000_000L);
        String summary;
        if (errorMessage != null) {
            summary = "Failed after " + elapsedMs + " ms: " + errorMessage;
        } else if (logLines.isEmpty()) {
            summary = "Completed in " + elapsedMs + " ms.";
        } else {
            summary = String.join("\n", logLines) + " (" + elapsedMs + " ms)";
        }

        return new ExecutionResult(
                lastTable,
                List.copyOf(outValues.values()),
                List.copyOf(dbmsLines),
                summary,
                errorMessage,
                !autoCommit && currentUncommitted);
    }

    private static boolean hasOutOrCursorBind(List<String> positional, Map<String, OrdsWorksheetSql.BindSpec> binds) {
        for (String name : positional) {
            OrdsWorksheetSql.BindSpec spec = resolveBind(name, binds);
            if ("OUT".equals(spec.direction()) || "INOUT".equals(spec.direction()) || "RESULTSET".equals(spec.type())) {
                return true;
            }
        }
        return false;
    }

    private static OrdsWorksheetSql.BindSpec resolveBind(String name, Map<String, OrdsWorksheetSql.BindSpec> binds) {
        if (binds != null) {
            OrdsWorksheetSql.BindSpec found = binds.get(name.toUpperCase(Locale.ROOT));
            if (found != null) return found;
        }
        return new OrdsWorksheetSql.BindSpec(name, "IN", "STRING", "", true);
    }

    private static int sqlTypeFor(String paramType) {
        return switch (paramType) {
            case "INT" -> Types.INTEGER;
            case "LONG" -> Types.BIGINT;
            case "DOUBLE" -> Types.DOUBLE;
            case "BOOLEAN" -> Types.BOOLEAN;
            case "TIMESTAMP" -> Types.TIMESTAMP;
            case "RESULTSET" -> Types.REF_CURSOR;
            default -> Types.VARCHAR;
        };
    }

    private static void bindInput(PreparedStatement ps, int index, OrdsWorksheetSql.BindSpec spec) throws SQLException {
        int sqlType = sqlTypeFor(spec.type());
        String val = spec.value() == null ? "" : spec.value();
        boolean blankNonString = !"STRING".equals(spec.type()) && val.isBlank();
        if (spec.isNull() || blankNonString) {
            ps.setNull(index, sqlType);
            return;
        }
        try {
            switch (spec.type()) {
                case "INT" -> ps.setInt(index, Integer.parseInt(val.trim()));
                case "LONG" -> ps.setLong(index, Long.parseLong(val.trim()));
                case "DOUBLE" -> ps.setDouble(index, Double.parseDouble(val.trim()));
                case "BOOLEAN" -> ps.setBoolean(index, parseBoolean(val.trim()));
                case "TIMESTAMP" -> ps.setTimestamp(index, parseTimestamp(val.trim()));
                case "RESULTSET" -> ps.setNull(index, Types.REF_CURSOR);
                default -> ps.setString(index, val);
            }
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Invalid " + spec.type() + " value for bind :" + spec.name() + ": " + val, e);
        }
    }

    private static void registerOut(CallableStatement call, int index, OrdsWorksheetSql.BindSpec spec) throws SQLException {
        call.registerOutParameter(index, sqlTypeFor(spec.type()));
    }

    private static String formatOutValue(CallableStatement call, int index, OrdsWorksheetSql.BindSpec spec)
            throws SQLException {
        Object value = call.getObject(index);
        if (value == null || call.wasNull()) return "<null>";
        return String.valueOf(value);
    }

    private static boolean parseBoolean(String value) {
        if ("true".equalsIgnoreCase(value) || "1".equals(value)) return true;
        if ("false".equalsIgnoreCase(value) || "0".equals(value)) return false;
        throw new IllegalArgumentException("Expected true/false or 1/0");
    }

    private static Timestamp parseTimestamp(String value) {
        try {
            return Timestamp.valueOf(value);
        } catch (IllegalArgumentException ignored) {
        }
        try {
            return Timestamp.from(Instant.parse(value));
        } catch (Exception ignored) {
        }
        try {
            return Timestamp.from(OffsetDateTime.parse(value).toInstant());
        } catch (Exception ignored) {
        }
        try {
            return Timestamp.valueOf(LocalDateTime.parse(value));
        } catch (Exception ignored) {
        }
        return Timestamp.valueOf(LocalDate.parse(value).atStartOfDay());
    }

    private static ResultTable readResultTable(ResultSet rs, int maxRows) throws SQLException {
        ResultSetMetaData meta = rs.getMetaData();
        int colCount = meta.getColumnCount();
        List<String> columns = new ArrayList<>(colCount);
        for (int c = 1; c <= colCount; c++) {
            String label = meta.getColumnLabel(c);
            columns.add(label == null || label.isEmpty() ? meta.getColumnName(c) : label);
        }
        List<List<String>> rows = new ArrayList<>();
        boolean truncated = false;
        while (rs.next()) {
            if (rows.size() >= maxRows) {
                truncated = true;
                break;
            }
            List<String> row = new ArrayList<>(colCount);
            for (int c = 1; c <= colCount; c++) {
                Object val = rs.getObject(c);
                row.add(val == null ? "<null>" : String.valueOf(val));
            }
            rows.add(List.copyOf(row));
        }
        return new ResultTable(List.copyOf(columns), List.copyOf(rows), truncated);
    }

    private static String formatRowSummary(ResultTable table) {
        return table.rows().size() + " row(s) fetched" + (table.truncated() ? " (truncated at " + MAX_ROWS + ")." : ".");
    }

    private static boolean isOracleConnection(Connection connection) {
        try {
            String name = connection.getMetaData().getDatabaseProductName();
            return name != null && name.toLowerCase(Locale.ROOT).contains("oracle");
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void enableDbmsOutput(Connection connection) {
        try (CallableStatement call = connection.prepareCall("begin DBMS_OUTPUT.ENABLE(1000000); end;")) {
            call.execute();
        } catch (SQLException ignored) {
        }
    }

    private static void drainDbmsOutput(Connection connection, List<String> target) {
        String sql = "declare\n"
                + "  l_line varchar2(32767);\n"
                + "  l_status integer;\n"
                + "  l_out varchar2(32767);\n"
                + "  l_count integer := 0;\n"
                + "  l_more integer := 0;\n"
                + "begin\n"
                + "  loop\n"
                + "    if nvl(lengthb(l_out), 0) > 28000 then\n"
                + "      l_more := 1;\n"
                + "      exit;\n"
                + "    end if;\n"
                + "    dbms_output.get_line(l_line, l_status);\n"
                + "    exit when l_status != 0;\n"
                + "    if l_count > 0 then\n"
                + "      l_out := l_out || chr(10);\n"
                + "    end if;\n"
                + "    l_out := l_out || substrb(nvl(l_line, ''), 1, 4000);\n"
                + "    l_count := l_count + 1;\n"
                + "  end loop;\n"
                + "  ? := l_out;\n"
                + "  ? := l_more;\n"
                + "end;";
        int totalChars = 0;
        try (CallableStatement call = connection.prepareCall(sql)) {
            while (totalChars < MAX_DBMS_OUTPUT_CHARS) {
                call.registerOutParameter(1, Types.VARCHAR);
                call.registerOutParameter(2, Types.INTEGER);
                call.execute();
                String chunk = call.getString(1);
                int more = call.getInt(2);
                if (chunk != null && !chunk.isEmpty()) {
                    for (String line : chunk.split("\n", -1)) {
                        target.add(line);
                    }
                    totalChars += chunk.length();
                }
                if (more != 1) break;
            }
            if (totalChars >= MAX_DBMS_OUTPUT_CHARS) {
                target.add("[DBMS_OUTPUT truncated]");
            }
        } catch (SQLException ignored) {
        }
    }
}
