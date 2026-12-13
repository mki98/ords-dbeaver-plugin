package io.github.mki98.dbeaver.ords;

import java.lang.reflect.InvocationTargetException;
import java.util.concurrent.atomic.AtomicReference;
import org.eclipse.core.commands.AbstractHandler;
import org.eclipse.core.commands.ExecutionEvent;
import org.eclipse.core.commands.ExecutionException;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.jface.dialogs.ProgressMonitorDialog;
import org.eclipse.jface.viewers.IStructuredSelection;
import org.eclipse.jface.window.Window;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.ui.handlers.HandlerUtil;
import org.jkiss.dbeaver.DBException;
import org.jkiss.dbeaver.model.navigator.DBNDatabaseItem;
import org.jkiss.dbeaver.utils.RuntimeUtils;

public final class EditOrdsParentHandler extends AbstractHandler {
    @Override public Object execute(ExecutionEvent event) throws ExecutionException {
        if (!(HandlerUtil.getCurrentSelection(event) instanceof IStructuredSelection selection)
                || !(selection.getFirstElement() instanceof DBNDatabaseItem node)) return null;
        Object selected = node.getObject();
        if (!(selected instanceof OrdsModule || selected instanceof OrdsTemplate)) return null;
        OrdsModule module = selected instanceof OrdsModule m ? m : ((OrdsTemplate) selected).getParentObject();
        Shell shell = HandlerUtil.getActiveShell(event);
        AtomicReference<OrdsHierarchyEditor.Snapshot> original = new AtomicReference<>();
        try {
            original.set(load(shell, module));
        } catch (DBException e) {
            MessageDialog.openError(shell, "Could not load ORDS resource", e.getMessage());
            return null;
        }
        OrdsSaveAction<OrdsModuleInput> saveModule = (dialogShell, input) -> save(dialogShell, progress ->
                OrdsHierarchyEditor.saveModule(RuntimeUtils.makeMonitor(progress), module, original.get(), input));
        OrdsSaveAction<OrdsTemplateInput> saveTemplate = (dialogShell, input) -> save(dialogShell, progress ->
                OrdsHierarchyEditor.saveTemplate(RuntimeUtils.makeMonitor(progress),
                        (OrdsTemplate) selected, original.get(), input));
        OrdsReloadAction<OrdsModuleInput> reloadModule = dialogShell -> {
            OrdsHierarchyEditor.Snapshot latest = load(dialogShell, module);
            original.set(latest);
            return latest.module();
        };
        OrdsReloadAction<OrdsTemplateInput> reloadTemplate = dialogShell -> {
            OrdsHierarchyEditor.Snapshot latest = load(dialogShell, module);
            OrdsTemplate template = (OrdsTemplate) selected;
            OrdsTemplateInput current = latest.templates().stream()
                    .filter(row -> row.id() == template.id()).map(row -> row.input()).findFirst()
                    .orElseThrow(() -> new DBException("This template was removed. Refresh (F5) before editing."));
            original.set(latest);
            return current;
        };
        int result;
        if (selected instanceof OrdsModule) {
            result = new CreateModuleDialog(shell, original.get().module(), saveModule, reloadModule).open();
        } else {
            OrdsTemplate template = (OrdsTemplate) selected;
            OrdsTemplateInput input = original.get().templates().stream()
                    .filter(row -> row.id() == template.id()).map(row -> row.input()).findFirst().orElse(null);
            if (input == null) {
                MessageDialog.openError(shell, "ORDS template changed", "Refresh (F5) and reopen the template.");
                return null;
            }
            result = new CreateTemplateDialog(shell, module.getName(), input, saveTemplate, reloadTemplate).open();
        }
        if (result == Window.OK) {
            AtomicReference<DBException> refreshError = new AtomicReference<>();
            try {
                new ProgressMonitorDialog(shell).run(true, false, progress -> {
                    try { node.getParentNode().refreshNode(RuntimeUtils.makeMonitor(progress), this); }
                    catch (DBException e) { refreshError.set(e); }
                });
            } catch (InvocationTargetException e) {
                refreshError.set(new DBException("Navigator refresh failed: " + e.getMessage(), e));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            if (refreshError.get() != null) {
                MessageDialog.openWarning(shell, "ORDS resource edited",
                        "Save succeeded, but the navigator could not refresh. Press F5 to retry. "
                                + refreshError.get().getMessage());
            }
        }
        return null;
    }

    private static void save(Shell shell, OrdsWork work) throws DBException {
        try {
            new ProgressMonitorDialog(shell).run(true, false, progress -> {
                try { work.run(progress); }
                catch (DBException e) { throw new InvocationTargetException(e); }
            });
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            if (cause instanceof DBException dbError) throw dbError;
            throw new DBException("Could not save ORDS resource: " + cause.getMessage(), cause);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new DBException("Save was interrupted; review the resource before retrying.", e);
        }
    }

    private static OrdsHierarchyEditor.Snapshot load(Shell shell, OrdsModule module) throws DBException {
        AtomicReference<OrdsHierarchyEditor.Snapshot> snapshot = new AtomicReference<>();
        try {
            new ProgressMonitorDialog(shell).run(true, false, progress -> {
                try { snapshot.set(OrdsHierarchyEditor.load(RuntimeUtils.makeMonitor(progress), module)); }
                catch (DBException e) { throw new InvocationTargetException(e); }
            });
            return snapshot.get();
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            if (cause instanceof DBException dbError) throw dbError;
            throw new DBException("Could not load ORDS resource: " + cause.getMessage(), cause);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new DBException("Loading the ORDS resource was interrupted.", e);
        }
    }

    private interface OrdsWork {
        void run(org.eclipse.core.runtime.IProgressMonitor progress) throws DBException;
    }
}
