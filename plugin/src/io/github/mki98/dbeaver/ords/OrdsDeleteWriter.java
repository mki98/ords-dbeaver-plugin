package io.github.mki98.dbeaver.ords;

import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.jkiss.dbeaver.DBException;
import org.jkiss.dbeaver.ext.oracle.model.OracleDataSource;
import org.jkiss.dbeaver.model.exec.DBCExecutionContext;
import org.jkiss.dbeaver.model.exec.DBCExecutionPurpose;
import org.jkiss.dbeaver.model.exec.jdbc.JDBCSession;
import org.jkiss.dbeaver.model.runtime.DBRProgressMonitor;
import org.jkiss.dbeaver.model.struct.DBSInstance;

/** Loads every affected descendant before calling the documented ORDS delete API. */
final class OrdsDeleteWriter {
    private OrdsDeleteWriter() { }

    static OrdsDeletePlan load(DBRProgressMonitor monitor, Object target) throws DBException {
        OracleDataSource dataSource = dataSource(target);
        DBSInstance instance = OrdsHandlerWriter.requireInstance(dataSource);
        DBCExecutionContext parent = instance.getDefaultContext(monitor, true);
        try (DBCExecutionContext context = instance.openIsolatedContext(monitor, "Review ORDS deletion", parent);
             JDBCSession session = (JDBCSession) context.openSession(monitor, DBCExecutionPurpose.UTIL,
                     "Review ORDS deletion")) {
            checkOwner(session, target);
            return read(session, target);
        } catch (SQLException e) {
            throw new DBException("Could not review ORDS deletion: " + e.getMessage(), e);
        }
    }

    static void delete(DBRProgressMonitor monitor, Object target, OrdsDeletePlan confirmed) throws DBException {
        OracleDataSource dataSource = dataSource(target);
        DBSInstance instance = OrdsHandlerWriter.requireInstance(dataSource);
        DBCExecutionContext parent = instance.getDefaultContext(monitor, true);
        try (DBCExecutionContext context = instance.openIsolatedContext(monitor, "Delete ORDS resource", parent);
             JDBCSession session = (JDBCSession) context.openSession(monitor, DBCExecutionPurpose.UTIL,
                     "Delete ORDS resource")) {
            checkOwner(session, target);
            session.setAutoCommit(false);
            try {
                OrdsDeletePlan current = read(session, target);
                if (!Objects.equals(confirmed, current)) {
                    throw new DBException("The ORDS resource or its descendants changed. Refresh (F5), review, and retry deletion.");
                }
                String sql = switch (confirmed.kind()) {
                    case MODULE -> "begin ORDS.DELETE_MODULE(p_module_name => ?); end;";
                    case TEMPLATE -> "begin ORDS.DELETE_TEMPLATE(p_module_name => ?, p_uri_template => ?); end;";
                    case HANDLER -> "begin ORDS.DELETE_HANDLER(p_module_name => ?, p_uri_template => ?, p_method => ?); end;";
                };
                try (CallableStatement call = session.prepareCall(sql)) {
                    call.setString(1, confirmed.moduleName());
                    if (confirmed.kind() != OrdsDeletePlan.Kind.MODULE) call.setString(2, confirmed.templatePattern());
                    if (confirmed.kind() == OrdsDeletePlan.Kind.HANDLER) call.setString(3, confirmed.method());
                    call.execute();
                }
                session.commit();
            } catch (SQLException | DBException e) {
                try { session.rollback(); } catch (SQLException rollbackError) { e.addSuppressed(rollbackError); }
                throw e;
            }
        } catch (SQLException e) {
            throw new DBException("Could not delete ORDS resource: " + e.getMessage() + " Refresh (F5) before retrying.", e);
        }
    }

    private static OracleDataSource dataSource(Object target) throws DBException {
        if (target instanceof OrdsModule module) return module.getDataSource();
        if (target instanceof OrdsTemplate template) return template.getDataSource();
        if (target instanceof OrdsHandler handler) return handler.getDataSource();
        throw new DBException("Select an ORDS module, template, or handler.");
    }

    private static void checkOwner(JDBCSession session, Object target) throws SQLException, DBException {
        String schema = target instanceof OrdsModule module ? module.getParentObject().getName()
                : target instanceof OrdsTemplate template ? template.getParentObject().getParentObject().getName()
                : ((OrdsHandler) target).getParentObject().getParentObject().getParentObject().getName();
        try (PreparedStatement query = session.prepareStatement("select sys_context('USERENV','SESSION_USER') from dual");
             ResultSet rows = query.executeQuery()) {
            if (!rows.next() || !schema.equals(rows.getString(1))) {
                throw new DBException("Connect as this schema before deleting REST resources.");
            }
        }
    }

