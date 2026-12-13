package io.github.mki98.dbeaver.ords;

import org.eclipse.jface.dialogs.IDialogConstants;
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

final class ParameterDialog extends TitleAreaDialog {
    private final OrdsParameterInput initial;
    private Text name;
    private Text bind;
    private Combo source;
    private Combo type;
    private Combo access;
    private Text comments;
    private OrdsParameterInput result;

    ParameterDialog(Shell shell, OrdsParameterInput initial) {
        super(shell);
        this.initial = initial;
    }

    OrdsParameterInput result() { return result; }

    @Override public void create() {
        super.create();
        getShell().setText(initial == null ? "Add Handler Parameter" : "Edit Handler Parameter");
        setTitle(getShell().getText());
        validate();
    }

    @Override protected Control createDialogArea(Composite parent) {
        Composite area = (Composite) super.createDialogArea(parent);
        Composite fields = new Composite(area, SWT.NONE);
        fields.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));
        fields.setLayout(new GridLayout(2, false));
        name = text(fields, "Name", initial == null ? "" : initial.name());
        bind = text(fields, "Bind variable (optional)", initial == null || initial.bindName() == null ? "" : initial.bindName());
        source = combo(fields, "Source", new String[] {"HEADER", "RESPONSE", "URI"}, initial == null ? "HEADER" : initial.sourceType());
        type = combo(fields, "Type", new String[] {"STRING", "INT", "DOUBLE", "BOOLEAN", "LONG", "TIMESTAMP", "RESULTSET"},
                initial == null ? "STRING" : initial.paramType());
        access = combo(fields, "Access", new String[] {"IN", "OUT", "INOUT"}, initial == null ? "IN" : initial.accessMethod());
        comments = text(fields, "Comments", initial == null || initial.comments() == null ? "" : initial.comments());
        name.addModifyListener(e -> validate());
        bind.addModifyListener(e -> validate());
        return area;
    }

    private static Text text(Composite parent, String label, String value) {
        new Label(parent, SWT.NONE).setText(label);
        Text field = new Text(parent, SWT.BORDER);
        field.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        field.setText(value);
        return field;
    }

    private static Combo combo(Composite parent, String label, String[] values, String selected) {
        new Label(parent, SWT.NONE).setText(label);
        Combo field = new Combo(parent, SWT.READ_ONLY);
        field.setItems(values);
        field.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        field.setText(selected);
        return field;
    }

    private void validate() {
        if (name == null || getButton(IDialogConstants.OK_ID) == null) return;
        try {
            OrdsParameterInput.parse(name.getText(), bind.getText(), source.getText(), type.getText(),
                    access.getText(), comments.getText());
            setErrorMessage(null);
            getButton(IDialogConstants.OK_ID).setEnabled(true);
        } catch (IllegalArgumentException e) {
            setErrorMessage(e.getMessage());
            getButton(IDialogConstants.OK_ID).setEnabled(false);
        }
    }

    @Override protected void okPressed() {
        result = OrdsParameterInput.parse(name.getText(), bind.getText(), source.getText(), type.getText(),
                access.getText(), comments.getText());
        super.okPressed();
    }
}
