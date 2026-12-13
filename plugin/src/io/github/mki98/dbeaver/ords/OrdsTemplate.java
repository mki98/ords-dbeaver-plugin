package io.github.mki98.dbeaver.ords;

import java.util.Collection;
import org.jkiss.dbeaver.DBException;
import org.jkiss.dbeaver.ext.oracle.model.OracleObject;
import org.jkiss.dbeaver.model.runtime.DBRProgressMonitor;

public final class OrdsTemplate extends OracleObject<OrdsModule> {
    private final long id;

    OrdsTemplate(OrdsModule module, long id, String pattern) {
        super(module, pattern, true);
        this.id = id;
    }

    long id() { return id; }

    public Collection<OrdsHandler> getHandlers(DBRProgressMonitor monitor) throws DBException {
        return OrdsReader.handlers(monitor, this);
    }
}
