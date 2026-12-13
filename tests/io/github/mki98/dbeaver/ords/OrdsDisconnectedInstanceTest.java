package io.github.mki98.dbeaver.ords;

import java.lang.reflect.Proxy;
import java.util.concurrent.atomic.AtomicReference;
import org.jkiss.dbeaver.DBException;
import org.jkiss.dbeaver.ext.oracle.model.OracleDataSource;
import org.jkiss.dbeaver.model.DBPDataSourceContainer;
import org.jkiss.dbeaver.model.connection.DBPConnectionConfiguration;
import org.jkiss.dbeaver.model.connection.DBPDriver;

/** A disconnected DBeaver datasource must produce a recoverable editor error. */
public final class OrdsDisconnectedInstanceTest {
    public static void main(String[] args) throws Exception {
        DBPDriver driver = (DBPDriver) Proxy.newProxyInstance(DBPDriver.class.getClassLoader(),
                new Class<?>[] { DBPDriver.class }, (proxy, method, values) ->
                        method.getName().equals("getName") ? "Disconnected test driver" : null);
        DBPConnectionConfiguration configuration = new DBPConnectionConfiguration();
        AtomicReference<OracleDataSource> current = new AtomicReference<>();
        DBPDataSourceContainer container = (DBPDataSourceContainer) Proxy.newProxyInstance(
                DBPDataSourceContainer.class.getClassLoader(), new Class<?>[] { DBPDataSourceContainer.class },
                (proxy, method, values) -> switch (method.getName()) {
                    case "getDriver" -> driver;
                    case "getConnectionConfiguration" -> configuration;
                    case "getDataSource" -> current.get();
                    default -> null;
                });
        OracleDataSource disconnected = new OracleDataSource(container);
        OracleDataSource reconnected = new OracleDataSource(container);
        current.set(reconnected);
        if (OrdsHandlerWriter.activeDataSource(disconnected) != reconnected) {
            throw new AssertionError("Handler editor still uses the disconnected datasource after reconnect");
        }
        try {
            OrdsHandlerWriter.requireInstance(disconnected);
            throw new AssertionError("Disconnected Oracle datasource was accepted");
        } catch (DBException expected) {
            if (!expected.getMessage().contains("Reconnect")) {
                throw new AssertionError("Missing reconnect guidance: " + expected.getMessage());
            }
        }
        System.out.println("Disconnected ORDS handler save shows reconnect guidance");
    }
}
