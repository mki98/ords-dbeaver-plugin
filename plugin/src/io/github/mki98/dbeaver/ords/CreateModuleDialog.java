package io.github.mki98.dbeaver.ords;

import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.jface.dialogs.TitleAreaDialog;
import org.eclipse.swt.SWT;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Combo;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Text;

final class CreateModuleDialog extends TitleAreaDialog {
    private Text name;
    private Text basePath;
    private Text itemsPerPage;
    private Combo status;
    private Text comments;
    private OrdsModuleInput input;
    private final OrdsModuleInput initial;
    private final OrdsSaveAction<OrdsModuleInput> saveAction;
    private final OrdsReloadAction<OrdsModuleInput> reloadAction;

    CreateModuleDialog(Shell shell) {
        super(shell);
        initial = null;
        saveAction = null;
        reloadAction = null;
    }

    CreateModuleDialog(Shell shell, OrdsModuleInput initial, OrdsSaveAction<OrdsModuleInput> saveAction,
                       OrdsReloadAction<OrdsModuleInput> reloadAction) {
        super(shell);
        this.initial = initial;
        this.saveAction = saveAction;
        this.reloadAction = reloadAction;
    }

    OrdsModuleInput input() {
        return input;
    }

    @Override
    public void create() {
        super.create();
        getShell().setText(initial == null ? "Create ORDS Module" : "Edit ORDS Module");
        setTitle(initial == null ? "Create ORDS Module" : "Edit ORDS Module");
        setMessage(initial == null ? "Create a module in the connected REST-enabled schema."
                : "Edit module properties. Templates, handlers, and parameters will be preserved.");
        validate();
    }

    @Override
    protected Control createDialogArea(Composite parent) {
        Composite area = (Composite) super.createDialogArea(parent);
        Composite fields = new Composite(area, SWT.NONE);
        fields.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));
        fields.setLayout(new GridLayout(2, false));
        name = textField(fields, "Module name", initial == null ? "" : initial.name());
        basePath = textField(fields, "Base path", initial == null ? "/" : initial.basePath());
        itemsPerPage = textField(fields, "Items per page", initial == null ? "25"
                : Integer.toString(initial.itemsPerPage()));
        new Label(fields, SWT.NONE).setText("Status");
        status = new Combo(fields, SWT.READ_ONLY);
        status.setItems(new String[] {"PUBLISHED", "NOT_PUBLISHED"});
        status.select(initial != null && "NOT_PUBLISHED".equals(initial.status()) ? 1 : 0);
        status.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        new Label(fields, SWT.NONE).setText("Comments");
        comments = new Text(fields, SWT.BORDER | SWT.MULTI | SWT.WRAP | SWT.V_SCROLL);
        GridData commentsLayout = new GridData(SWT.FILL, SWT.FILL, true, true);
        commentsLayout.heightHint = 75;
        comments.setLayoutData(commentsLayout);
        if (initial != null && initial.comments() != null) comments.setText(initial.comments());
        name.addModifyListener(e -> validate());
        basePath.addModifyListener(e -> validate());
        itemsPerPage.addModifyListener(e -> validate());
        status.addModifyListener(e -> validate());
        return area;
    }

    private static Text textField(Composite parent, String label, String initial) {
        new Label(parent, SWT.NONE).setText(label);
        Text field = new Text(parent, SWT.BORDER);
        field.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        field.setText(initial);
        return field;
    }

    private void validate() {
        if (name == null || getButton(IDialogConstants.OK_ID) == null) {
            return;
        }
        try {
            OrdsModuleInput.parse(name.getText(), basePath.getText(), itemsPerPage.getText(),
                    status.getText(), comments.getText());
            setErrorMessage(null);
            getButton(IDialogConstants.OK_ID).setEnabled(true);
        } catch (IllegalArgumentException e) {
            setErrorMessage(e.getMessage());
            getButton(IDialogConstants.OK_ID).setEnabled(false);
        }
    }

    @Override
    protected void okPressed() {
        try {
            input = OrdsModuleInput.parse(name.getText(), basePath.getText(), itemsPerPage.getText(),
                    status.getText(), comments.getText());
            if (saveAction != null) saveAction.save(getShell(), input);
            super.okPressed();
        } catch (OrdsConflictException conflict) {
            if (new MessageDialog(getShell(), "ORDS resource changed", null,
                    conflict.getMessage() + "\n\nReload database values or review your draft?",
                    MessageDialog.WARNING, new String[] {"Reload", "Review Draft"}, 1).open() == 0) {
                try { apply(reloadAction.reload(getShell())); }
                catch (org.jkiss.dbeaver.DBException e) { setErrorMessage(e.getMessage()); }
            } else {
                setErrorMessage(conflict.getMessage());
            }
        } catch (IllegalArgumentException | org.jkiss.dbeaver.DBException e) {
            setErrorMessage(e.getMessage());
        }
    }

    private void apply(OrdsModuleInput latest) {
        name.setText(latest.name());
        basePath.setText(latest.basePath());
        itemsPerPage.setText(Integer.toString(latest.itemsPerPage()));
        status.select("NOT_PUBLISHED".equals(latest.status()) ? 1 : 0);
        comments.setText(latest.comments() == null ? "" : latest.comments());
        validate();
    }
}
