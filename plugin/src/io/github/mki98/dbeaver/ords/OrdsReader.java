package io.github.mki98.dbeaver.ords;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Collections;
import org.jkiss.dbeaver.DBException;
import org.jkiss.dbeaver.model.DBUtils;
import org.jkiss.dbeaver.model.exec.jdbc.JDBCSession;
import org.jkiss.dbeaver.model.runtime.DBRProgressMonitor;

final class OrdsReader {
    private OrdsReader() { }

    static Collection<OrdsModule> modules(DBRProgressMonitor monitor, OrdsOracleSchema schema) throws DBException {
        List<OrdsModule> result = new ArrayList<>();
        try (JDBCSession session = DBUtils.openMetaSession(monitor, schema, "Read ORDS modules")) {
            try (PreparedStatement statement = session.prepareStatement(
                    "select sys_context('USERENV','SESSION_USER') from dual");
                 ResultSet rows = statement.executeQuery()) {
                if (!rows.next() || !schema.getName().equals(rows.getString(1))) {
                    return result;
                }
            }
            if (schema.getOrdsPattern() == null) {
                try (PreparedStatement statement = session.prepareStatement("select pattern from user_ords_schemas");
                     ResultSet rows = statement.executeQuery()) {
                    if (rows.next()) {
                        schema.setOrdsPattern(rows.getString(1));
                    }
                }
            }
            try (PreparedStatement statement = session.prepareStatement(
                    "select id, name, uri_prefix from user_ords_modules order by name");
                 ResultSet rows = statement.executeQuery()) {
                for (OrdsRows.Module row : OrdsRows.modules(rows)) {
                    result.add(new OrdsModule(schema, row.id(), row.name(), row.uriPrefix()));
                }
            }
        } catch (SQLException e) {
            throw readError("modules", e);
        }
        return result;
    }

    static Collection<OrdsStatus> status(DBRProgressMonitor monitor, OrdsOracleSchema schema) throws DBException {
        try (JDBCSession session = DBUtils.openMetaSession(monitor, schema, "Check ORDS schema status")) {
            try (PreparedStatement statement = session.prepareStatement(
                    "select sys_context('USERENV','SESSION_USER') from dual");
                 ResultSet rows = statement.executeQuery()) {
                if (!rows.next() || !schema.getName().equals(rows.getString(1))) {
                    return Collections.singletonList(new OrdsStatus(schema,
                            "Connect as this schema to view REST resources",
                            "ORDS resources are limited to the connected database user."));
                }
            }
            try (PreparedStatement statement = session.prepareStatement("select status, pattern from user_ords_schemas");
                 ResultSet rows = statement.executeQuery()) {
                if (!rows.next()) {
                    schema.setOrdsPattern(null);
                    return Collections.singletonList(new OrdsStatus(schema,
                            "Schema is not REST-enabled",
                            "Enable this schema with ORDS.ENABLE_SCHEMA before publishing REST resources."));
                }
                schema.setOrdsPattern(rows.getString(2));
                if (!"ENABLED".equalsIgnoreCase(rows.getString(1))) {
                    return Collections.singletonList(new OrdsStatus(schema,
                            "Schema REST access is disabled",
                            "Enable this schema with ORDS.ENABLE_SCHEMA to serve REST resources."));
                }
            }
            try (PreparedStatement statement = session.prepareStatement("select count(*) from user_ords_modules");
                 ResultSet rows = statement.executeQuery()) {
                if (rows.next() && rows.getInt(1) == 0) {
                    return Collections.singletonList(new OrdsStatus(schema,
                            "No REST modules yet",
                            "The schema is REST-enabled but has no modules."));
                }
            }
            return Collections.emptyList();
        } catch (SQLException e) {
            throw readError("schema status", e);
        }
    }

    static Collection<OrdsTemplate> templates(DBRProgressMonitor monitor, OrdsModule module) throws DBException {
        List<OrdsTemplate> result = new ArrayList<>();
        try (JDBCSession session = DBUtils.openMetaSession(monitor, module, "Read ORDS templates");
             PreparedStatement statement = session.prepareStatement(
                     "select id, module_id, uri_template from user_ords_templates where module_id = ? order by uri_template")) {
            statement.setLong(1, module.id());
            try (ResultSet rows = statement.executeQuery()) {
                for (OrdsRows.Template row : OrdsRows.templates(rows)) {
                    if (row.moduleId() != module.id()) {
                        throw new DBException("ORDS template belongs to a different module: " + row.pattern());
                    }
                    result.add(new OrdsTemplate(module, row.id(), row.pattern()));
                }
            }
        } catch (SQLException e) {
            throw readError("templates", e);
        }
        return result;
    }

    static Collection<OrdsHandler> handlers(DBRProgressMonitor monitor, OrdsTemplate template) throws DBException {
        List<OrdsHandler> result = new ArrayList<>();
        try (JDBCSession session = DBUtils.openMetaSession(monitor, template, "Read ORDS handlers");
             PreparedStatement statement = session.prepareStatement(
                     "select id, template_id, method, source_type from user_ords_handlers where template_id = ? order by method")) {
            statement.setLong(1, template.id());
            try (ResultSet rows = statement.executeQuery()) {
                for (OrdsRows.Handler row : OrdsRows.handlers(rows)) {
                    if (row.templateId() != template.id()) {
                        throw new DBException("ORDS handler belongs to a different template: " + row.method());
                    }
                    result.add(new OrdsHandler(template, row.id(), row.method(), row.sourceType()));
                }
            }
        } catch (SQLException e) {
            throw readError("handlers", e);
        }
        return result;
    }

    static String schemaPattern(DBRProgressMonitor monitor, OrdsOracleSchema schema) {
        if (schema == null) return "";
        String cached = schema.getOrdsPattern();
        if (cached != null && !cached.isBlank()) {
            return cached.trim();
        }
        try (JDBCSession session = DBUtils.openMetaSession(monitor, schema, "Read ORDS schema pattern");
             PreparedStatement statement = session.prepareStatement("select pattern from user_ords_schemas");
             ResultSet rows = statement.executeQuery()) {
            if (rows.next()) {
                String pattern = rows.getString(1);
                if (pattern != null && !pattern.isBlank()) {
                    String trimmed = pattern.trim();
                    schema.setOrdsPattern(trimmed);
                    return trimmed;
                }
            }
        } catch (DBException | SQLException ignored) {
            // Fall back to lowercase schema name when pattern is unavailable.
        }
        return schema.getName() == null ? "" : schema.getName().toLowerCase(Locale.ROOT);
    }

    private static DBException readError(String resource, SQLException e) {
        if (e.getErrorCode() == 942 || e.getErrorCode() == 1031) {
            return new DBException("ORDS metadata views are unavailable to this Oracle connection. "
                    + "Check that ORDS is installed in this database and the connected user has access. "
                    + "Database detail: " + e.getMessage(), e);
        }
        return new DBException("Could not read ORDS " + resource + ": " + e.getMessage(), e);
    }
}
