package io.github.mki98.dbeaver.ords;

import org.jkiss.dbeaver.model.navigator.DBNDatabaseItem;
import org.jkiss.dbeaver.ui.editors.DatabaseNodeEditorInput;

/** Matches the same database handler after DBeaver replaces navigator nodes on reconnect. */
final class ExistingHandlerEditorInput extends DatabaseNodeEditorInput {
    private final String connectionId;
    private final long moduleId;
    private final long templateId;
    private final String method;

    ExistingHandlerEditorInput(DBNDatabaseItem item) {
        super(item);
        OrdsHandler handler = (OrdsHandler) item.getObject();
        OrdsTemplate template = handler.getParentObject();
        OrdsModule module = template.getParentObject();
        connectionId = template.getDataSource().getContainer().getId();
        moduleId = module.id();
        templateId = template.id();
        method = handler.getName();
    }

    @Override public boolean equals(Object other) {
        if (this == other) return true;
        if (!(other instanceof ExistingHandlerEditorInput input)) return false;
        return connectionId.equals(input.connectionId) && moduleId == input.moduleId
                && templateId == input.templateId && method.equals(input.method);
    }

    @Override public int hashCode() {
        return java.util.Objects.hash(connectionId, moduleId, templateId, method);
    }
}
