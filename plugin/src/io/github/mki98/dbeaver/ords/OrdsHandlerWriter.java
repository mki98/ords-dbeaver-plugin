package io.github.mki98.dbeaver.ords;

import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.jkiss.dbeaver.DBException;
import org.jkiss.dbeaver.ext.oracle.model.OracleDataSource;
import org.jkiss.dbeaver.model.DBPDataSource;
import org.jkiss.dbeaver.model.exec.DBCExecutionContext;
import org.jkiss.dbeaver.model.exec.DBCExecutionPurpose;
import org.jkiss.dbeaver.model.exec.jdbc.JDBCSession;
import org.jkiss.dbeaver.model.runtime.DBRProgressMonitor;
import org.jkiss.dbeaver.model.struct.DBSInstance;

/** Reads and changes handlers through an isolated context of the selected Oracle connection. */
final class OrdsHandlerWriter {
    record Snapshot(long id, OrdsHandlerInput input) { }

    private OrdsHandlerWriter() { }

    static OracleDataSource activeDataSource(OracleDataSource initial) throws DBException {
        DBPDataSource active = initial.getContainer().getDataSource();
        if (active instanceof OracleDataSource oracle) return oracle;
        throw new DBException("Oracle connection is inactive. Reconnect it, then retry Save; your editor changes remain available.");
    }

    static DBSInstance requireInstance(OracleDataSource dataSource) throws DBException {
        try {
            return activeDataSource(dataSource).getDefaultInstance();
        } catch (IllegalStateException disconnected) {
            throw new DBException("Oracle connection is inactive. Reconnect it, then retry Save; your editor changes remain available.",
                    disconnected);
        }
    }

    static Snapshot load(DBRProgressMonitor monitor, OrdsTemplate template, OrdsHandler handler) throws DBException {
        DBSInstance instance = requireInstance(template.getDataSource());
        DBCExecutionContext parent = instance.getDefaultContext(monitor, true);
        try (DBCExecutionContext context = instance.openIsolatedContext(monitor, "Read ORDS handler", parent);
             JDBCSession session = (JDBCSession) context.openSession(monitor, DBCExecutionPurpose.UTIL,
                     "Read ORDS handler")) {
            checkOwnerAndTemplate(session, template);
            return read(session, template, handler == null ? null : handler.getName());
        } catch (SQLException e) {
            throw new DBException("Could not read ORDS handler: " + e.getMessage(), e);
        }
    }

    static void save(DBRProgressMonitor monitor, OrdsTemplate template, Snapshot original,
                     OrdsHandlerInput input) throws DBException {
        DBSInstance instance = requireInstance(template.getDataSource());
        DBCExecutionContext parent = instance.getDefaultContext(monitor, true);
        try (DBCExecutionContext context = instance.openIsolatedContext(monitor, "Save ORDS handler", parent);
             JDBCSession session = (JDBCSession) context.openSession(monitor, DBCExecutionPurpose.UTIL,
                     "Save ORDS handler")) {
            checkOwnerAndTemplate(session, template);
            Snapshot current = read(session, template, original == null ? input.method() : original.input().method());
            if (original == null && current != null) {
                throw new DBException("This template already has a " + input.method() + " handler. Refresh and edit it.");
            }
            if (original != null && !Objects.equals(original, current)) {
                throw new DBException("This handler or its parameters changed in the database. Reload before saving.");
            }
            if (original != null && !original.input().method().equals(input.method())
                    && read(session, template, input.method()) != null) {
                throw new DBException("This template already has a " + input.method() + " handler.");
            }
            try {
                OrdsSourceValidator.validate(session, input.sourceType(), input.source(), input.parameters());
            } catch (SQLException e) {
                throw new DBException("Handler source did not parse: " + e.getMessage(), e);
            }
            session.setAutoCommit(false);
            try {
                if (original != null && !original.input().method().equals(input.method())) {
                    try (CallableStatement call = session.prepareCall(
                            "begin ORDS.DELETE_HANDLER(p_module_name => ?, p_uri_template => ?, p_method => ?); end;")) {
                        call.setString(1, template.getParentObject().getName());
                        call.setString(2, template.getName());
                        call.setString(3, original.input().method());
                        call.execute();
                    }
                }
                try (CallableStatement call = session.prepareCall(
                        "begin ORDS.DEFINE_HANDLER(p_module_name => ?, p_pattern => ?, p_method => ?, "
                                + "p_source_type => ?, p_source => ?, p_items_per_page => ?, "
                                + "p_mimes_allowed => ?, p_comments => ?); end;")) {
                    call.setString(1, template.getParentObject().getName());
                    call.setString(2, template.getName());
                    call.setString(3, input.method());
                    call.setString(4, input.sourceType());
                    call.setString(5, input.source());
                    if (input.itemsPerPage() == null) call.setNull(6, Types.INTEGER);
                    else call.setInt(6, input.itemsPerPage());
                    call.setString(7, input.mimesAllowed());
                    call.setString(8, input.comments());
                    call.execute();
                }
                for (OrdsParameterInput parameter : input.parameters()) {
                    try (CallableStatement call = session.prepareCall(
                            "begin ORDS.DEFINE_PARAMETER(p_module_name => ?, p_pattern => ?, p_method => ?, "
                                    + "p_name => ?, p_bind_variable_name => ?, p_source_type => ?, "
                                    + "p_param_type => ?, p_access_method => ?, p_comments => ?); end;")) {
                        call.setString(1, template.getParentObject().getName());
                        call.setString(2, template.getName());
                        call.setString(3, input.method());
                        call.setString(4, parameter.name());
                        call.setString(5, parameter.bindName());
                        call.setString(6, parameter.sourceType());
                        call.setString(7, parameter.paramType());
                        call.setString(8, parameter.accessMethod());
                        call.setString(9, parameter.comments());
                        call.execute();
                    }
                }
                session.commit();
            } catch (SQLException e) {
                try { session.rollback(); } catch (SQLException rollbackError) { e.addSuppressed(rollbackError); }
                throw e;
            }
        } catch (SQLException e) {
            throw new DBException("Could not save ORDS handler: " + e.getMessage(), e);
        }
    }

