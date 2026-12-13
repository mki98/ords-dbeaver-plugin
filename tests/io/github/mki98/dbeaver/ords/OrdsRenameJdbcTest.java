package io.github.mki98.dbeaver.ords;

import java.sql.CallableStatement;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.Properties;

/** Disposable ORDS API check for name and URI-pattern migration. */
public final class OrdsRenameJdbcTest {
    private static final String OLD_MODULE = "ordsnav.it.rename";
    private static final String NEW_MODULE = "ordsnav.it.renamed";
    private static final String OLD_TEMPLATE = "old/:id";
    private static final String NEW_TEMPLATE = "new/:id";

    public static void main(String[] args) throws Exception {
        if (args.length != 3) throw new IllegalArgumentException("Pass JDBC alias URL, wallet directory, and TNS directory.");
        System.setProperty("oracle.net.tns_admin", args[2]);
        Properties properties = new Properties();
        properties.setProperty("oracle.net.wallet_location", args[1]);
        try (Connection connection = DriverManager.getConnection(args[0], properties)) {
            connection.setAutoCommit(false);
            if (moduleCount(connection, OLD_MODULE) != 0 || moduleCount(connection, NEW_MODULE) != 0)
                throw new IllegalStateException("A probe module already exists; inspect it before running this test.");
            try {
                call(connection, "begin ORDS.DEFINE_MODULE(p_module_name => ?, p_base_path => ?); end;",
                        OLD_MODULE, "/ordsnav-it-rename/");
                defineSubtree(connection, OLD_MODULE, OLD_TEMPLATE);
                connection.commit();
                assertSubtree(connection, OLD_MODULE, OLD_TEMPLATE);

                renameModule(connection);
                assertSubtree(connection, NEW_MODULE, OLD_TEMPLATE);
                connection.rollback();
                assertSubtree(connection, OLD_MODULE, OLD_TEMPLATE);
                if (moduleCount(connection, NEW_MODULE) != 0) throw new AssertionError("Module rename survived rollback");

                renameModule(connection);
                connection.commit();
                assertSubtree(connection, NEW_MODULE, OLD_TEMPLATE);

                call(connection, "begin ORDS.DEFINE_MODULE(p_module_name => ?, p_base_path => ?, "
                        + "p_items_per_page => 30); end;", NEW_MODULE, "/ordsnav-it-renamed/");
                if (templateCount(connection, NEW_MODULE, OLD_TEMPLATE) != 0)
                    throw new AssertionError("Combined module edit did not replace templates");
                defineSubtree(connection, NEW_MODULE, OLD_TEMPLATE);
                connection.commit();
                assertSubtree(connection, NEW_MODULE, OLD_TEMPLATE);

                migrateTemplate(connection);
                assertSubtree(connection, NEW_MODULE, NEW_TEMPLATE);
                connection.rollback();
                assertSubtree(connection, NEW_MODULE, OLD_TEMPLATE);
                if (templateCount(connection, NEW_MODULE, NEW_TEMPLATE) != 0)
                    throw new AssertionError("Template rename survived rollback");

                migrateTemplate(connection);
                connection.commit();
                assertSubtree(connection, NEW_MODULE, NEW_TEMPLATE);
                System.out.println("ORDS module and template rename preservation passed");
            } finally {
                connection.rollback();
                for (String name : new String[] {NEW_MODULE, OLD_MODULE}) {
                    if (moduleCount(connection, name) != 0) {
                        call(connection, "begin ORDS.DELETE_MODULE(p_module_name => ?); end;", name);
                        connection.commit();
                    }
                    if (moduleCount(connection, name) != 0) throw new AssertionError("Probe cleanup failed: " + name);
                }
            }
        }
    }

    private static void renameModule(Connection connection) throws Exception {
        call(connection, "begin ORDS.RENAME_MODULE(p_module_name => ?, p_new_name => ?, "
                + "p_new_base_path => ?); end;", OLD_MODULE, NEW_MODULE, "/ordsnav-it-renamed/");
    }

    private static void migrateTemplate(Connection connection) throws Exception {
        defineSubtree(connection, NEW_MODULE, NEW_TEMPLATE);
        call(connection, "begin ORDS.DELETE_TEMPLATE(p_module_name => ?, p_uri_template => ?); end;",
                NEW_MODULE, OLD_TEMPLATE);
    }

    private static void defineSubtree(Connection connection, String module, String template) throws Exception {
        call(connection, "begin ORDS.DEFINE_TEMPLATE(p_module_name => ?, p_pattern => ?); end;", module, template);
        call(connection, "begin ORDS.DEFINE_HANDLER(p_module_name => ?, p_pattern => ?, "
                + "p_method => 'GET', p_source_type => 'json/item', "
                + "p_source => 'select :id as id from dual'); end;", module, template);
        call(connection, "begin ORDS.DEFINE_PARAMETER(p_module_name => ?, p_pattern => ?, "
                + "p_method => 'GET', p_name => 'id', p_bind_variable_name => 'id', "
                + "p_source_type => 'URI', p_param_type => 'STRING', p_access_method => 'IN'); end;",
                module, template);
    }

    private static void assertSubtree(Connection connection, String module, String template) throws Exception {
        if (moduleCount(connection, module) != 1 || templateCount(connection, module, template) != 1)
            throw new AssertionError("Module/template missing: " + module + "/" + template);
        try (PreparedStatement statement = connection.prepareStatement("select h.source, p.name, p.bind_variable_name "
                + "from user_ords_modules m join user_ords_templates t on t.module_id=m.id "
                + "join user_ords_handlers h on h.template_id=t.id "
                + "join user_ords_parameters p on p.handler_id=h.id "
                + "where m.name=? and t.uri_template=? and h.method='GET'")) {
            statement.setString(1, module); statement.setString(2, template);
            try (ResultSet rows = statement.executeQuery()) {
                if (!rows.next() || !"select :id as id from dual".equals(rows.getString(1))
                        || !"id".equals(rows.getString(2)) || !"id".equals(rows.getString(3))
                        || rows.next()) throw new AssertionError("Handler/parameter changed during rename");
            }
        }
    }

    private static int moduleCount(Connection connection, String name) throws Exception {
        try (PreparedStatement statement = connection.prepareStatement(
                "select count(*) from user_ords_modules where name=?")) {
            statement.setString(1, name);
            try (ResultSet rows = statement.executeQuery()) { rows.next(); return rows.getInt(1); }
        }
    }

    private static int templateCount(Connection connection, String module, String template) throws Exception {
        try (PreparedStatement statement = connection.prepareStatement(
                "select count(*) from user_ords_templates t join user_ords_modules m on m.id=t.module_id "
                        + "where m.name=? and t.uri_template=?")) {
            statement.setString(1, module); statement.setString(2, template);
            try (ResultSet rows = statement.executeQuery()) { rows.next(); return rows.getInt(1); }
        }
    }

    private static void call(Connection connection, String sql, String... values) throws Exception {
        try (CallableStatement statement = connection.prepareCall(sql)) {
            for (int i = 0; i < values.length; i++) statement.setString(i + 1, values[i]);
            statement.execute();
        }
    }
}
