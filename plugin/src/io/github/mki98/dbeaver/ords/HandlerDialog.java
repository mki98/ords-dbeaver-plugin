package io.github.mki98.dbeaver.ords;

import java.util.ArrayList;
import java.util.List;
import java.lang.reflect.InvocationTargetException;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.jface.dialogs.ProgressMonitorDialog;
import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.jface.dialogs.TitleAreaDialog;
import org.eclipse.jface.window.Window;
import org.eclipse.swt.SWT;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Combo;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Table;
import org.eclipse.swt.widgets.TableColumn;
import org.eclipse.swt.widgets.TableItem;
import org.eclipse.swt.widgets.Text;
import org.jkiss.dbeaver.DBException;
import org.jkiss.dbeaver.model.runtime.DBRProgressMonitor;
import org.jkiss.dbeaver.utils.RuntimeUtils;

final class HandlerDialog extends TitleAreaDialog {
    interface SaveAction { void save(DBRProgressMonitor monitor, OrdsHandlerInput input) throws DBException; }
    private static final String[] SOURCE_TYPES = {"json/collection", "json/item", "resource/lob", "plsql/block",
            "json/query", "csv/query", "json/query;type=single", "json/query;type=feed"};
    private final OrdsHandlerWriter.Snapshot original;
    private final SaveAction saveAction;
    private final List<OrdsParameterInput> parameters = new ArrayList<>();
    private Combo method;
    private Combo sourceType;
    private Text source;
    private Text pageSize;
    private Text mimes;
    private Text comments;
    private Table parameterTable;
    private OrdsHandlerInput result;

    HandlerDialog(Shell shell, OrdsHandlerWriter.Snapshot original, SaveAction saveAction) {
        super(shell);
        this.original = original;
        this.saveAction = saveAction;
        if (original != null) parameters.addAll(original.input().parameters());
    }

    OrdsHandlerInput result() { return result; }

    @Override public void create() {
        super.create();
        getShell().setText(original == null ? "Create ORDS Handler" : "Edit ORDS Handler");
        setTitle(getShell().getText());
        setMessage("Define the HTTP method, source, and handler parameters.");
        getShell().setSize(820, 760);
        validate();
    }

    @Override protected Control createDialogArea(Composite parent) {
        Composite area = (Composite) super.createDialogArea(parent);
        Composite fields = new Composite(area, SWT.NONE);
        fields.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));
        fields.setLayout(new GridLayout(2, false));
        OrdsHandlerInput old = original == null ? null : original.input();
        method = combo(fields, "Method", new String[] {"GET", "POST", "PUT", "DELETE"}, old == null ? "GET" : old.method());
        sourceType = combo(fields, "Source type", SOURCE_TYPES, old == null ? "json/collection" : old.sourceType());
        new Label(fields, SWT.NONE).setText("SQL or PL/SQL source");
        source = new Text(fields, SWT.BORDER | SWT.MULTI | SWT.H_SCROLL | SWT.V_SCROLL);
        GridData sourceLayout = new GridData(SWT.FILL, SWT.FILL, true, true);
        sourceLayout.heightHint = 200;
        source.setLayoutData(sourceLayout);
        source.setText(old == null ? "" : old.source());
        pageSize = text(fields, "Items per page (blank = module default)",
                old == null || old.itemsPerPage() == null ? "" : old.itemsPerPage().toString());
        mimes = text(fields, "Allowed MIME types (POST/PUT)", old == null || old.mimesAllowed() == null ? "" : old.mimesAllowed());
        comments = text(fields, "Comments", old == null || old.comments() == null ? "" : old.comments());
        new Label(fields, SWT.NONE).setText("Parameters");
        Composite parameterArea = new Composite(fields, SWT.NONE);
        parameterArea.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));
        parameterArea.setLayout(new GridLayout(1, false));
        parameterTable = new Table(parameterArea, SWT.BORDER | SWT.FULL_SELECTION | SWT.SINGLE);
        parameterTable.setHeaderVisible(true);
        parameterTable.setLinesVisible(true);
        GridData tableLayout = new GridData(SWT.FILL, SWT.FILL, true, true);
        tableLayout.heightHint = 110;
        parameterTable.setLayoutData(tableLayout);
        for (String header : new String[] {"Name", "Bind", "Source", "Type", "Access"}) {
            TableColumn column = new TableColumn(parameterTable, SWT.NONE);
            column.setText(header);
            column.setWidth(header.equals("Name") ? 170 : 105);
        }
        Composite buttons = new Composite(parameterArea, SWT.NONE);
        buttons.setLayout(new GridLayout(3, false));
        Button add = new Button(buttons, SWT.PUSH);
        add.setText("Add...");
        add.addListener(SWT.Selection, e -> editParameter(-1));
        Button edit = new Button(buttons, SWT.PUSH);
        edit.setText("Edit...");
        edit.addListener(SWT.Selection, e -> editParameter(parameterTable.getSelectionIndex()));
        Button remove = new Button(buttons, SWT.PUSH);
        remove.setText("Remove");
        remove.addListener(SWT.Selection, e -> {
            int selected = parameterTable.getSelectionIndex();
            if (selected >= 0) {
                parameters.remove(selected);
                redrawParameters();
                validate();
            }
        });
        redrawParameters();
        method.addModifyListener(e -> validate());
        sourceType.addModifyListener(e -> validate());
        source.addModifyListener(e -> validate());
        pageSize.addModifyListener(e -> validate());
        mimes.addModifyListener(e -> validate());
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

    private void editParameter(int index) {
        if (index < -1 || index >= parameters.size()) return;
        ParameterDialog dialog = new ParameterDialog(getShell(), index == -1 ? null : parameters.get(index));
        if (dialog.open() == Window.OK) {
            if (index == -1) parameters.add(dialog.result());
            else parameters.set(index, dialog.result());
            redrawParameters();
            validate();
        }
    }

    private void redrawParameters() {
        parameterTable.removeAll();
        for (OrdsParameterInput parameter : parameters) {
            TableItem item = new TableItem(parameterTable, SWT.NONE);
            item.setText(new String[] {parameter.name(), parameter.bindName() == null ? "" : parameter.bindName(),
                    parameter.sourceType(), parameter.paramType(), parameter.accessMethod()});
        }
    }

    private void validate() {
        if (method == null || getButton(IDialogConstants.OK_ID) == null) return;
        try {
            OrdsHandlerInput.parse(method.getText(), sourceType.getText(), source.getText(), pageSize.getText(),
                    mimes.getText(), comments.getText(), parameters);
            setErrorMessage(null);
            getButton(IDialogConstants.OK_ID).setEnabled(true);
        } catch (IllegalArgumentException e) {
            setErrorMessage(e.getMessage());
            getButton(IDialogConstants.OK_ID).setEnabled(false);
        }
    }

    @Override protected void okPressed() {
        result = OrdsHandlerInput.parse(method.getText(), sourceType.getText(), source.getText(),
                pageSize.getText(), mimes.getText(), comments.getText(), parameters);
        try {
            new ProgressMonitorDialog(getShell()).run(true, false, progress -> {
                try {
                    saveAction.save(RuntimeUtils.makeMonitor(progress), result);
                } catch (DBException e) {
                    throw new InvocationTargetException(e);
                }
            });
            super.okPressed();
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            MessageDialog.openError(getShell(), "Could not save ORDS handler", cause.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
