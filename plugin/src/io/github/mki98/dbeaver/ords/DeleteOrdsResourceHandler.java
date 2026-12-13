package io.github.mki98.dbeaver.ords;

import java.lang.reflect.InvocationTargetException;
import java.util.concurrent.atomic.AtomicReference;
import org.eclipse.core.commands.AbstractHandler;
import org.eclipse.core.commands.ExecutionEvent;
import org.eclipse.core.commands.ExecutionException;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.jface.dialogs.ProgressMonitorDialog;
import org.eclipse.jface.viewers.IStructuredSelection;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.ui.handlers.HandlerUtil;
import org.jkiss.dbeaver.DBException;
import org.jkiss.dbeaver.model.navigator.DBNDatabaseItem;
import org.jkiss.dbeaver.utils.RuntimeUtils;

public final class DeleteOrdsResourceHandler extends AbstractHandler {
    @Override
    public Object execute(ExecutionEvent event) throws ExecutionException {
        if (!(HandlerUtil.getCurrentSelection(event) instanceof IStructuredSelection selection)
                || !(selection.getFirstElement() instanceof DBNDatabaseItem node)) return null;
        Object target = node.getObject();
        if (!(target instanceof OrdsModule || target instanceof OrdsTemplate || target instanceof OrdsHandler)) return null;
        Shell shell = HandlerUtil.getActiveShell(event);
        AtomicReference<OrdsDeletePlan> plan = new AtomicReference<>();
        try {
            new ProgressMonitorDialog(shell).run(true, false, progress -> {
                try { plan.set(OrdsDeleteWriter.load(RuntimeUtils.makeMonitor(progress), target)); }
                catch (DBException e) { throw new InvocationTargetException(e); }
            });
            if (!MessageDialog.openConfirm(shell, "Review ORDS deletion", plan.get().confirmationText())) return null;
            AtomicReference<DBException> refreshError = new AtomicReference<>();
            new ProgressMonitorDialog(shell).run(true, false, progress -> {
                var monitor = RuntimeUtils.makeMonitor(progress);
                try {
                    OrdsDeleteWriter.delete(monitor, target, plan.get());
                    try { node.getParentNode().refreshNode(monitor, this); }
                    catch (DBException e) { refreshError.set(e); }
                } catch (DBException e) { throw new InvocationTargetException(e); }
            });
            if (refreshError.get() != null) MessageDialog.openWarning(shell, "ORDS resource deleted",
                    "Deletion succeeded, but the navigator could not refresh. Press F5 to retry. "
                            + refreshError.get().getMessage());
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            MessageDialog.openError(shell, "Could not delete ORDS resource", cause.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return null;
    }
}
