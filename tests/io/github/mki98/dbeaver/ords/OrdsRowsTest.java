package io.github.mki98.dbeaver.ords;

import java.sql.Types;
import java.util.List;
import javax.sql.rowset.CachedRowSet;
import javax.sql.rowset.RowSetMetaDataImpl;
import javax.sql.rowset.RowSetProvider;

public final class OrdsRowsTest {
    private OrdsRowsTest() { }

    public static void main(String[] args) throws Exception {
        try (CachedRowSet empty = rows(3, Types.BIGINT, Types.VARCHAR, Types.VARCHAR)) {
            check(OrdsRows.modules(empty).isEmpty(), "Empty module mapping");
        }
        try (CachedRowSet modules = rows(3, Types.BIGINT, Types.VARCHAR, Types.VARCHAR);
             CachedRowSet templates = rows(3, Types.BIGINT, Types.BIGINT, Types.VARCHAR);
             CachedRowSet handlers = rows(4, Types.BIGINT, Types.BIGINT, Types.VARCHAR, Types.VARCHAR)) {
            insert(modules, 7L, "orders", "/orders/");
            insert(templates, 11L, 7L, "{id}");
            insert(handlers, 13L, 11L, "GET", "plsql/block");
            List<OrdsRows.Module> m = OrdsRows.modules(modules);
            List<OrdsRows.Template> t = OrdsRows.templates(templates);
            List<OrdsRows.Handler> h = OrdsRows.handlers(handlers);
            check(m.size() == 1 && m.get(0).id() == t.get(0).moduleId(), "Module to template link");
            check(t.size() == 1 && t.get(0).id() == h.get(0).templateId(), "Template to handler link");
            check(h.size() == 1 && "GET".equals(h.get(0).method()), "Handler method");
            check("/orders/".equals(m.get(0).uriPrefix()), "Module prefix");
        }
        System.out.println("ORDS hierarchy row mapping passed");
    }

    private static CachedRowSet rows(int count, int... types) throws Exception {
        CachedRowSet result = RowSetProvider.newFactory().createCachedRowSet();
        RowSetMetaDataImpl metadata = new RowSetMetaDataImpl();
        metadata.setColumnCount(count);
        for (int i = 1; i <= count; i++) {
            metadata.setColumnName(i, "C" + i);
            metadata.setColumnType(i, types[i - 1]);
        }
        result.setMetaData(metadata);
        return result;
    }

    private static void insert(CachedRowSet rows, Object... values) throws Exception {
        rows.moveToInsertRow();
        for (int i = 0; i < values.length; i++) {
            rows.updateObject(i + 1, values[i]);
        }
        rows.insertRow();
        rows.moveToCurrentRow();
        rows.beforeFirst();
    }

    private static void check(boolean condition, String message) {
        if (!condition) { throw new AssertionError(message); }
    }
}
