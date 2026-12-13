package io.github.mki98.dbeaver.ords;

import org.jkiss.dbeaver.ext.oracle.OracleDataSourceProvider;
import org.jkiss.dbeaver.DBException;
import org.jkiss.dbeaver.model.DBPDataSourceContainer;
import org.jkiss.dbeaver.model.runtime.DBRProgressMonitor;

public final class OrdsOracleDataSourceProvider extends OracleDataSourceProvider {
    public OrdsOracleDataSourceProvider() {
        super(OrdsOracleDataSource.class);
    }

    @Override
    public OrdsOracleDataSource openDataSource(
            DBRProgressMonitor monitor, DBPDataSourceContainer container) throws DBException {
        return new OrdsOracleDataSource(monitor, container);
    }
}
