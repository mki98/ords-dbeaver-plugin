package io.github.mki98.dbeaver.ords;

import org.eclipse.core.expressions.PropertyTester;
import org.jkiss.dbeaver.model.navigator.DBNDatabaseFolder;

/** Limits create commands to their matching injected navigator folders. */
public final class OrdsFolderTester extends PropertyTester {
    @Override
    public boolean test(Object receiver, String property, Object[] args, Object expectedValue) {
        if (!(receiver instanceof DBNDatabaseFolder folder)) {
            return false;
        }
        if ("isRestFolder".equals(property)) {
            return "REST Resources".equals(folder.getName())
                    && folder.getParentObject() instanceof OrdsOracleSchema;
        }
        if ("isTemplatesFolder".equals(property)) {
            return "Templates".equals(folder.getName())
                    && folder.getParentObject() instanceof OrdsModule;
        }
        if ("isHandlersFolder".equals(property)) {
            return "Handlers".equals(folder.getName())
                    && folder.getParentObject() instanceof OrdsTemplate;
        }
        return false;
    }
}
