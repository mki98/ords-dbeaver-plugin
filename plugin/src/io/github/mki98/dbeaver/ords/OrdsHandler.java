package io.github.mki98.dbeaver.ords;

import org.jkiss.dbeaver.ext.oracle.model.OracleObject;

public final class OrdsHandler extends OracleObject<OrdsTemplate> {
    private final long id;
    private final String sourceType;

    OrdsHandler(OrdsTemplate template, long id, String method, String sourceType) {
        super(template, method, true);
        this.id = id;
        this.sourceType = sourceType;
    }

    long id() { return id; }

    @Override
    public String getDescription() { return sourceType; }
}
