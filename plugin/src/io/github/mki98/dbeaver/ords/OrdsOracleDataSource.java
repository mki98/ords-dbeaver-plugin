package io.github.mki98.dbeaver.ords;

import org.jkiss.dbeaver.DBException;
import org.jkiss.dbeaver.ext.oracle.model.OracleDataSource;
import org.jkiss.dbeaver.ext.oracle.model.OracleSchema;
import org.jkiss.dbeaver.model.DBPDataSourceContainer;
import org.jkiss.dbeaver.model.exec.jdbc.JDBCResultSet;
import org.jkiss.dbeaver.model.runtime.DBRProgressMonitor;

public final class OrdsOracleDataSource extends OracleDataSource {
    public OrdsOracleDataSource(DBRProgressMonitor monitor, DBPDataSourceContainer container) throws DBException {
        super(monitor, container);
    }

    @Override
    public OracleSchema createSchemaImpl(OracleDataSource dataSource, JDBCResultSet resultSet) {
        return new OrdsOracleSchema(this, resultSet);
    }
}