    private static OrdsDeletePlan read(JDBCSession session, Object target) throws SQLException, DBException {
        OrdsModule module = target instanceof OrdsModule m ? m
                : target instanceof OrdsTemplate t ? t.getParentObject()
                : ((OrdsHandler) target).getParentObject().getParentObject();
        OrdsTemplate template = target instanceof OrdsTemplate t ? t
                : target instanceof OrdsHandler h ? h.getParentObject() : null;
        OrdsHandler handler = target instanceof OrdsHandler h ? h : null;
        List<String> lines = new ArrayList<>();
        try (PreparedStatement query = session.prepareStatement(
                "select name, uri_prefix, items_per_page, status, comments from user_ords_modules where id = ?")) {
            query.setLong(1, module.id());
            try (ResultSet rows = query.executeQuery()) {
                if (!rows.next() || !module.getName().equals(rows.getString(1))) throw stale();
                lines.add("Module: " + rows.getString(1) + "\t[" + rows.getString(2) + ", "
                        + rows.getInt(3) + ", " + rows.getString(4) + ", " + rows.getString(5) + "]");
            }
        }
        String templates = "select id, uri_template, priority, etag_type, etag_query, comments "
                + "from user_ords_templates where module_id = ? "
                + (template == null ? "" : "and id = ? ") + "order by uri_template";
        boolean foundTemplate = template == null;
        boolean foundHandler = handler == null;
        try (PreparedStatement query = session.prepareStatement(templates)) {
            query.setLong(1, module.id());
            if (template != null) query.setLong(2, template.id());
            try (ResultSet rows = query.executeQuery()) {
                while (rows.next()) {
                    long templateId = rows.getLong(1);
                    String pattern = rows.getString(2);
                    if (template != null && !template.getName().equals(pattern)) throw stale();
                    foundTemplate = true;
                    lines.add("  Template: " + pattern + "\t[" + rows.getInt(3) + ", "
                            + rows.getString(4) + ", " + rows.getString(5) + ", " + rows.getString(6) + "]");
                    String handlers = "select id, method, source_type, source, items_per_page, mimes_allowed, comments "
                            + "from user_ords_handlers where template_id = ? "
                            + (handler == null ? "" : "and id = ? ") + "order by method";
                    try (PreparedStatement handlerQuery = session.prepareStatement(handlers)) {
                        handlerQuery.setLong(1, templateId);
                        if (handler != null) handlerQuery.setLong(2, handler.id());
                        try (ResultSet handlerRows = handlerQuery.executeQuery()) {
                            while (handlerRows.next()) {
                                long handlerId = handlerRows.getLong(1);
                                String method = handlerRows.getString(2);
                                if (handler != null && !handler.getName().equals(method)) throw stale();
                                foundHandler = true;
                                lines.add("    Handler: " + method + "\t[" + handlerRows.getString(3) + ", "
                                        + handlerRows.getString(4) + ", " + handlerRows.getString(5) + ", "
                                        + handlerRows.getString(6) + ", " + handlerRows.getString(7) + "]");
                                try (PreparedStatement parameterQuery = session.prepareStatement(
                                        "select name, bind_variable_name, source_type, param_type, access_method, comments "
                                                + "from user_ords_parameters where handler_id = ? order by name")) {
                                    parameterQuery.setLong(1, handlerId);
                                    try (ResultSet parameters = parameterQuery.executeQuery()) {
                                        while (parameters.next()) {
                                            lines.add("      Parameter: " + parameters.getString(1) + "\t["
                                                    + parameters.getString(2) + ", " + parameters.getString(3) + ", "
                                                    + parameters.getString(4) + ", " + parameters.getString(5) + ", "
                                                    + parameters.getString(6) + "]");
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        if (!foundTemplate || !foundHandler) throw stale();
        OrdsDeletePlan.Kind kind = handler != null ? OrdsDeletePlan.Kind.HANDLER
                : template != null ? OrdsDeletePlan.Kind.TEMPLATE : OrdsDeletePlan.Kind.MODULE;
        return new OrdsDeletePlan(kind, handler != null ? handler.id() : template != null ? template.id() : module.id(),
                module.getName(), template == null ? null : template.getName(),
                handler == null ? null : handler.getName(), lines);
    }

    private static DBException stale() {
        return new DBException("This ORDS resource changed or is no longer accessible. Refresh (F5) before retrying.");
    }
}
