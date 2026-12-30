package io.github.mki98.dbeaver.ords;

import java.util.List;
import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.jface.dialogs.TitleAreaDialog;
import org.eclipse.swt.SWT;
import org.eclipse.swt.graphics.Point;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Shell;
import org.jkiss.dbeaver.model.preferences.DBPPreferenceStore;

final class OrdsEndpointDialog extends TitleAreaDialog {
    private final DBPPreferenceStore preferences;
    private final String schemaPattern;
    private final String modulePath;
    private final String templatePath;
    private final String method;
    private final String sourceType;
    private final String mimesAllowed;
    private final String sqlSource;
    private final List<OrdsParameterInput> definedParams;
    private OrdsEndpointRequestPanel panel;

    OrdsEndpointDialog(Shell shell, DBPPreferenceStore preferences, String schemaPattern,
                       String modulePath, String templatePath, String method, String sourceType,
                       String mimesAllowed, String sqlSource, List<OrdsParameterInput> definedParams) {
        super(shell);
        setShellStyle(getShellStyle() | SWT.RESIZE);
        this.preferences = preferences;
        this.schemaPattern = schemaPattern;
        this.modulePath = modulePath;
        this.templatePath = templatePath;
        this.method = method == null || method.isBlank() ? "GET" : method;
        this.sourceType = sourceType;
        this.mimesAllowed = mimesAllowed;
        this.sqlSource = sqlSource;
        this.definedParams = definedParams == null ? List.of() : List.copyOf(definedParams);
    }

    @Override protected boolean isResizable() {
        return true;
    }

    @Override protected Point getInitialSize() {
        return new Point(760, 620);
    }

    @Override public void create() {
        super.create();
        getShell().setText("Test ORDS endpoint");
        setTitle("Test " + method + " endpoint");
        setMessage("Configure URL, parameters, auth/headers, and request body. Database wallet credentials are never sent.");
    }

    @Override protected Control createDialogArea(Composite parent) {
        Composite area = (Composite) super.createDialogArea(parent);
        Composite container = new Composite(area, SWT.NONE);
        container.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));
        container.setLayout(new GridLayout(1, false));
        panel = new OrdsEndpointRequestPanel(container, getShell(), preferences, false);
        panel.control().setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));
        panel.refreshHandler(schemaPattern, modulePath, templatePath, method,
                sourceType, mimesAllowed, sqlSource, definedParams, "");
        return area;
    }

    @Override protected void createButtonsForButtonBar(Composite parent) {
        createButton(parent, IDialogConstants.CLOSE_ID, IDialogConstants.CLOSE_LABEL, false);
    }

    @Override protected void buttonPressed(int buttonId) {
        if (buttonId == IDialogConstants.CLOSE_ID) {
            close();
        } else {
            super.buttonPressed(buttonId);
        }
    }
}
