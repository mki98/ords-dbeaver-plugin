package io.github.mki98.dbeaver.ords;

import java.lang.reflect.Proxy;
import java.sql.CallableStatement;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

public final class OrdsWorksheetSqlTest {
    public static void main(String[] args) throws Exception {
        testScriptSplitting();
        testStatementAtCaret();
        testBindExtractionAndRewrite();
        testBindPlanPrefill();
        testTransactionAndDdlClassification();
        testPathPlaceholders();
        testWorksheetExecutionAndTransactionState();
        testSourceValidatorDiagnostics();
        System.out.println("ORDS worksheet SQL, bind, and session tests passed");
    }

    private static void testScriptSplitting() {
        String script = """
                -- header comment
                SELECT id, name FROM items WHERE id = :id;
                INSERT INTO items (id, name) VALUES (1, 'a;b');
                DECLARE
                  v_count NUMBER;
                BEGIN
                  SELECT COUNT(*) INTO v_count FROM items;
                  :out_count := v_count;
                END;
                /
                SELECT 'done' FROM dual;
                """;
        List<OrdsWorksheetSql.StatementSpan> spans = OrdsWorksheetSql.splitStatements(script);
        assertEquals(4, spans.size(), "Expected 4 statements");
        assertTrue(!spans.get(0).plsql(), "SELECT should not be PL/SQL");
        assertTrue(spans.get(0).sql().equals("SELECT id, name FROM items WHERE id = :id"), spans.get(0).sql());
        assertTrue(spans.get(1).sql().equals("INSERT INTO items (id, name) VALUES (1, 'a;b')"), spans.get(1).sql());
        assertTrue(spans.get(2).plsql(), "DECLARE/BEGIN block must be PL/SQL");
        assertTrue(spans.get(2).sql().endsWith("END;"), "PL/SQL block keeps trailing semicolon");
        assertTrue(!spans.get(2).sql().contains("/"), "PL/SQL block strips / delimiter");
        assertTrue(spans.get(3).sql().equals("SELECT 'done' FROM dual"), spans.get(3).sql());

        String createProc = """
                CREATE OR REPLACE PROCEDURE p_test AS
                BEGIN
                  NULL;
                END;
                /
                SELECT 1 FROM dual;
                """;
        List<OrdsWorksheetSql.StatementSpan> procSpans = OrdsWorksheetSql.splitStatements(createProc);
        assertEquals(2, procSpans.size(), "Expected 2 statements for procedure + select");
        assertTrue(procSpans.get(0).plsql(), "CREATE OR REPLACE PROCEDURE must be PL/SQL");
        assertTrue(procSpans.get(0).sql().endsWith("END;"), procSpans.get(0).sql());

        String createEditionable = """
                CREATE OR REPLACE EDITIONABLE PROCEDURE p_ed AS
                BEGIN
                  NULL;
                END;
                /
                SELECT 1 FROM dual;
                """;
        List<OrdsWorksheetSql.StatementSpan> edSpans = OrdsWorksheetSql.splitStatements(createEditionable);
        assertEquals(2, edSpans.size(), "Expected 2 statements for editionable procedure + select");
        assertTrue(edSpans.get(0).plsql(), "CREATE OR REPLACE EDITIONABLE PROCEDURE must be PL/SQL");
        assertTrue(edSpans.get(0).sql().endsWith("END;"), edSpans.get(0).sql());

        String qQuoted = "SELECT q'[a;b:/c]' FROM dual; SELECT 2 FROM dual;";
        List<OrdsWorksheetSql.StatementSpan> qSpans = OrdsWorksheetSql.splitStatements(qQuoted);
        assertEquals(2, qSpans.size(), "q-quote semicolon must not split");
    }

    private static void testStatementAtCaret() {
        String script = "SELECT 1 FROM dual;\nSELECT 2 FROM dual;";
        OrdsWorksheetSql.StatementSpan first = OrdsWorksheetSql.statementAtCaret(script, 5);
        assertTrue(first != null && first.sql().contains("1"), "Caret on first statement");
        OrdsWorksheetSql.StatementSpan second = OrdsWorksheetSql.statementAtCaret(script, script.indexOf("2"));
        assertTrue(second != null && second.sql().contains("2"), "Caret on second statement");
    }

