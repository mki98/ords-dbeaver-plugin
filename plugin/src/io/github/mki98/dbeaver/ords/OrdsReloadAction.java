package io.github.mki98.dbeaver.ords;

import org.eclipse.swt.widgets.Shell;
import org.jkiss.dbeaver.DBException;

interface OrdsReloadAction<T> {
    T reload(Shell dialogShell) throws DBException;
}
