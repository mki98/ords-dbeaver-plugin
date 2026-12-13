package io.github.mki98.dbeaver.ords;

import java.util.Collection;
import org.jkiss.dbeaver.DBException;
import org.jkiss.dbeaver.ext.oracle.model.OracleObject;
import org.jkiss.dbeaver.model.runtime.DBRProgressMonitor;

public final class OrdsModule extends OracleObject<OrdsOracleSchema> {
    private final long id;
    private final String uriPrefix;

    OrdsModule(OrdsOracleSchema schema, long id, String name, String uriPrefix) {
        super(schema, name, true);
        this.id = id;
        this.uriPrefix = uriPrefix;
    }

    long id() { return id; }

    @Override
    public String getDescription() { return uriPrefix; }

    public Collection<OrdsTemplate> getTemplates(DBRProgressMonitor monitor) throws DBException {
        return OrdsReader.templates(monitor, this);
    }
}
