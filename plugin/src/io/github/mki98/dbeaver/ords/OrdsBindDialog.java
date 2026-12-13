package io.github.mki98.dbeaver.ords;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.jface.dialogs.TitleAreaDialog;
import org.eclipse.swt.SWT;
import org.eclipse.swt.custom.ScrolledComposite;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Combo;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Text;

/** Prompts for :bind parameter directions, types, and values before worksheet execution. */
final class OrdsBindDialog extends TitleAreaDialog {
    private static final String[] DIRECTIONS = {"IN", "OUT", "INOUT"};
    private static final String[] TYPES = {"STRING", "INT", "LONG", "DOUBLE", "BOOLEAN", "TIMESTAMP", "RESULTSET"};

    private static final class RowControls {
        final String name;
        Combo direction;
        Combo type;
        Text value;
        Button nullCheck;

        RowControls(String name) {
            this.name = name;
        }
    }

    private final List<OrdsWorksheetSql.BindSpec> initialSpecs;
    private final List<RowControls> rows = new ArrayList<>();
    private final Map<String, OrdsWorksheetSql.BindSpec> result = new LinkedHashMap<>();

    OrdsBindDialog(Shell shell, List<OrdsWorksheetSql.BindSpec> initialSpecs) {
        super(shell);
        this.initialSpecs = initialSpecs;
    }

    Map<String, OrdsWorksheetSql.BindSpec> values() {
        return result;
    }

    @Override public void create() {
        super.create();
        getShell().setText("Bind Parameters");
        setTitle("Bind Parameters");
        setMessage("Enter values for SQL/PLSQL :bind variables. Pre-filled from Handler Parameters.");
        validate();
    }

    @Override protected boolean isResizable() {
        return true;
    }

    @Override protected Control createDialogArea(Composite parent) {
        Composite area = (Composite) super.createDialogArea(parent);
        ScrolledComposite scroll = new ScrolledComposite(area, SWT.V_SCROLL | SWT.H_SCROLL);
        scroll.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));
        scroll.setExpandHorizontal(true);
        scroll.setExpandVertical(true);

        Composite grid = new Composite(scroll, SWT.NONE);
        grid.setLayout(new GridLayout(5, false));

        headerLabel(grid, "Bind");
        headerLabel(grid, "Direction");
        headerLabel(grid, "Type");
        headerLabel(grid, "Value");
        headerLabel(grid, "Null");

        Text firstEditable = null;
        for (OrdsWorksheetSql.BindSpec spec : initialSpecs) {
            RowControls row = new RowControls(spec.name());
            Label nameLabel = new Label(grid, SWT.NONE);
            nameLabel.setText(":" + spec.name());

            row.direction = new Combo(grid, SWT.READ_ONLY);
            row.direction.setItems(DIRECTIONS);
            row.direction.setText(spec.direction());

            row.type = new Combo(grid, SWT.READ_ONLY);
            row.type.setItems(TYPES);
            row.type.setText(spec.type());

            row.value = new Text(grid, SWT.BORDER);
            GridData valData = new GridData(SWT.FILL, SWT.CENTER, true, false);
            valData.widthHint = 220;
            row.value.setLayoutData(valData);
            row.value.setText(spec.value() == null ? "" : spec.value());

            row.nullCheck = new Button(grid, SWT.CHECK);
            row.nullCheck.setText("Null");
            row.nullCheck.setSelection(spec.isNull());

            row.direction.addListener(SWT.Selection, e -> {
                updateRowEnabled(row);
                validate();
            });
            row.type.addListener(SWT.Selection, e -> validate());
            row.value.addModifyListener(e -> validate());
            row.nullCheck.addListener(SWT.Selection, e -> {
                updateRowEnabled(row);
                validate();
            });

            updateRowEnabled(row);
            if (firstEditable == null && !"OUT".equals(spec.direction()) && !spec.isNull()) {
                firstEditable = row.value;
            }
            rows.add(row);
        }

        scroll.setContent(grid);
        scroll.setMinSize(grid.computeSize(SWT.DEFAULT, SWT.DEFAULT));
        GridData scrollData = (GridData) scroll.getLayoutData();
        scrollData.heightHint = Math.min(320, Math.max(120, 48 + initialSpecs.size() * 34));
        if (firstEditable != null) {
            firstEditable.setFocus();
            firstEditable.selectAll();
        }
        return area;
    }

    private static void headerLabel(Composite parent, String text) {
        Label label = new Label(parent, SWT.NONE);
        label.setText(text);
    }

    private static void updateRowEnabled(RowControls row) {
        boolean isOut = "OUT".equals(row.direction.getText());
        row.nullCheck.setEnabled(!isOut);
        row.value.setEnabled(!isOut && !row.nullCheck.getSelection());
    }

    private void validate() {
        Button ok = getButton(IDialogConstants.OK_ID);
        if (ok == null) return;
        for (RowControls row : rows) {
            String dir = row.direction.getText();
            String type = row.type.getText();
            if ("OUT".equals(dir) || row.nullCheck.getSelection()) continue;
            String val = row.value.getText();
            if (!"STRING".equals(type) && val.isBlank()) continue;
            String err = validateValue(row.name, type, val);
            if (err != null) {
                setErrorMessage(err);
                ok.setEnabled(false);
                return;
            }
        }
        setErrorMessage(null);
        ok.setEnabled(true);
    }

    private static String validateValue(String name, String type, String value) {
        String trimmed = value.trim();
        try {
            switch (type) {
                case "INT" -> Integer.parseInt(trimmed);
                case "LONG" -> Long.parseLong(trimmed);
                case "DOUBLE" -> Double.parseDouble(trimmed);
                case "BOOLEAN" -> {
                    if (!"true".equalsIgnoreCase(trimmed) && !"false".equalsIgnoreCase(trimmed)
                            && !"1".equals(trimmed) && !"0".equals(trimmed)) {
                        return "Bind :" + name + " expects true/false or 1/0.";
                    }
                }
                case "TIMESTAMP" -> parseTimestampCheck(trimmed);
                default -> { }
            }
            return null;
        } catch (Exception e) {
            return "Invalid " + type + " value for :" + name + ".";
        }
    }

    private static void parseTimestampCheck(String value) {
        try {
            Timestamp.valueOf(value);
            return;
        } catch (IllegalArgumentException ignored) {
        }
        try {
            Instant.parse(value);
            return;
        } catch (Exception ignored) {
        }
        try {
            OffsetDateTime.parse(value);
            return;
        } catch (Exception ignored) {
        }
        try {
            LocalDateTime.parse(value);
            return;
        } catch (Exception ignored) {
        }
        LocalDate.parse(value);
    }

    @Override protected void okPressed() {
        result.clear();
        for (RowControls row : rows) {
            OrdsWorksheetSql.BindSpec spec = new OrdsWorksheetSql.BindSpec(
                    row.name,
                    row.direction.getText(),
                    row.type.getText(),
                    row.value.getText(),
                    row.nullCheck.getSelection());
            result.put(row.name.toUpperCase(Locale.ROOT), spec);
        }
        super.okPressed();
    }
}
