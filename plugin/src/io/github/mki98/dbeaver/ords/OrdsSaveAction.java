package io.github.mki98.dbeaver.ords;

import org.eclipse.swt.widgets.Shell;
import org.jkiss.dbeaver.DBException;

interface OrdsSaveAction<T> {
    void save(Shell dialogShell, T input) throws DBException;
}
