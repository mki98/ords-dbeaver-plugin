package io.github.mki98.dbeaver.ords;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Properties;
import java.util.List;

/** Optional read-only syntax check against a wallet-backed Oracle PDB. */
public final class OrdsSourceValidatorJdbcTest {
    public static void main(String[] args) throws Exception {
        if (args.length != 2) throw new IllegalArgumentException("Pass wallet JDBC alias URL and wallet directory.");
        Properties properties = new Properties();
        properties.setProperty("oracle.net.wallet_location", args[1]);
        try (Connection connection = DriverManager.getConnection(args[0], properties)) {
            List<OrdsParameterInput> numeric = List.of(new OrdsParameterInput(
                    "code_status", "code_status", "RESPONSE", "INT", "OUT", null));
            OrdsSourceValidator.validate(connection, "plsql/block", "begin :code_status := 1; end;", numeric);
            OrdsSourceValidator.validate(connection, "json/collection", "select 1 from dual;", List.of());
            OrdsSourceValidator.validate(connection, "plsql/block",
                    "begin -- :code_status := 'comment only'\n :code_status := 2; end;", numeric);
            OrdsSourceValidator.validate(connection, "plsql/block", "begin :result := 'ok'; end;",
                    List.of(new OrdsParameterInput("result", "result", "RESPONSE", "STRING", "OUT", null)));
            reject(connection, "plsql/block", "begin :code_status := 1; end; ii", numeric);
            reject(connection, "plsql/block", "begin :code_status := \"final\"; end;", numeric);
            reject(connection, "plsql/block", "begin :code_status := 'final'; end;", numeric);
            reject(connection, "plsql/block", "DECLARE \nBEGIN \ncode_status:= \"final\";\nEND\n\nii", numeric);
        }
        System.out.println("ORDS source validation passed");
    }

    private static void reject(Connection connection, String type, String source,
                               List<OrdsParameterInput> parameters) throws Exception {
        try {
            OrdsSourceValidator.validate(connection, type, source, parameters);
            throw new AssertionError("Invalid source was accepted");
        } catch (SQLException expected) {
            // The parser rejected the source before ORDS.DEFINE_HANDLER.
        }
    }
}
