package io.github.mki98.dbeaver.ords;

import org.eclipse.core.expressions.PropertyTester;
import org.jkiss.dbeaver.model.navigator.DBNDatabaseItem;

public final class OrdsResourceTester extends PropertyTester {
    @Override
    public boolean test(Object receiver, String property, Object[] args, Object expectedValue) {
        if (!(receiver instanceof DBNDatabaseItem item)) return false;
        Object object = item.getObject();
        return object instanceof OrdsModule || object instanceof OrdsTemplate || object instanceof OrdsHandler;
    }
}
