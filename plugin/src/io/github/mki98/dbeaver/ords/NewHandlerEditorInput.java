package io.github.mki98.dbeaver.ords;

import org.jkiss.dbeaver.model.navigator.DBNDatabaseFolder;
import org.jkiss.dbeaver.ui.editors.DatabaseNodeEditorInput;
import org.eclipse.ui.IPersistableElement;

/** A distinct, unsaved handler editor for a selected Handlers folder. */
final class NewHandlerEditorInput extends DatabaseNodeEditorInput {
    NewHandlerEditorInput(DBNDatabaseFolder folder) { super(folder); }

    @Override public String getName() { return "New ORDS Handler"; }
    @Override public IPersistableElement getPersistable() { return null; }
    @Override public boolean equals(Object other) { return this == other; }
    @Override public int hashCode() { return System.identityHashCode(this); }
}
