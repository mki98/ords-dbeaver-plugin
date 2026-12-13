package io.github.mki98.dbeaver.ords;

import java.lang.reflect.InvocationTargetException;
import java.util.concurrent.atomic.AtomicReference;
import org.eclipse.core.commands.AbstractHandler;
import org.eclipse.core.commands.ExecutionEvent;
import org.eclipse.core.commands.ExecutionException;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.jface.dialogs.ProgressMonitorDialog;
import org.eclipse.jface.window.Window;
import org.eclipse.jface.viewers.IStructuredSelection;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.ui.handlers.HandlerUtil;
import org.jkiss.dbeaver.DBException;
import org.jkiss.dbeaver.model.navigator.DBNDatabaseFolder;
import org.jkiss.dbeaver.utils.RuntimeUtils;

public final class CreateModuleHandler extends AbstractHandler {
    @Override
    public Object execute(ExecutionEvent event) throws ExecutionException {
        if (!(HandlerUtil.getCurrentSelection(event) instanceof IStructuredSelection selection)
                || !(selection.getFirstElement() instanceof DBNDatabaseFolder folder)
                || !"REST Resources".equals(folder.getName())
                || !(folder.getParentObject() instanceof OrdsOracleSchema schema)) {
            return null;
        }
        Shell shell = HandlerUtil.getActiveShell(event);
        CreateModuleDialog dialog = new CreateModuleDialog(shell);
        if (dialog.open() != Window.OK) {
            return null;
        }
        AtomicReference<DBException> refreshError = new AtomicReference<>();
        try {
            new ProgressMonitorDialog(shell).run(true, false, progress -> {
                var monitor = RuntimeUtils.makeMonitor(progress);
                try {
                    OrdsModuleWriter.create(monitor, schema, dialog.input());
                    try {
                        folder.refreshNode(monitor, this);
                    } catch (DBException e) {
                        refreshError.set(e);
                    }
                } catch (DBException e) {
                    throw new InvocationTargetException(e);
                }
            });
            if (refreshError.get() != null) {
                MessageDialog.openWarning(shell, "ORDS module created",
                        "The module was created, but the REST Resources folder could not refresh. "
                                + "Press F5 to retry. " + refreshError.get().getMessage());
            }
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            MessageDialog.openError(shell, "Could not create ORDS module", cause.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return null;
    }
}
