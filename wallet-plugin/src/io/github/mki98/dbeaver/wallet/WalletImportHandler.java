package io.github.mki98.dbeaver.wallet;

import org.eclipse.core.commands.AbstractHandler;
import org.eclipse.core.commands.ExecutionEvent;
import org.eclipse.core.commands.ExecutionException;
import org.jkiss.dbeaver.ui.UIUtils;

public final class WalletImportHandler extends AbstractHandler {
    @Override
    public Object execute(ExecutionEvent event) throws ExecutionException {
        new WalletImportDialog(UIUtils.getActiveShell()).open();
        return null;
    }
}
