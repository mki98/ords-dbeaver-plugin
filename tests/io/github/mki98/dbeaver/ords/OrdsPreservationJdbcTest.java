package io.github.mki98.dbeaver.ords;

import java.sql.CallableStatement;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.Properties;

/** Optional ORDS behavior probe; run explicitly with a test wallet, never in the normal build. */
public final class OrdsPreservationJdbcTest {
    private static final String MODULE = "ordsnav.it.preserve";
    private static final String PATH = "/ordsnav-it-preserve/";
    private static final String TEMPLATE = "items/:id";
    private static final String SOURCE = "select :id as id from dual";

    public static void main(String[] args) throws Exception {
        if (args.length != 3) throw new IllegalArgumentException("Pass JDBC alias URL, wallet directory, and TNS directory.");
        System.setProperty("oracle.net.tns_admin", args[2]);
        Properties properties = new Properties();
        properties.setProperty("oracle.net.wallet_location", args[1]);
        try (Connection connection = DriverManager.getConnection(args[0], properties)) {
            connection.setAutoCommit(false);
            if (count(connection, "select count(*) from user_ords_modules where name = ?", MODULE) != 0)
                throw new IllegalStateException("Probe module already exists; inspect it before running this test.");
            try {
                call(connection, "begin ORDS.DEFINE_MODULE(p_module_name => ?, p_base_path => ?, "
                        + "p_items_per_page => 25, p_status => 'PUBLISHED'); end;", MODULE, PATH);
                defineTemplate(connection, 0);
                defineHandler(connection);
                defineParameter(connection);
                assertCounts(connection, 1, 1, 1);
                connection.commit();

                call(connection, "begin ORDS.DEFINE_MODULE(p_module_name => ?, p_base_path => ?, "
                        + "p_items_per_page => 31, p_status => 'PUBLISHED'); end;", MODULE, PATH);
                assertCounts(connection, 0, 0, 0);
                connection.rollback();
                assertCounts(connection, 1, 1, 1);

                call(connection, "begin ORDS.DEFINE_MODULE(p_module_name => ?, p_base_path => ?, "
                        + "p_items_per_page => 30, p_status => 'PUBLISHED'); end;", MODULE, PATH);
                assertCounts(connection, 0, 0, 0);
                defineTemplate(connection, 0);
                defineHandler(connection);
                defineParameter(connection);
                assertCounts(connection, 1, 1, 1);
                checkSource(connection);

                defineTemplate(connection, 1);
                assertCounts(connection, 1, 0, 0);
                defineHandler(connection);
                defineParameter(connection);
                assertCounts(connection, 1, 1, 1);
                checkSource(connection);
                connection.commit();
                System.out.println("ORDS parent replacement and descendant restoration passed");
            } finally {
                connection.rollback();
                if (count(connection, "select count(*) from user_ords_modules where name = ?", MODULE) != 0) {
                    call(connection, "begin ORDS.DELETE_MODULE(p_module_name => ?); end;", MODULE);
                    connection.commit();
                }
                if (count(connection, "select count(*) from user_ords_modules where name = ?", MODULE) != 0)
                    throw new AssertionError("Disposable probe module was not cleaned up");
            }
        }
    }

    private static void defineTemplate(Connection connection, int priority) throws Exception {
        try (CallableStatement statement = connection.prepareCall("begin ORDS.DEFINE_TEMPLATE("
                + "p_module_name => ?, p_pattern => ?, p_priority => ?, p_etag_type => 'HASH'); end;")) {
            statement.setString(1, MODULE); statement.setString(2, TEMPLATE);
            statement.setInt(3, priority); statement.execute();
        }
    }

    private static void defineHandler(Connection connection) throws Exception {
        call(connection, "begin ORDS.DEFINE_HANDLER(p_module_name => ?, p_pattern => ?, p_method => 'GET', "
                + "p_source_type => 'json/item', p_source => 'select :id as id from dual'); end;",
                MODULE, TEMPLATE);
    }

    private static void defineParameter(Connection connection) throws Exception {
        call(connection, "begin ORDS.DEFINE_PARAMETER(p_module_name => ?, p_pattern => ?, p_method => 'GET', "
                + "p_name => 'id', p_bind_variable_name => 'id', p_source_type => 'URI', "
                + "p_param_type => 'STRING', p_access_method => 'IN'); end;", MODULE, TEMPLATE);
    }

    private static void assertCounts(Connection connection, int templates, int handlers, int parameters)
            throws Exception {
        int actualTemplates = count(connection, "select count(*) from user_ords_templates t "
                + "join user_ords_modules m on m.id=t.module_id where m.name=?", MODULE);
        int actualHandlers = count(connection, "select count(*) from user_ords_handlers h "
                + "join user_ords_templates t on t.id=h.template_id "
                + "join user_ords_modules m on m.id=t.module_id where m.name=?", MODULE);
        int actualParameters = count(connection, "select count(*) from user_ords_parameters p "
                + "join user_ords_handlers h on h.id=p.handler_id "
                + "join user_ords_templates t on t.id=h.template_id "
                + "join user_ords_modules m on m.id=t.module_id where m.name=?", MODULE);
        if (actualTemplates != templates || actualHandlers != handlers || actualParameters != parameters)
            throw new AssertionError("Expected " + templates + "/" + handlers + "/" + parameters
                    + " but found " + actualTemplates + "/" + actualHandlers + "/" + actualParameters);
    }

    private static void checkSource(Connection connection) throws Exception {
        try (PreparedStatement statement = connection.prepareStatement("select h.source from user_ords_handlers h "
                + "join user_ords_templates t on t.id=h.template_id "
                + "join user_ords_modules m on m.id=t.module_id where m.name=?")) {
            statement.setString(1, MODULE);
            try (ResultSet rows = statement.executeQuery()) {
                if (!rows.next() || !SOURCE.equals(rows.getString(1))) throw new AssertionError("Handler source changed");
            }
        }
    }

    private static int count(Connection connection, String sql, String value) throws Exception {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, value);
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
