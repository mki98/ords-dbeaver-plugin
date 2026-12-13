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
import org.jkiss.dbeaver.model.exec.DBCExecutionContext;
import org.jkiss.dbeaver.model.exec.DBCExecutionPurpose;
import org.jkiss.dbeaver.model.exec.jdbc.JDBCSession;
import org.jkiss.dbeaver.model.runtime.DBRProgressMonitor;
import org.jkiss.dbeaver.model.struct.DBSInstance;

/** Redefines a parent and restores its complete ORDS subtree in one transaction. */
final class OrdsHierarchyEditor {
    record HandlerRow(long id, OrdsHandlerInput input) { }
    record TemplateRow(long id, OrdsTemplateInput input, List<HandlerRow> handlers) {
        TemplateRow { handlers = List.copyOf(handlers); }
    }
    record Snapshot(long moduleId, OrdsModuleInput module, List<TemplateRow> templates) {
        Snapshot { templates = List.copyOf(templates); }
    }

    private OrdsHierarchyEditor() { }

    static Snapshot load(DBRProgressMonitor monitor, OrdsModule module) throws DBException {
        DBSInstance instance = OrdsHandlerWriter.requireInstance(module.getDataSource());
        DBCExecutionContext parent = instance.getDefaultContext(monitor, true);
        try (DBCExecutionContext context = instance.openIsolatedContext(monitor, "Read ORDS hierarchy", parent);
             JDBCSession session = (JDBCSession) context.openSession(monitor, DBCExecutionPurpose.UTIL,
                     "Read ORDS hierarchy")) {
            checkOwner(session, module);
            return read(session, module);
        } catch (SQLException e) {
            throw new DBException("Could not read ORDS hierarchy: " + e.getMessage(), e);
        }
    }

    static void saveModule(DBRProgressMonitor monitor, OrdsModule module, Snapshot original,
                           OrdsModuleInput input) throws DBException {
        save(monitor, module, original, null, input, null);
    }

    static void saveTemplate(DBRProgressMonitor monitor, OrdsTemplate template, Snapshot original,
                             OrdsTemplateInput input) throws DBException {
        save(monitor, template.getParentObject(), original, template, null, input);
    }

    private static void save(DBRProgressMonitor monitor, OrdsModule module, Snapshot original,
                             OrdsTemplate template, OrdsModuleInput moduleInput,
                             OrdsTemplateInput templateInput) throws DBException {
        DBSInstance instance = OrdsHandlerWriter.requireInstance(module.getDataSource());
        DBCExecutionContext parent = instance.getDefaultContext(monitor, true);
        try (DBCExecutionContext context = instance.openIsolatedContext(monitor, "Edit ORDS hierarchy", parent);
             JDBCSession session = (JDBCSession) context.openSession(monitor, DBCExecutionPurpose.UTIL,
                     "Edit ORDS hierarchy")) {
            checkOwner(session, module);
            session.setAutoCommit(false);
            try {
                Snapshot current;
                try { current = read(session, module); }
                catch (DBException stale) { throw new OrdsConflictException(stale.getMessage()); }
                if (!Objects.equals(current, original)) {
                    throw new OrdsConflictException("This module or a descendant changed in the database. No changes were made.");
                }
                if (template == null) {
                    checkModuleConflict(session, module.id(), moduleInput);
                    boolean renamed = !original.module().name().equals(moduleInput.name())
                            || !original.module().basePath().equals(moduleInput.basePath());
                    if (renamed) renameModule(session, original.module(), moduleInput);
                    boolean propertiesChanged = original.module().itemsPerPage() != moduleInput.itemsPerPage()
                            || !Objects.equals(original.module().status(), moduleInput.status())
                            || !Objects.equals(original.module().comments(), moduleInput.comments());
                    if (propertiesChanged) {
                        defineModule(session, moduleInput);
                        for (TemplateRow child : original.templates()) {
                            defineTemplate(session, moduleInput.name(), child.input());
                            restoreHandlers(session, moduleInput.name(), child, child.input().pattern());
                        }
                    }
                } else {
                    TemplateRow selected = original.templates().stream()
                            .filter(row -> row.id() == template.id()).findFirst()
                            .orElseThrow(() -> new DBException("This template changed. Refresh (F5) before editing."));
                    checkTemplateConflict(session, module.id(), template.id(), templateInput.pattern());
                    defineTemplate(session, module.getName(), templateInput);
                    restoreHandlers(session, module.getName(), selected, templateInput.pattern());
                    if (!selected.input().pattern().equals(templateInput.pattern())) {
                        deleteTemplate(session, module.getName(), selected.input().pattern());
                    }
                }
                session.commit();
            } catch (SQLException | DBException e) {
                try { session.rollback(); } catch (SQLException rollbackError) { e.addSuppressed(rollbackError); }
                throw e;
            }
        } catch (SQLException e) {
            throw new DBException("Could not edit ORDS hierarchy: " + e.getMessage()
                    + ". Refresh (F5) before retrying.", e);
        }
    }