    private static void testBindExtractionAndRewrite() {
        String sql = "/* :ignored */\nSELECT ':also_ignored', :id, :NAME, :id FROM items WHERE tag = q'[:nope]' AND x = :id";
        List<String> binds = OrdsWorksheetSql.extractBinds(sql);
        assertEquals(List.of("id", "NAME"), binds, "Unique binds in order");

        OrdsWorksheetSql.RewrittenSql rewritten = OrdsWorksheetSql.rewriteNamedBinds(sql);
        assertEquals(List.of("id", "NAME", "id", "id"), rewritten.positionalBindNames(), "Positional bind occurrences");
        assertTrue(rewritten.sql().contains("':also_ignored'") && rewritten.sql().contains("q'[:nope]'"),
                "Literals preserved");
        assertTrue(rewritten.sql().endsWith("AND x = ?"), rewritten.sql());

        String plsql = "BEGIN :out_status := 201; :out_msg := 'Created ' || :name; END;";
        assertEquals(List.of("out_status", "out_msg", "name"), OrdsWorksheetSql.extractBinds(plsql),
                "PL/SQL assignment := must not be treated as bind");
        OrdsWorksheetSql.RewrittenSql rewrittenPlsql = OrdsWorksheetSql.rewriteNamedBinds(plsql);
        assertEquals("BEGIN ? := 201; ? := 'Created ' || ?; END;", rewrittenPlsql.sql(), "PL/SQL rewrite");
    }

    private static void testBindPlanPrefill() {
        List<OrdsParameterInput> params = List.of(
                new OrdsParameterInput("id", null, "URI", "INT", "IN", null),
                new OrdsParameterInput("X-Status", "status", "RESPONSE", "INT", "OUT", null));
        Map<String, OrdsWorksheetSql.BindSpec> previous = Map.of(
                "EXTRA", new OrdsWorksheetSql.BindSpec("extra", "IN", "STRING", "prev-val", false));
        List<OrdsWorksheetSql.BindSpec> plan = OrdsWorksheetSql.buildBindPlan(
                List.of("id", "status", "extra"), params, previous);
        assertEquals(3, plan.size(), "3 binds planned");
        assertEquals("IN", plan.get(0).direction(), "id direction");
        assertEquals("INT", plan.get(0).type(), "id type");
        assertEquals("OUT", plan.get(1).direction(), "status direction");
        assertEquals("INT", plan.get(1).type(), "status type");
        assertEquals("prev-val", plan.get(2).value(), "extra previous value");
    }

    private static void testTransactionAndDdlClassification() {
        assertEquals(OrdsWorksheetSql.TransactionCommand.COMMIT, OrdsWorksheetSql.transactionCommand("commit;".replace(";", "")), "commit");
        assertEquals(OrdsWorksheetSql.TransactionCommand.COMMIT, OrdsWorksheetSql.transactionCommand("-- c\nCOMMIT WORK"), "commit work");
        assertEquals(OrdsWorksheetSql.TransactionCommand.ROLLBACK, OrdsWorksheetSql.transactionCommand("ROLLBACK"), "rollback");
        assertEquals(OrdsWorksheetSql.TransactionCommand.NONE, OrdsWorksheetSql.transactionCommand("SELECT 1 FROM dual"), "select");
        assertTrue(OrdsWorksheetSql.isImplicitCommitDdl("CREATE TABLE t (x NUMBER)"), "DDL detected");
        assertTrue(!OrdsWorksheetSql.isImplicitCommitDdl("INSERT INTO t VALUES (1)"), "DML not DDL");
        assertTrue(OrdsWorksheetSql.isDmlOrPlsql("INSERT INTO t VALUES (1)"), "DML detected");
        assertTrue(OrdsWorksheetSql.isDmlOrPlsql("BEGIN NULL; END;"), "PL/SQL detected");
    }

