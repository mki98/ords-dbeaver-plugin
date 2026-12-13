package io.github.mki98.dbeaver.ords;

import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import org.jkiss.dbeaver.DBException;
import org.jkiss.dbeaver.model.exec.DBCExecutionContext;
import org.jkiss.dbeaver.model.exec.DBCExecutionPurpose;
import org.jkiss.dbeaver.model.exec.jdbc.JDBCSession;
import org.jkiss.dbeaver.model.runtime.DBRProgressMonitor;
import org.jkiss.dbeaver.model.struct.DBSInstance;

/** Creates modules on an isolated context of the selected DBeaver Oracle connection. */
final class OrdsModuleWriter {
    private OrdsModuleWriter() { }

    static void create(DBRProgressMonitor monitor, OrdsOracleSchema schema, OrdsModuleInput input) throws DBException {
        DBSInstance instance = schema.getDataSource().getDefaultInstance();
        DBCExecutionContext parent = instance.getDefaultContext(monitor, true);
        try (DBCExecutionContext context = instance.openIsolatedContext(monitor, "Create ORDS module", parent);
             JDBCSession session = (JDBCSession) context.openSession(monitor, DBCExecutionPurpose.UTIL,
                     "Create ORDS module")) {
            try {
                checkAccountAndConflicts(session, schema, input);
                session.setAutoCommit(false);
                try {
                    try (CallableStatement call = session.prepareCall(
                            "begin ORDS.DEFINE_MODULE(p_module_name => ?, p_base_path => ?, "
                                    + "p_items_per_page => ?, p_status => ?, p_comments => ?); end;")) {
                        call.setString(1, input.name());
                        call.setString(2, input.basePath());
                        call.setInt(3, input.itemsPerPage());
                        call.setString(4, input.status());
                        call.setString(5, input.comments());
                        call.execute();
                    }
                    session.commit();
                } catch (SQLException e) {
                    try {
                        session.rollback();
                    } catch (SQLException rollbackError) {
                        e.addSuppressed(rollbackError);
                    }
                    throw e;
                }
            } catch (SQLException e) {
                throw readError(e);
            }
        }
    }

    private static DBException readError(SQLException e) {
        String detail = e.getMessage();
        if (e.getErrorCode() == 1031 || detail != null && detail.contains("ORA-01031")) {
            return new DBException("Permission denied while creating the ORDS module. "
                    + "Check that the connected user can execute ORDS.DEFINE_MODULE. " + detail, e);
        }
        if (e.getErrorCode() == 942 || detail != null && detail.contains("ORA-00942")) {
            return new DBException("ORDS metadata views are unavailable to this connection. "
                    + "Check that ORDS is installed and the connected user has access. " + detail, e);
        }
        return new DBException("Could not create ORDS module: " + detail, e);
    }

    private static void checkAccountAndConflicts(JDBCSession session, OrdsOracleSchema schema,
                                                  OrdsModuleInput input) throws SQLException, DBException {
        try (PreparedStatement statement = session.prepareStatement(
                "select sys_context('USERENV', 'SESSION_USER') from dual");
             ResultSet rows = statement.executeQuery()) {
            if (!rows.next() || !schema.getName().equals(rows.getString(1))) {
                throw new DBException("Connect as this schema before creating REST resources.");
            }
        }
        try (PreparedStatement statement = session.prepareStatement(
                "select name, uri_prefix from user_ords_modules where name = ? or uri_prefix = ?")) {
            statement.setString(1, input.name());
            statement.setString(2, input.basePath());
            try (ResultSet rows = statement.executeQuery()) {
                if (rows.next()) {
                    throw new DBException("An ORDS module already uses this name or base path. "
                            + "Choose another value; no module was changed.");
                }
            }
        }
    }
}