    private static void checkOwner(JDBCSession session, OrdsModule module) throws SQLException, DBException {
        try (PreparedStatement query = session.prepareStatement("select sys_context('USERENV','SESSION_USER') from dual");
             ResultSet rows = query.executeQuery()) {
            if (!rows.next() || !module.getParentObject().getName().equals(rows.getString(1))) {
                throw new DBException("Connect as this schema before editing REST resources.");
            }
        }
    }

    private static void checkModuleConflict(JDBCSession session, long moduleId, OrdsModuleInput input)
            throws SQLException, DBException {
        try (PreparedStatement query = session.prepareStatement(
                "select id from user_ords_modules where (name = ? or uri_prefix = ?) and id <> ?")) {
            query.setString(1, input.name());
            query.setString(2, input.basePath());
            query.setLong(3, moduleId);
            try (ResultSet rows = query.executeQuery()) {
                if (rows.next()) throw new DBException("Another module uses this name or base path. No changes were made.");
            }
        }
    }

    private static void checkTemplateConflict(JDBCSession session, long moduleId, long templateId,
                                              String pattern) throws SQLException, DBException {
        try (PreparedStatement query = session.prepareStatement(
                "select id from user_ords_templates where module_id = ? and uri_template = ? and id <> ?")) {
            query.setLong(1, moduleId);
            query.setString(2, pattern);
            query.setLong(3, templateId);
            try (ResultSet rows = query.executeQuery()) {
                if (rows.next()) throw new DBException("Another template uses this URI pattern. No changes were made.");
            }
        }
    }

    private static void renameModule(JDBCSession session, OrdsModuleInput oldInput,
                                     OrdsModuleInput newInput) throws SQLException {
        try (CallableStatement call = session.prepareCall("begin ORDS.RENAME_MODULE("
                + "p_module_name => ?, p_new_name => ?, p_new_base_path => ?); end;")) {
            call.setString(1, oldInput.name());
            call.setString(2, oldInput.name().equals(newInput.name()) ? null : newInput.name());
            call.setString(3, oldInput.basePath().equals(newInput.basePath()) ? null : newInput.basePath());
            call.execute();
        }
    }

    private static void deleteTemplate(JDBCSession session, String moduleName, String pattern)
            throws SQLException {
        try (CallableStatement call = session.prepareCall("begin ORDS.DELETE_TEMPLATE("
                + "p_module_name => ?, p_uri_template => ?); end;")) {
            call.setString(1, moduleName);
            call.setString(2, pattern);
            call.execute();
        }
    }

    private static Snapshot read(JDBCSession session, OrdsModule module) throws SQLException, DBException {
        OrdsModuleInput moduleInput;
        try (PreparedStatement query = session.prepareStatement(
                "select name, uri_prefix, items_per_page, status, comments from user_ords_modules where id = ?")) {
            query.setLong(1, module.id());
            try (ResultSet rows = query.executeQuery()) {
                if (!rows.next() || !module.getName().equals(rows.getString(1))) {
                    throw new DBException("This module changed or disappeared. Refresh (F5) before editing.");
                }
                moduleInput = new OrdsModuleInput(rows.getString(1), rows.getString(2), rows.getInt(3),
                        rows.getString(4), rows.getString(5));
            }
        }
        List<TemplateRow> templates = new ArrayList<>();
        try (PreparedStatement query = session.prepareStatement(
                "select id, uri_template, priority, etag_type, etag_query, comments "
                        + "from user_ords_templates where module_id = ? order by uri_template")) {
            query.setLong(1, module.id());
            try (ResultSet rows = query.executeQuery()) {
                while (rows.next()) {
                    long templateId = rows.getLong(1);
                    OrdsTemplateInput input = new OrdsTemplateInput(rows.getString(2), rows.getInt(3),
                            rows.getString(4), rows.getString(5), rows.getString(6));
                    templates.add(new TemplateRow(templateId, input, readHandlers(session, templateId)));
                }
            }
        }
        return new Snapshot(module.id(), moduleInput, templates);
    }

