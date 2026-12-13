package io.github.mki98.dbeaver.ords;

import java.sql.CallableStatement;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.Properties;

/** Optional JDBC check of bound source and parameter replacement against ORDS. */
public final class OrdsHandlerJdbcIntegrationTest {
    private static final String MODULE = "ordsnav.it.handler";
    private static final String PATTERN = "ordsnav-it-handler/";

    public static void main(String[] args) throws Exception {
        if (args.length != 2) throw new IllegalArgumentException("Pass the wallet JDBC alias URL and wallet directory.");
        Properties properties = new Properties();
        properties.setProperty("oracle.net.wallet_location", args[1]);
        try (Connection connection = DriverManager.getConnection(args[0], properties)) {
            connection.setAutoCommit(false);
            try (PreparedStatement statement = connection.prepareStatement(
                    "select count(*) from user_ords_templates where uri_template = ?")) {
                statement.setString(1, PATTERN);
                try (ResultSet rows = statement.executeQuery()) {
                    rows.next();
                    if (rows.getInt(1) != 0) {
                        throw new IllegalStateException("Probe template already exists; inspect it before running the test.");
                    }
                }
            }
            try {
                call(connection, "begin ORDS.DEFINE_TEMPLATE(p_module_name => ?, p_pattern => ?); end;", MODULE, PATTERN);
                String source = "begin\n  :result := 'a;''quoted''';\nend;";
                defineHandler(connection, source);
                defineParameter(connection);
                checkReadback(connection, source, 1);
                String edited = "begin\n  :result := 'b;''quoted''';\nend;";
                defineHandler(connection, edited);
                checkReadback(connection, edited, 0);
                defineParameter(connection);
                checkReadback(connection, edited, 1);
            } finally {
                connection.rollback();
                // ORDS may commit internally; remove only this uniquely named disposable template if present.
                try (PreparedStatement statement = connection.prepareStatement(
                        "select count(*) from user_ords_templates where uri_template = ?")) {
                    statement.setString(1, PATTERN);
                    try (ResultSet rows = statement.executeQuery()) {
                        rows.next();
                        if (rows.getInt(1) > 0) {
                            call(connection, "begin ORDS.DELETE_TEMPLATE(p_module_name => ?, p_uri_template => ?); end;",
                                    MODULE, PATTERN);
                            connection.commit();
                        }
                    }
                }
            }
            System.out.println("ORDS handler JDBC bind and parameter replacement passed");
        }
    }

    private static void defineHandler(Connection connection, String source) throws Exception {
        try (CallableStatement statement = connection.prepareCall("begin ORDS.DEFINE_HANDLER("
                + "p_module_name => ?, p_pattern => ?, p_method => 'POST', "
                + "p_source_type => 'plsql/block', p_source => ?, p_mimes_allowed => 'application/json'); end;")) {
            statement.setString(1, MODULE);
            statement.setString(2, PATTERN);
            statement.setString(3, source);
            statement.execute();
        }
    }

    private static void defineParameter(Connection connection) throws Exception {
        try (CallableStatement statement = connection.prepareCall("begin ORDS.DEFINE_PARAMETER("
                + "p_module_name => ?, p_pattern => ?, p_method => 'POST', p_name => 'X-Result', "
                + "p_bind_variable_name => 'result', p_source_type => 'RESPONSE', "
                + "p_param_type => 'STRING', p_access_method => 'OUT'); end;")) {
            statement.setString(1, MODULE);
            statement.setString(2, PATTERN);
            statement.execute();
        }
    }

    private static void checkReadback(Connection connection, String expectedSource, int expectedParameters)
            throws Exception {
        try (PreparedStatement statement = connection.prepareStatement("select h.source, "
                + "(select count(*) from user_ords_parameters p where p.handler_id = h.id) "
                + "from user_ords_handlers h join user_ords_templates t on t.id = h.template_id "
                + "where t.uri_template = ? and h.method = 'POST'")) {
            statement.setString(1, PATTERN);
            try (ResultSet rows = statement.executeQuery()) {
                if (!rows.next() || !expectedSource.equals(rows.getString(1))
                        || rows.getInt(2) != expectedParameters) {
                    throw new AssertionError("Handler source or parameter readback mismatch");
                }
            }
        }
    }

    private static void call(Connection connection, String sql, String first, String second) throws Exception {
        try (CallableStatement statement = connection.prepareCall(sql)) {
            statement.setString(1, first);
            statement.setString(2, second);
            statement.execute();
        }
    }
}
