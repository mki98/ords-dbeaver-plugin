package io.github.mki98.dbeaver.ords;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/** Maps the three USER_ORDS view row shapes into typed hierarchy records. */
final class OrdsRows {
    record Module(long id, String name, String uriPrefix) { }
    record Template(long id, long moduleId, String pattern) { }
    record Handler(long id, long templateId, String method, String sourceType) { }

    static List<Module> modules(ResultSet rows) throws SQLException {
        List<Module> result = new ArrayList<>();
        while (rows.next()) {
            result.add(new Module(rows.getLong(1), rows.getString(2), rows.getString(3)));
        }
        return result;
    }

    static List<Template> templates(ResultSet rows) throws SQLException {
        List<Template> result = new ArrayList<>();
        while (rows.next()) {
            result.add(new Template(rows.getLong(1), rows.getLong(2), rows.getString(3)));
        }
        return result;
    }

    static List<Handler> handlers(ResultSet rows) throws SQLException {
        List<Handler> result = new ArrayList<>();
        while (rows.next()) {
            result.add(new Handler(rows.getLong(1), rows.getLong(2), rows.getString(3), rows.getString(4)));
        }
        return result;
    }
}