    private static void testPathPlaceholders() {
        assertEquals(List.of("id", "child_id"),
                OrdsWorksheetSql.extractPathPlaceholders("items/:id/sub/:child_id/:id"),
                "Path placeholders extracted in order");
        assertEquals(List.of(), OrdsWorksheetSql.extractPathPlaceholders("items/"), "No placeholders");
    }

    private static void testWorksheetExecutionAndTransactionState() {
        AtomicBoolean autoCommit = new AtomicBoolean(false);
        AtomicInteger commits = new AtomicInteger();
        AtomicInteger rollbacks = new AtomicInteger();
        Map<Integer, Object> boundParams = new HashMap<>();

        DatabaseMetaData metaData = (DatabaseMetaData) Proxy.newProxyInstance(
                DatabaseMetaData.class.getClassLoader(),
                new Class<?>[] {DatabaseMetaData.class},
                (p, m, a) -> "getDatabaseProductName".equals(m.getName()) ? "MockDB" : null);

        ResultSetMetaData rsMeta = (ResultSetMetaData) Proxy.newProxyInstance(
                ResultSetMetaData.class.getClassLoader(),
                new Class<?>[] {ResultSetMetaData.class},
                (p, m, a) -> switch (m.getName()) {
                    case "getColumnCount" -> 2;
                    case "getColumnLabel", "getColumnName" -> ((int) a[0]) == 1 ? "ID" : "NAME";
                    default -> null;
                });

        AtomicInteger rowIdx = new AtomicInteger(-1);
        ResultSet rs = (ResultSet) Proxy.newProxyInstance(
                ResultSet.class.getClassLoader(),
                new Class<?>[] {ResultSet.class},
                (p, m, a) -> switch (m.getName()) {
                    case "getMetaData" -> rsMeta;
                    case "next" -> rowIdx.incrementAndGet() == 0;
                    case "getObject" -> ((int) a[0]) == 1 ? 42 : "Widget";
                    case "close" -> null;
                    default -> null;
                });

        PreparedStatement ps = (PreparedStatement) Proxy.newProxyInstance(
                PreparedStatement.class.getClassLoader(),
                new Class<?>[] {PreparedStatement.class},
                (p, m, a) -> switch (m.getName()) {
                    case "setInt", "setString", "setObject" -> {
                        boundParams.put((Integer) a[0], a[1]);
                        yield null;
                    }
                    case "execute" -> true;
                    case "getResultSet" -> rs;
                    case "close" -> null;
                    default -> null;
                });

        Map<Integer, Integer> registeredOut = new LinkedHashMap<>();
        CallableStatement call = (CallableStatement) Proxy.newProxyInstance(
                CallableStatement.class.getClassLoader(),
                new Class<?>[] {CallableStatement.class},
                (p, m, a) -> switch (m.getName()) {
                    case "setString", "setInt" -> {
                        boundParams.put((Integer) a[0], a[1]);
                        yield null;
                    }
                    case "registerOutParameter" -> {
                        registeredOut.put((Integer) a[0], (Integer) a[1]);
                        yield null;
                    }
                    case "execute" -> false;
                    case "getObject" -> ((int) a[0]) == 1 ? 201 : null;
                    case "wasNull" -> false;
                    case "close" -> null;
                    default -> null;
                });

        Statement plainStmt = (Statement) Proxy.newProxyInstance(
                Statement.class.getClassLoader(),
                new Class<?>[] {Statement.class},
                (p, m, a) -> switch (m.getName()) {
                    case "execute" -> false;
                    case "getUpdateCount" -> 1;
                    case "close" -> null;
                    default -> null;
                });

        Connection conn = (Connection) Proxy.newProxyInstance(
                Connection.class.getClassLoader(),
                new Class<?>[] {Connection.class},
                (p, m, a) -> switch (m.getName()) {
                    case "getMetaData" -> metaData;
                    case "getAutoCommit" -> autoCommit.get();
                    case "setAutoCommit" -> {
                        autoCommit.set((Boolean) a[0]);
                        yield null;
                    }
                    case "commit" -> {
                        commits.incrementAndGet();
                        yield null;
                    }
                    case "rollback" -> {
                        rollbacks.incrementAndGet();
                        yield null;
                    }
                    case "prepareStatement" -> ps;
                    case "prepareCall" -> call;
                    case "createStatement" -> plainStmt;
                    case "isClosed" -> false;
                    default -> null;
                });

        // 1. SELECT with :id bind
        OrdsWorksheetSession.ExecutionResult selectResult = OrdsWorksheetSession.executeOnConnection(
                conn,
                OrdsWorksheetSql.splitStatements("SELECT id, name FROM items WHERE id = :id;"),
                Map.of("ID", new OrdsWorksheetSql.BindSpec("id", "IN", "INT", "42", false)),
                false,
                false);
        assertTrue(selectResult.errorMessage() == null, "No error on select");
        assertEquals(42, boundParams.get(1), "Bind :id bound as integer 42");
        assertTrue(selectResult.resultTable() != null && selectResult.resultTable().rows().size() == 1, "1 row returned");
        assertEquals("Widget", selectResult.resultTable().rows().get(0).get(1), "Row value");
        assertTrue(!selectResult.uncommitted(), "SELECT leaves uncommitted false");

        // 2. DML sets uncommitted=true, then explicit COMMIT clears it
        OrdsWorksheetSession.ExecutionResult dmlResult = OrdsWorksheetSession.executeOnConnection(
                conn,
                OrdsWorksheetSql.splitStatements("INSERT INTO items VALUES (1, 'x');"),
                Map.of(),
                false,
                false);
        assertTrue(dmlResult.uncommitted(), "DML sets uncommitted=true in manual commit");

        OrdsWorksheetSession.ExecutionResult commitResult = OrdsWorksheetSession.executeOnConnection(
                conn,
                OrdsWorksheetSql.splitStatements("COMMIT;"),
                Map.of(),
                false,
                dmlResult.uncommitted());
        assertEquals(1, commits.get(), "Explicit COMMIT invoked connection.commit()");
        assertTrue(!commitResult.uncommitted(), "COMMIT clears uncommitted");

        // 3. PL/SQL block with OUT parameter
        OrdsWorksheetSession.ExecutionResult plsqlResult = OrdsWorksheetSession.executeOnConnection(
                conn,
                OrdsWorksheetSql.splitStatements("BEGIN :status := 201; END;"),
                Map.of("STATUS", new OrdsWorksheetSql.BindSpec("status", "OUT", "INT", "", false)),
                false,
                false);
        assertEquals(Types.INTEGER, registeredOut.get(1), "OUT bind registered as INTEGER");
        assertEquals(1, plsqlResult.outParams().size(), "1 OUT param returned");
        assertEquals("201", plsqlResult.outParams().get(0).value(), "OUT param value read back");
        assertTrue(plsqlResult.uncommitted(), "PL/SQL marks uncommitted=true in manual commit");

        // 4. Explicit ROLLBACK clears uncommitted
        OrdsWorksheetSession.ExecutionResult rbResult = OrdsWorksheetSession.executeOnConnection(
                conn,
                OrdsWorksheetSql.splitStatements("ROLLBACK;"),
                Map.of(),
                false,
                plsqlResult.uncommitted());
        assertEquals(1, rollbacks.get(), "Explicit ROLLBACK invoked connection.rollback()");
        assertTrue(!rbResult.uncommitted(), "ROLLBACK clears uncommitted");

        // 5. Explicit COMMIT/ROLLBACK with autoCommit=true must not invoke connection.commit()/rollback()
        OrdsWorksheetSession.executeOnConnection(
                conn,
                OrdsWorksheetSql.splitStatements("COMMIT; ROLLBACK;"),
                Map.of(),
                true,
                false);
        assertEquals(1, commits.get(), "Auto-commit skips explicit connection.commit()");
        assertEquals(1, rollbacks.get(), "Auto-commit skips explicit connection.rollback()");
    }

