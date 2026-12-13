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

final class CreateTemplateDialog extends TitleAreaDialog {
    private final String moduleName;
    private Text pattern;
    private Text priority;
    private Combo etagType;
    private Text etagQuery;
    private Text comments;
    private OrdsTemplateInput input;
    private final OrdsTemplateInput initial;
    private final OrdsSaveAction<OrdsTemplateInput> saveAction;
    private final OrdsReloadAction<OrdsTemplateInput> reloadAction;

    CreateTemplateDialog(Shell shell, String moduleName) {
        super(shell);
        this.moduleName = moduleName;
        this.initial = null;
        this.saveAction = null;
        this.reloadAction = null;
    }

    CreateTemplateDialog(Shell shell, String moduleName, OrdsTemplateInput initial,
                         OrdsSaveAction<OrdsTemplateInput> saveAction,
                         OrdsReloadAction<OrdsTemplateInput> reloadAction) {
        super(shell);
        this.moduleName = moduleName;
        this.initial = initial;
        this.saveAction = saveAction;
        this.reloadAction = reloadAction;
    }

    OrdsTemplateInput input() {
        return input;
    }

    @Override
    public void create() {
        super.create();
        getShell().setText(initial == null ? "Create ORDS Template" : "Edit ORDS Template");
        setTitle(initial == null ? "Create ORDS Template" : "Edit ORDS Template");
        setMessage(initial == null ? "Create a URI template under module " + moduleName + "."
                : "Edit template properties. Handlers and parameters will be preserved.");
        validate();
    }

    @Override
    protected Control createDialogArea(Composite parent) {
        Composite area = (Composite) super.createDialogArea(parent);
        Composite fields = new Composite(area, SWT.NONE);
        fields.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));
        fields.setLayout(new GridLayout(2, false));
        pattern = textField(fields, "URI pattern", initial == null ? "" : initial.pattern());
        priority = textField(fields, "Priority (0-9)", initial == null ? "0"
                : Integer.toString(initial.priority()));
        new Label(fields, SWT.NONE).setText("ETag type");
        etagType = new Combo(fields, SWT.READ_ONLY);
        etagType.setItems(new String[] {"HASH", "QUERY", "NONE"});
        etagType.select(initial == null ? 0 : switch (initial.etagType()) {
            case "QUERY" -> 1;
            case "NONE" -> 2;
            default -> 0;
        });
        etagType.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        new Label(fields, SWT.NONE).setText("ETag query");
        etagQuery = new Text(fields, SWT.BORDER | SWT.MULTI | SWT.WRAP | SWT.V_SCROLL);
        GridData queryLayout = new GridData(SWT.FILL, SWT.FILL, true, false);
        queryLayout.heightHint = 65;
        etagQuery.setLayoutData(queryLayout);
        etagQuery.setEnabled(initial != null && "QUERY".equals(initial.etagType()));
        if (initial != null && initial.etagQuery() != null) etagQuery.setText(initial.etagQuery());
        new Label(fields, SWT.NONE).setText("Comments");
        comments = new Text(fields, SWT.BORDER | SWT.MULTI | SWT.WRAP | SWT.V_SCROLL);
        GridData commentsLayout = new GridData(SWT.FILL, SWT.FILL, true, true);
        commentsLayout.heightHint = 65;
        comments.setLayoutData(commentsLayout);
        if (initial != null && initial.comments() != null) comments.setText(initial.comments());
        pattern.addModifyListener(e -> validate());
        priority.addModifyListener(e -> validate());
        etagQuery.addModifyListener(e -> validate());
        etagType.addModifyListener(e -> {
            boolean needsQuery = "QUERY".equals(etagType.getText());
            etagQuery.setEnabled(needsQuery);
            if (!needsQuery) {
                etagQuery.setText("");
            }
            validate();
        });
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
        if (pattern == null || getButton(IDialogConstants.OK_ID) == null) {
            return;
        }
        try {
            OrdsTemplateInput.parse(pattern.getText(), priority.getText(), etagType.getText(),
                    etagQuery.getText(), comments.getText());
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
            input = OrdsTemplateInput.parse(pattern.getText(), priority.getText(), etagType.getText(),
                    etagQuery.getText(), comments.getText());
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

    private void apply(OrdsTemplateInput latest) {
        pattern.setText(latest.pattern());
        priority.setText(Integer.toString(latest.priority()));
        etagType.select(switch (latest.etagType()) {
            case "QUERY" -> 1;
            case "NONE" -> 2;
            default -> 0;
        });
        etagQuery.setEnabled("QUERY".equals(latest.etagType()));
        etagQuery.setText(latest.etagQuery() == null ? "" : latest.etagQuery());
        comments.setText(latest.comments() == null ? "" : latest.comments());
        validate();
    }
}