    private static void checkOwnerAndTemplate(JDBCSession session, OrdsTemplate template)
            throws SQLException, DBException {
        try (PreparedStatement statement = session.prepareStatement(
                "select sys_context('USERENV','SESSION_USER') from dual");
             ResultSet rows = statement.executeQuery()) {
            if (!rows.next() || !template.getParentObject().getParentObject().getName().equals(rows.getString(1))) {
                throw new DBException("Connect as this schema before editing REST resources.");
            }
        }
        try (PreparedStatement statement = session.prepareStatement(
                "select t.uri_template from user_ords_templates t join user_ords_modules m "
                        + "on m.id = t.module_id where t.id = ? and m.id = ? and m.name = ?")) {
            statement.setLong(1, template.id());
            statement.setLong(2, template.getParentObject().id());
            statement.setString(3, template.getParentObject().getName());
            try (ResultSet rows = statement.executeQuery()) {
                if (!rows.next() || !template.getName().equals(rows.getString(1))) {
                    throw new DBException("This ORDS template changed. Refresh it before editing handlers.");
                }
            }
        }
    }

    private static Snapshot read(JDBCSession session, OrdsTemplate template, String method) throws SQLException {
        if (method == null) return null;
        try (PreparedStatement statement = session.prepareStatement(
                "select id, method, source_type, source, items_per_page, mimes_allowed, comments "
                        + "from user_ords_handlers where template_id = ? and method = ?")) {
            statement.setLong(1, template.id());
            statement.setString(2, method);
            try (ResultSet rows = statement.executeQuery()) {
                if (!rows.next()) return null;
                long id = rows.getLong(1);
                String dbMethod = rows.getString(2);
                String sourceType = rows.getString(3);
                String source = rows.getString(4);
                int pageSize = rows.getInt(5);
                Integer page = rows.wasNull() ? null : pageSize;
                String mimes = rows.getString(6);
                String comments = rows.getString(7);
                List<OrdsParameterInput> parameters = new ArrayList<>();
                try (PreparedStatement parameterQuery = session.prepareStatement(
                        "select name, bind_variable_name, source_type, param_type, access_method, comments "
                                + "from user_ords_parameters where handler_id = ? order by name")) {
                    parameterQuery.setLong(1, id);
                    try (ResultSet parameterRows = parameterQuery.executeQuery()) {
                        while (parameterRows.next()) {
                            parameters.add(new OrdsParameterInput(parameterRows.getString(1),
                                    parameterRows.getString(2), parameterRows.getString(3),
                                    parameterRows.getString(4), parameterRows.getString(5),
                                    parameterRows.getString(6)));
                        }
                    }
                }
                return new Snapshot(id, new OrdsHandlerInput(dbMethod, sourceType, source, page,
                        mimes, comments, List.copyOf(parameters)));
            }
        }
    }
}
