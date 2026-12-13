package io.github.mki98.dbeaver.ords;

import org.eclipse.core.expressions.PropertyTester;
import org.jkiss.dbeaver.model.navigator.DBNDatabaseItem;

public final class OrdsHandlerTester extends PropertyTester {
    @Override public boolean test(Object receiver, String property, Object[] args, Object expectedValue) {
        return receiver instanceof DBNDatabaseItem item && item.getObject() instanceof OrdsHandler;
    }
}
