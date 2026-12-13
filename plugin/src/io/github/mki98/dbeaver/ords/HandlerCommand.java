package io.github.mki98.dbeaver.ords;

import org.eclipse.core.commands.AbstractHandler;
import org.eclipse.core.commands.ExecutionEvent;
import org.eclipse.core.commands.ExecutionException;
import org.eclipse.jface.viewers.IStructuredSelection;
import org.eclipse.ui.IEditorInput;
import org.eclipse.ui.PartInitException;
import org.eclipse.ui.handlers.HandlerUtil;
import org.eclipse.jface.dialogs.MessageDialog;
import org.jkiss.dbeaver.model.navigator.DBNDatabaseFolder;
import org.jkiss.dbeaver.model.navigator.DBNDatabaseItem;

/** Opens the native handler editor for Create, Edit, and navigator Open. */
public final class HandlerCommand extends AbstractHandler {
    @Override public Object execute(ExecutionEvent event) throws ExecutionException {
        if (!(HandlerUtil.getCurrentSelection(event) instanceof IStructuredSelection selection)) return null;
        Object selected = selection.getFirstElement();
        IEditorInput input;
        if (selected instanceof DBNDatabaseFolder folder && "Handlers".equals(folder.getName())
                && folder.getParentObject() instanceof OrdsTemplate) {
            input = new NewHandlerEditorInput(folder);
        } else if (selected instanceof DBNDatabaseItem item && item.getObject() instanceof OrdsHandler) {
            input = new ExistingHandlerEditorInput(item);
        } else return null;
        try {
            HandlerUtil.getActiveWorkbenchWindow(event).getActivePage().openEditor(input, OrdsHandlerEditor.ID);
        } catch (PartInitException e) {
            MessageDialog.openError(HandlerUtil.getActiveShell(event), "Could not open ORDS handler", e.getMessage());
        }
        return null;
    }
}
