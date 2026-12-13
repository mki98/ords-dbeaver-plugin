package io.github.mki98.dbeaver.ords;

import java.util.Collection;
import org.jkiss.dbeaver.DBException;
import org.jkiss.dbeaver.ext.oracle.model.OracleDataSource;
import org.jkiss.dbeaver.ext.oracle.model.OracleSchema;
import org.jkiss.dbeaver.model.exec.jdbc.JDBCResultSet;
import org.jkiss.dbeaver.model.runtime.DBRProgressMonitor;

public final class OrdsOracleSchema extends OracleSchema {
    private volatile String ordsPattern;

    public OrdsOracleSchema(OracleDataSource dataSource, JDBCResultSet resultSet) {
        super(dataSource, resultSet);
    }

    String getOrdsPattern() {
        return ordsPattern;
    }

    void setOrdsPattern(String ordsPattern) {
        this.ordsPattern = ordsPattern;
    }

    public Collection<OrdsModule> getOrdsModules(DBRProgressMonitor monitor) throws DBException {
        return OrdsReader.modules(monitor, this);
    }

    public Collection<OrdsStatus> getOrdsStatus(DBRProgressMonitor monitor) throws DBException {
        return OrdsReader.status(monitor, this);
    }
}
