package io.github.mki98.dbeaver.wallet;

import java.nio.file.Path;
import java.util.List;

import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.jface.dialogs.TitleAreaDialog;
import org.eclipse.swt.SWT;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Combo;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.FileDialog;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Text;

/** One form for wallet ZIP, alias, connection name, and optional database credentials. */
public final class WalletImportDialog extends TitleAreaDialog {
    private Text zipField;
    private Combo aliasField;
    private Text nameField;
    private Text userField;
    private Text passwordField;

    public WalletImportDialog(Shell parent) { super(parent); }

    @Override
    protected Control createDialogArea(Composite parent) {
        Composite base = (Composite) super.createDialogArea(parent);
        setTitle("Import Oracle wallet connection");
        setMessage("Choose a wallet ZIP. The importer creates a separate wallet directory and Oracle connection.");
        Composite content = new Composite(base, SWT.NONE);
        content.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));
        content.setLayout(new GridLayout(3, false));

        label(content, "Wallet ZIP");
        zipField = new Text(content, SWT.BORDER);
        zipField.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        Button browse = new Button(content, SWT.PUSH);
        browse.setText("Browse...");
        browse.addListener(SWT.Selection, e -> chooseZip());

        label(content, "TNS alias");
        aliasField = new Combo(content, SWT.DROP_DOWN | SWT.READ_ONLY);
        aliasField.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        new Label(content, SWT.NONE);

        label(content, "Connection name");
        nameField = new Text(content, SWT.BORDER);
        nameField.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        new Label(content, SWT.NONE);

        label(content, "Database user (optional)");
        userField = new Text(content, SWT.BORDER);
        userField.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        new Label(content, SWT.NONE);

        label(content, "Database password (optional)");
        passwordField = new Text(content, SWT.BORDER | SWT.PASSWORD);
        passwordField.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        new Label(content, SWT.NONE);
        return base;
    }

    private static void label(Composite parent, String text) {
        Label label = new Label(parent, SWT.NONE);
        label.setText(text);
    }

    private void chooseZip() {
        FileDialog picker = new FileDialog(getShell(), SWT.OPEN);
        picker.setFilterExtensions(new String[] {"*.zip", "*.*"});
        String selected = picker.open();
        if (selected == null) return;
        try {
            List<String> aliases = WalletArchive.aliases(Path.of(selected));
            zipField.setText(selected);
            aliasField.setItems(aliases.toArray(String[]::new));
            aliasField.select(0);
            if (nameField.getText().isBlank()) nameField.setText("Oracle Wallet " + aliases.get(0));
            setErrorMessage(null);
        } catch (Exception ex) {
            aliasField.removeAll();
            setErrorMessage(ex.getMessage());
        }
    }

    @Override
    protected void okPressed() {
        try {
            if (zipField.getText().isBlank()) throw new IllegalArgumentException("Choose a wallet ZIP.");
            if (aliasField.getSelectionIndex() < 0) throw new IllegalArgumentException("Choose a TNS alias.");
            WalletImporter.importWallet(Path.of(zipField.getText()), aliasField.getText(), nameField.getText(),
                    userField.getText(), passwordField.getText());
            super.okPressed();
        } catch (Exception ex) {
            setErrorMessage(ex.getMessage() == null ? "Could not create Oracle connection." : ex.getMessage());
        }
    }

    @Override
    protected void createButtonsForButtonBar(Composite parent) {
        createButton(parent, IDialogConstants.OK_ID, "Import and Connect", true);
        createButton(parent, IDialogConstants.CANCEL_ID, IDialogConstants.CANCEL_LABEL, false);
    }
}