    private static void testSourceValidatorDiagnostics() {
        List<OrdsParameterInput> numeric = List.of(
                new OrdsParameterInput("code_status", "code_status", "RESPONSE", "INT", "OUT", null));

        // Valid SQL/PLSQL returns no local diagnostics
        assertTrue(OrdsSourceValidator.diagnoseLocal("json/collection", "SELECT 1 FROM dual", List.of()).isEmpty(),
                "Valid SELECT should have no local diagnostics");
        assertTrue(OrdsSourceValidator.diagnoseLocal("plsql/block", "BEGIN :code_status := 200; END;", numeric).isEmpty(),
                "Valid PL/SQL should have no local diagnostics");

        // Invalid starting keyword
        List<OrdsSourceValidator.ValidationDiagnostic> badVerb =
                OrdsSourceValidator.diagnoseLocal("json/collection", "SELCT 1 FROM dual", List.of());
        assertEquals(1, badVerb.size(), "Expected 1 diagnostic for SELCT");
        assertEquals(0, badVerb.get(0).offset(), "SELCT offset");
        assertEquals(5, badVerb.get(0).length(), "SELCT length");

        List<OrdsSourceValidator.ValidationDiagnostic> badPlsql =
                OrdsSourceValidator.diagnoseLocal("plsql/block", "SELECT 1 FROM dual", List.of());
        assertEquals(1, badPlsql.size(), "Expected 1 diagnostic for SELECT in plsql/block");

        // Unclosed literal / comment / parens
        assertEquals(1, OrdsSourceValidator.diagnoseLocal("json/collection", "SELECT 'abc FROM dual", List.of()).size(),
                "Unclosed literal");
        assertEquals(1, OrdsSourceValidator.diagnoseLocal("json/collection", "SELECT /* open", List.of()).size(),
                "Unclosed comment");
        assertEquals(1, OrdsSourceValidator.diagnoseLocal("json/collection", "SELECT (1 FROM dual", List.of()).size(),
                "Unclosed paren");

        // Numeric parameter quoted assignment
        List<OrdsSourceValidator.ValidationDiagnostic> badNumeric = OrdsSourceValidator.diagnoseLocal(
                "plsql/block", "BEGIN\n  :code_status := '200';\nEND;", numeric);
        assertEquals(1, badNumeric.size(), "Expected quoted numeric assignment diagnostic");
        assertEquals(2, badNumeric.get(0).line(), "Numeric diagnostic line");

        // LAST_ERROR_POSITION token span calculation (e.g. misspelled FORM)
        String badFormSql = "SELECT id FORM items";
        int formOffset = badFormSql.indexOf("FORM");
        OrdsSourceValidator.ValidationDiagnostic formDiag = OrdsSourceValidator.diagnosticFromOracleError(
                badFormSql, formOffset, "ORA-00923: FROM keyword not found where expected");
        assertEquals(formOffset, formDiag.offset(), "FORM offset");
        assertEquals(4, formDiag.length(), "FORM token length");
        assertEquals(1, formDiag.line(), "FORM line");

        // ORA-06550 line/column parsing
        String plsqlSrc = "BEGIN\n  unknown_proc;\nEND;";
        OrdsSourceValidator.ValidationDiagnostic ora6550 = OrdsSourceValidator.diagnosticFromOracleError(
                plsqlSrc, 0, "ORA-06550: line 2, column 3:\nPLS-00201: identifier 'UNKNOWN_PROC' must be declared");
        assertEquals(2, ora6550.line(), "ORA-06550 line");
        assertEquals(3, ora6550.column(), "ORA-06550 column");
        assertEquals(plsqlSrc.indexOf("unknown_proc"), ora6550.offset(), "ORA-06550 offset");
        assertEquals("unknown_proc".length(), ora6550.length(), "ORA-06550 token length");

        // Mock Connection test for OrdsSourceValidator.diagnose(...)
        List<String> capturedCallSql = new ArrayList<>();
        CallableStatement diagCall = (CallableStatement) Proxy.newProxyInstance(
                CallableStatement.class.getClassLoader(),
                new Class<?>[] {CallableStatement.class},
                (p, m, a) -> switch (m.getName()) {
                    case "setCharacterStream", "registerOutParameter", "close" -> null;
                    case "execute" -> false;
                    case "getInt" -> ((int) a[0]) == 2 ? badFormSql.indexOf("FORM") : 0;
                    case "getString" -> ((int) a[0]) == 3 ? "ORA-00923: FROM keyword not found where expected" : null;
                    default -> null;
                });
        Connection diagConn = (Connection) Proxy.newProxyInstance(
                Connection.class.getClassLoader(),
                new Class<?>[] {Connection.class},
                (p, m, a) -> {
                    if ("prepareCall".equals(m.getName())) {
                        capturedCallSql.add((String) a[0]);
                        return diagCall;
                    }
                    return null;
                });
        List<OrdsSourceValidator.ValidationDiagnostic> liveDiags = OrdsSourceValidator.diagnose(
                diagConn, "json/collection", badFormSql, List.of());
        assertEquals(1, capturedCallSql.size(), "Expected 1 prepareCall invocation");
        long placeholderCount = capturedCallSql.get(0).chars().filter(ch -> ch == '?').count();
        assertEquals(3L, placeholderCount, "DBMS_SQL.PARSE wrapper must have exactly 3 ? placeholders");
        assertEquals(1, liveDiags.size(), "Expected 1 live diagnostic");
        assertEquals(badFormSql.indexOf("FORM"), liveDiags.get(0).offset(), "Live diagnostic offset");
        assertEquals(4, liveDiags.get(0).length(), "Live diagnostic length");

        // Regression test: ORA-00904 "TOS_CHAR": invalid identifier at LAST_ERROR_POSITION + trailing ';' stripping
        String tosCharSql = "SELECT tos_char(sysdate, 'YYYY') FROM dual;";
        int tosCharOffset = tosCharSql.indexOf("tos_char");
        List<String> capturedTosSql = new ArrayList<>();
        CallableStatement tosCall = (CallableStatement) Proxy.newProxyInstance(
                CallableStatement.class.getClassLoader(),
                new Class<?>[] {CallableStatement.class},
                (p, m, a) -> switch (m.getName()) {
                    case "setCharacterStream" -> {
                        java.io.Reader reader = (java.io.Reader) a[1];
                        char[] buf = new char[(int) a[2]];
                        int read = reader.read(buf);
                        capturedTosSql.add(new String(buf, 0, Math.max(0, read)));
                        yield null;
                    }
                    case "registerOutParameter", "close" -> null;
                    case "execute" -> false;
                    case "getInt" -> ((int) a[0]) == 2 ? tosCharOffset : 0;
                    case "getString" -> ((int) a[0]) == 3 ? "ORA-00904: \"TOS_CHAR\": invalid identifier" : null;
                    default -> null;
                });
        Connection tosConn = (Connection) Proxy.newProxyInstance(
                Connection.class.getClassLoader(),
                new Class<?>[] {Connection.class},
                (p, m, a) -> "prepareCall".equals(m.getName()) ? tosCall : null);
        List<OrdsSourceValidator.ValidationDiagnostic> tosDiags = OrdsSourceValidator.diagnose(
                tosConn, "json/collection", tosCharSql, List.of());
        assertEquals(1, capturedTosSql.size(), "Expected 1 parsed SQL string");
        assertTrue(!capturedTosSql.get(0).endsWith(";"), "Trailing semicolon must be stripped before DBMS_SQL.PARSE");
        assertEquals(1, tosDiags.size(), "Expected 1 diagnostic for tos_char");
        assertEquals(tosCharOffset, tosDiags.get(0).offset(), "tos_char offset");
        assertEquals("tos_char".length(), tosDiags.get(0).length(), "tos_char token length");

        // Verify describe_columns3 presence for query types and omission for plsql/block
        for (String queryType : List.of("json/collection", "json/item", "csv/query", "collection/query")) {
            List<String> diagSql = new ArrayList<>();
            Connection qDiagConn = (Connection) Proxy.newProxyInstance(
                    Connection.class.getClassLoader(),
                    new Class<?>[] {Connection.class},
                    (p, m, a) -> {
                        if ("prepareCall".equals(m.getName())) {
                            diagSql.add((String) a[0]);
                            return tosCall;
                        }
                        return null;
                    });
            List<OrdsSourceValidator.ValidationDiagnostic> qDiags = OrdsSourceValidator.diagnose(
                    qDiagConn, queryType, "SELECT TO_DCHAR(sysdate, 'YYYY') FROM dual;", List.of());
            assertEquals(1, diagSql.size(), "Expected 1 prepareCall for " + queryType);
            assertTrue(diagSql.get(0).contains("dbms_sql.describe_columns3"),
                    "diagnose() must include describe_columns3 for " + queryType);
            assertEquals(3L, diagSql.get(0).chars().filter(ch -> ch == '?').count(),
                    "diagnose() must have 3 ? placeholders for " + queryType);
            assertEquals(1, qDiags.size(), "Expected 1 diagnostic for " + queryType);

            List<String> valSql = new ArrayList<>();
            CallableStatement failingValCall = (CallableStatement) Proxy.newProxyInstance(
                    CallableStatement.class.getClassLoader(),
                    new Class<?>[] {CallableStatement.class},
                    (p, m, a) -> switch (m.getName()) {
                        case "setCharacterStream", "close" -> null;
                        case "execute" -> throw new java.sql.SQLException("ORA-00904: \"TO_DCHAR\": invalid identifier", "42000", 904);
                        default -> null;
                    });
            Connection qValConn = (Connection) Proxy.newProxyInstance(
                    Connection.class.getClassLoader(),
                    new Class<?>[] {Connection.class},
                    (p, m, a) -> {
                        if ("prepareCall".equals(m.getName())) {
                            valSql.add((String) a[0]);
                            return failingValCall;
                        }
                        return null;
                    });
            boolean threwOra904 = false;
            try {
                OrdsSourceValidator.validate(qValConn, queryType, "SELECT TO_DCHAR(sysdate, 'YYYY') FROM dual;", List.of());
            } catch (java.sql.SQLException expected) {
                threwOra904 = expected.getMessage().contains("ORA-00904") && expected.getMessage().contains("TO_DCHAR");
            }
            assertTrue(threwOra904, "validate() must rethrow ORA-00904 TO_DCHAR for " + queryType);
            assertEquals(1, valSql.size(), "Expected 1 validate prepareCall for " + queryType);
            assertTrue(valSql.get(0).contains("dbms_sql.describe_columns3"),
                    "validate() must include describe_columns3 for " + queryType);
        }

        // Verify plsql/block omits describe_columns3 in both validate() and diagnose()
        List<String> plsqlDiagSql = new ArrayList<>();
        CallableStatement plsqlOkCall = (CallableStatement) Proxy.newProxyInstance(
                CallableStatement.class.getClassLoader(),
                new Class<?>[] {CallableStatement.class},
                (p, m, a) -> switch (m.getName()) {
                    case "setCharacterStream", "registerOutParameter", "close" -> null;
                    case "execute" -> false;
                    case "getInt" -> 0;
                    case "getString" -> null;
                    default -> null;
                });
        Connection plsqlConn = (Connection) Proxy.newProxyInstance(
                Connection.class.getClassLoader(),
                new Class<?>[] {Connection.class},
                (p, m, a) -> {
                    if ("prepareCall".equals(m.getName())) {
                        plsqlDiagSql.add((String) a[0]);
                        return plsqlOkCall;
                    }
                    return null;
                });
        try {
            OrdsSourceValidator.validate(plsqlConn, "plsql/block", "BEGIN NULL; END;", List.of());
        } catch (java.sql.SQLException unexpected) {
            throw new AssertionError("Valid plsql/block should not throw", unexpected);
        }
        assertTrue(OrdsSourceValidator.diagnose(plsqlConn, "plsql/block", "BEGIN NULL; END;", List.of()).isEmpty(),
                "Valid plsql/block diagnose should be empty");
        assertEquals(2, plsqlDiagSql.size(), "Expected 2 prepareCalls for plsql/block");
        assertTrue(!plsqlDiagSql.get(0).contains("describe_columns3") && !plsqlDiagSql.get(1).contains("describe_columns3"),
                "plsql/block must omit describe_columns3");
    }

    private static void assertTrue(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static void assertEquals(Object expected, Object actual, String message) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError(message + " (expected=" + expected + ", actual=" + actual + ")");
        }
    }
}