    private static List<HandlerRow> readHandlers(JDBCSession session, long templateId) throws SQLException {
        List<HandlerRow> handlers = new ArrayList<>();
        try (PreparedStatement query = session.prepareStatement(
                "select id, method, source_type, source, items_per_page, mimes_allowed, comments "
                        + "from user_ords_handlers where template_id = ? order by method")) {
            query.setLong(1, templateId);
            try (ResultSet rows = query.executeQuery()) {
                while (rows.next()) {
                    long handlerId = rows.getLong(1);
                    int page = rows.getInt(5);
                    Integer pageSize = rows.wasNull() ? null : page;
                    List<OrdsParameterInput> parameters = new ArrayList<>();
                    try (PreparedStatement parameterQuery = session.prepareStatement(
                            "select name, bind_variable_name, source_type, param_type, access_method, comments "
                                    + "from user_ords_parameters where handler_id = ? order by name")) {
                        parameterQuery.setLong(1, handlerId);
                        try (ResultSet parameterRows = parameterQuery.executeQuery()) {
                            while (parameterRows.next()) parameters.add(new OrdsParameterInput(
                                    parameterRows.getString(1), parameterRows.getString(2),
                                    parameterRows.getString(3), parameterRows.getString(4),
                                    parameterRows.getString(5), parameterRows.getString(6)));
                        }
                    }
                    handlers.add(new HandlerRow(handlerId, new OrdsHandlerInput(rows.getString(2), rows.getString(3),
                            rows.getString(4), pageSize, rows.getString(6), rows.getString(7), parameters)));
                }
            }
        }
        return handlers;
    }

    private static void defineModule(JDBCSession session, OrdsModuleInput input) throws SQLException {
        try (CallableStatement call = session.prepareCall(
                "begin ORDS.DEFINE_MODULE(p_module_name => ?, p_base_path => ?, "
                        + "p_items_per_page => ?, p_status => ?, p_comments => ?); end;")) {
            call.setString(1, input.name()); call.setString(2, input.basePath());
            call.setInt(3, input.itemsPerPage()); call.setString(4, input.status());
            call.setString(5, input.comments()); call.execute();
        }
    }

    private static void defineTemplate(JDBCSession session, String moduleName, OrdsTemplateInput input)
            throws SQLException {
        try (CallableStatement call = session.prepareCall(
                "begin ORDS.DEFINE_TEMPLATE(p_module_name => ?, p_pattern => ?, p_priority => ?, "
                        + "p_etag_type => ?, p_etag_query => ?, p_comments => ?); end;")) {
            call.setString(1, moduleName); call.setString(2, input.pattern());
            call.setInt(3, input.priority()); call.setString(4, input.etagType());
            call.setString(5, input.etagQuery()); call.setString(6, input.comments()); call.execute();
        }
    }

    private static void restoreHandlers(JDBCSession session, String moduleName, TemplateRow template,
                                        String pattern)
            throws SQLException {
        for (HandlerRow row : template.handlers()) {
            OrdsHandlerInput input = row.input();
            try (CallableStatement call = session.prepareCall(
                    "begin ORDS.DEFINE_HANDLER(p_module_name => ?, p_pattern => ?, p_method => ?, "
                            + "p_source_type => ?, p_source => ?, p_items_per_page => ?, "
                            + "p_mimes_allowed => ?, p_comments => ?); end;")) {
                call.setString(1, moduleName); call.setString(2, pattern);
                call.setString(3, input.method()); call.setString(4, input.sourceType());
                call.setString(5, input.source());
                if (input.itemsPerPage() == null) call.setNull(6, Types.INTEGER);
                else call.setInt(6, input.itemsPerPage());
                call.setString(7, input.mimesAllowed()); call.setString(8, input.comments()); call.execute();
            }
            for (OrdsParameterInput parameter : input.parameters()) {
                try (CallableStatement call = session.prepareCall(
                        "begin ORDS.DEFINE_PARAMETER(p_module_name => ?, p_pattern => ?, p_method => ?, "
                                + "p_name => ?, p_bind_variable_name => ?, p_source_type => ?, "
                                + "p_param_type => ?, p_access_method => ?, p_comments => ?); end;")) {
                    call.setString(1, moduleName); call.setString(2, pattern);
                    call.setString(3, input.method()); call.setString(4, parameter.name());
                    call.setString(5, parameter.bindName()); call.setString(6, parameter.sourceType());
                    call.setString(7, parameter.paramType()); call.setString(8, parameter.accessMethod());
                    call.setString(9, parameter.comments()); call.execute();
                }
            }
        }
    }
}
