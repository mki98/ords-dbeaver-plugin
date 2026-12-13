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

/** Creates a template on an isolated context of the selected DBeaver Oracle connection. */
final class OrdsTemplateWriter {
    private OrdsTemplateWriter() { }

    static void create(DBRProgressMonitor monitor, OrdsModule module, OrdsTemplateInput input) throws DBException {
        DBSInstance instance = module.getDataSource().getDefaultInstance();
        DBCExecutionContext parent = instance.getDefaultContext(monitor, true);
        try (DBCExecutionContext context = instance.openIsolatedContext(monitor, "Create ORDS template", parent);
             JDBCSession session = (JDBCSession) context.openSession(monitor, DBCExecutionPurpose.UTIL,
                     "Create ORDS template")) {
            try {
                checkModuleAndConflict(session, module, input);
                session.setAutoCommit(false);
                try {
                    try (CallableStatement call = session.prepareCall(
                            "begin ORDS.DEFINE_TEMPLATE(p_module_name => ?, p_pattern => ?, "
                                    + "p_priority => ?, p_etag_type => ?, p_etag_query => ?, p_comments => ?); end;")) {
                        call.setString(1, module.getName());
                        call.setString(2, input.pattern());
                        call.setInt(3, input.priority());
                        call.setString(4, input.etagType());
                        call.setString(5, input.etagQuery());
                        call.setString(6, input.comments());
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
                throw writeError(e);
            }
        }
    }

    private static void checkModuleAndConflict(JDBCSession session, OrdsModule module,
                                               OrdsTemplateInput input) throws SQLException, DBException {
        try (PreparedStatement statement = session.prepareStatement(
                "select sys_context('USERENV', 'SESSION_USER') from dual");
             ResultSet rows = statement.executeQuery()) {
            if (!rows.next() || !module.getParentObject().getName().equals(rows.getString(1))) {
                throw new DBException("Connect as this schema before creating REST resources.");
            }
        }
        try (PreparedStatement statement = session.prepareStatement(
                "select name from user_ords_modules where id = ?")) {
            statement.setLong(1, module.id());
            try (ResultSet rows = statement.executeQuery()) {
                if (!rows.next() || !module.getName().equals(rows.getString(1))) {
                    throw new DBException("This ORDS module has changed. Refresh it before creating a template.");
                }
            }
        }
        try (PreparedStatement statement = session.prepareStatement(
                "select id from user_ords_templates where module_id = ? and uri_template = ?")) {
            statement.setLong(1, module.id());
            statement.setString(2, input.pattern());
            try (ResultSet rows = statement.executeQuery()) {
                if (rows.next()) {
                    throw new DBException("This module already has a template with that URI pattern. "
                            + "Choose another pattern; no template was changed.");
                }
            }
        }
    }

    private static DBException writeError(SQLException e) {
        String detail = e.getMessage();
        if (e.getErrorCode() == 1031 || detail != null && detail.contains("ORA-01031")) {
            return new DBException("Permission denied while creating the ORDS template. "
                    + "Check that the connected user can execute ORDS.DEFINE_TEMPLATE. " + detail, e);
        }
        if (e.getErrorCode() == 942 || detail != null && detail.contains("ORA-00942")) {
            return new DBException("ORDS metadata views are unavailable to this connection. "
                    + "Check that ORDS is installed and the connected user has access. " + detail, e);
        }
        return new DBException("Could not create ORDS template: " + detail, e);
    }
}
