package io.github.mki98.dbeaver.wallet;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.jkiss.dbeaver.DBException;
import org.jkiss.dbeaver.model.DBPDataSourceContainer;
import org.jkiss.dbeaver.model.app.DBPDataSourceRegistry;
import org.jkiss.dbeaver.model.app.DBPProject;
import org.jkiss.dbeaver.model.connection.DBPConnectionConfiguration;
import org.jkiss.dbeaver.model.connection.DBPDriverConfigurationType;
import org.jkiss.dbeaver.model.connection.DBPDriverLibrary;
import org.jkiss.dbeaver.model.runtime.VoidProgressMonitor;
import org.jkiss.dbeaver.registry.DataSourceProviderRegistry;
import org.jkiss.dbeaver.registry.DataSourceDescriptor;
import org.jkiss.dbeaver.registry.driver.DriverDescriptor;
import org.jkiss.dbeaver.runtime.DBWorkbench;

/** Creates one DBeaver datasource with wallet and TNS settings scoped to it. */
public final class WalletImporter {
    private WalletImporter() {}

    public static void importWallet(Path zip, String alias, String name, String user, String password)
            throws IOException, DBException {
        if (name == null || name.isBlank()) throw new IOException("Enter a connection name.");
        if (!WalletArchive.aliases(zip).contains(alias)) throw new IOException("Choose an alias from this wallet ZIP.");
        DBPProject project = DBWorkbench.getPlatform().getWorkspace().getActiveProject();
        if (project == null) throw new IOException("Open a DBeaver project first.");
        DBPDataSourceRegistry registry = project.getDataSourceRegistry();
        for (DBPDataSourceContainer existing : registry.getDataSources()) {
            if (name.equalsIgnoreCase(existing.getName())) throw new IOException("A connection with this name already exists.");
        }
        var driver = DataSourceProviderRegistry.getInstance().findDriver("oracle:oracle_thin");
        if (!(driver instanceof DriverDescriptor oracleDriver)) throw new IOException("DBeaver Oracle Thin driver is unavailable.");
        ensurePkiLibraries(oracleDriver);

        Path privateRoot = Path.of(System.getProperty("user.home"), ".dbeaver-wallet-importer");
        Path walletDir = WalletArchive.extract(zip, privateRoot);
        boolean registered = false;
        boolean completed = false;
        DBPDataSourceContainer connection = null;
        try {
            WalletArchive.configureSqlnet(walletDir, user == null || user.isBlank());
            DBPConnectionConfiguration config = new DBPConnectionConfiguration();
            config.setConfigurationType(DBPDriverConfigurationType.URL);
            config.setUrl("jdbc:oracle:thin:/@" + alias);
            config.setDatabaseName(alias);
            config.setAuthModelId("oracle_native");
            config.setUserName(user == null ? "" : user.trim());
            config.setUserPassword(password == null ? "" : password);
            String location = walletDir.toAbsolutePath().toString().replace('\\', '/');
            config.setProperty("oracle.net.tns_admin", location);
            config.setProperty("oracle.net.wallet_location",
                    "(SOURCE=(METHOD=FILE)(METHOD_DATA=(DIRECTORY=" + location + ")))");
            config.setProviderProperty("@dbeaver-tns-path@", location);
            connection = registry.createDataSource(oracleDriver, config);
            connection.setName(name.trim());
            if (connection instanceof DataSourceDescriptor descriptor) {
                descriptor.setSavePassword(password != null && !password.isEmpty());
            }
            // Connect first so a failed import does not leave a broken saved connection.
            if (!connection.connect(new VoidProgressMonitor(), true, false)) {
                throw new IOException("Oracle connection did not open. Check the selected alias and wallet credentials.");
            }
            registry.addDataSource(connection);
            registered = true;
            registry.flushConfig();
            completed = true;
        } finally {
            if (!completed) {
                if (registered) registry.removeDataSource(connection);
                if (connection != null) {
                    try { connection.disconnect(new VoidProgressMonitor()); } catch (Exception ignored) { /* rollback */ }
                }
                deleteWalletDir(walletDir);
            }
        }
    }

    static void ensurePkiLibraries(DriverDescriptor driver) throws IOException, DBException {
        String[] required = {"oraclepki.jar", "osdt_core.jar", "osdt_cert.jar"};
        List<Path> found = new ArrayList<>();
        for (String file : required) {
            boolean configured = driver.getDriverLibraries().stream().anyMatch(lib ->
                    lib.getPath().toLowerCase(Locale.ROOT).endsWith(file));
            if (configured) continue;
            Path local = findLocalLibrary(file);
            if (local == null) throw new IOException("Oracle PKI library " + file +
                    " was not found. Install Oracle Client or SQLcl so the importer can locate its PKI libraries.");
            found.add(local);
        }
        for (Path path : found) driver.addDriverLibrary(path.toAbsolutePath().toString(), DBPDriverLibrary.FileType.jar);
        if (!found.isEmpty()) {
            driver.resetDriverInstance();
            DataSourceProviderRegistry.getInstance().saveDrivers();
        }
    }

    private static Path findLocalLibrary(String file) {
        String oracleHome = System.getenv("ORACLE_HOME");
        List<Path> dirs = new ArrayList<>();
        if (oracleHome != null && !oracleHome.isBlank()) dirs.add(Path.of(oracleHome, "jlib"));
        dirs.add(Path.of("C:/21c/dbhomeXE/jlib"));
        dirs.add(Path.of("C:/sqlcl/lib"));
        for (Path dir : dirs) {
            Path candidate = dir.resolve(file);
            if (Files.isRegularFile(candidate)) return candidate;
        }
        return null;
    }

    private static void deleteWalletDir(Path dir) throws IOException {
        try (var files = Files.list(dir)) {
            for (Path file : files.toList()) Files.deleteIfExists(file);
        }
        Files.deleteIfExists(dir);
    }
}
