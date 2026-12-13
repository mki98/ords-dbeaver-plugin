package io.github.mki98.dbeaver.ords;

import java.lang.reflect.Method;
import org.jkiss.dbeaver.model.DBPDataSourceContainer;
import org.jkiss.dbeaver.model.runtime.DBRProgressMonitor;

/** Guards the Oracle factory seam used by the pinned DBeaver release. */
public final class OrdsProviderFactoryTest {
    public static void main(String[] args) throws Exception {
        Method factory = OrdsOracleDataSourceProvider.class.getDeclaredMethod(
                "openDataSource", DBRProgressMonitor.class, DBPDataSourceContainer.class);
        if (factory.getReturnType() != OrdsOracleDataSource.class) {
            throw new AssertionError("Oracle provider must create OrdsOracleDataSource");
        }
        System.out.println("ORDS Oracle datasource factory override present");
    }
}
