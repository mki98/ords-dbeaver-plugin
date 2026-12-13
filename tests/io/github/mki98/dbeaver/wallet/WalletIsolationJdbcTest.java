package io.github.mki98.dbeaver.wallet;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.util.Properties;

/** Optional live check: two wallet connections stay open without global TNS_ADMIN. */
public final class WalletIsolationJdbcTest {
    public static void main(String[] args) throws Exception {
        if (args.length != 5) {
            throw new IllegalArgumentException(
                    "Pass: <zipA> <zipB> <extractRoot> <expectedUserA> <expectedUserB>");
        }
        Path root = Path.of(args[2]);
        Path a = WalletArchive.extract(Path.of(args[0]), root);
        Path b = WalletArchive.extract(Path.of(args[1]), root);
        WalletArchive.configureSqlnet(a, true);
        WalletArchive.configureSqlnet(b, true);
        try (Connection first = open("MOCK_WALLET_A", a);
             Connection second = open("MOCK_WALLET_B", b)) {
            check(first, args[3]);
            check(second, args[4]);
            check(first, args[3]);
            System.out.println("Two wallet connections stayed open and isolated: " + args[3] + ", " + args[4]);
        }
    }

    private static Connection open(String alias, Path walletDir) throws Exception {
        Properties properties = new Properties();
        properties.setProperty("oracle.net.tns_admin", walletDir.toString());
        properties.setProperty("oracle.net.wallet_location",
                "(SOURCE=(METHOD=FILE)(METHOD_DATA=(DIRECTORY=" + walletDir.toString().replace('\\', '/') + ")))");
        return DriverManager.getConnection("jdbc:oracle:thin:/@" + alias, properties);
    }

    private static void check(Connection connection, String expectedUser) throws Exception {
        try (var statement = connection.createStatement();
             ResultSet result = statement.executeQuery("SELECT SYS_CONTEXT('USERENV','SESSION_USER') FROM DUAL")) {
            if (!result.next() || !expectedUser.equalsIgnoreCase(result.getString(1))) {
                throw new AssertionError("Unexpected wallet connection identity");
            }
        }
    }
}
