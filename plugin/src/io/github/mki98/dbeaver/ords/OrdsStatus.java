package io.github.mki98.dbeaver.ords;

import org.jkiss.dbeaver.ext.oracle.model.OracleObject;

/** A non-editable navigator leaf explaining why no ORDS modules are listed. */
public final class OrdsStatus extends OracleObject<OrdsOracleSchema> {
    private final String detail;

    OrdsStatus(OrdsOracleSchema schema, String title, String detail) {
        super(schema, title, true);
        this.detail = detail;
    }

    @Override
    public String getDescription() { return detail; }
}
