package io.github.mki98.dbeaver.ords;

import java.net.URI;
import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.jface.dialogs.TitleAreaDialog;
import org.eclipse.swt.SWT;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Text;

final class OrdsEndpointDialog extends TitleAreaDialog {
    private final String method;
    private final String initialUrl;
    private final URI base;
    private Text url;
    private Text body;
    private URI requested;
    private String requestBody;

    OrdsEndpointDialog(Shell shell, String method, URI base, String initialUrl) {
        super(shell);
        this.method = method;
        this.base = base;
        this.initialUrl = initialUrl;
    }

    URI requested() { return requested; }
    String requestBody() { return requestBody; }

    @Override public void create() {
        super.create();
        getShell().setText("Test ORDS endpoint");
        setTitle("Test " + method + " endpoint");
        setMessage("Review the URL and request body. Database wallet credentials are never sent.");
        validate();
    }

    @Override protected Control createDialogArea(Composite parent) {
        Composite area = (Composite) super.createDialogArea(parent);
        Composite fields = new Composite(area, SWT.NONE);
        fields.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));
        fields.setLayout(new GridLayout(1, false));
        new Label(fields, SWT.NONE).setText("Endpoint URL (replace :path placeholders)");
        url = new Text(fields, SWT.BORDER);
        url.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        url.setText(initialUrl);
        new Label(fields, SWT.NONE).setText("Request body (optional)");
        body = new Text(fields, SWT.BORDER | SWT.MULTI | SWT.WRAP | SWT.V_SCROLL);
        GridData layout = new GridData(SWT.FILL, SWT.FILL, true, true);
        layout.heightHint = 120;
        body.setLayoutData(layout);
        url.addModifyListener(e -> validate());
        return area;
    }

    private void validate() {
        if (url == null || getButton(IDialogConstants.OK_ID) == null) return;
        try {
            OrdsEndpointUrl.requestUrl(url.getText(), base);
            setErrorMessage(null);
            getButton(IDialogConstants.OK_ID).setEnabled(true);
        } catch (IllegalArgumentException e) {
            setErrorMessage(e.getMessage());
            getButton(IDialogConstants.OK_ID).setEnabled(false);
        }
    }

    @Override protected void okPressed() {
        requested = OrdsEndpointUrl.requestUrl(url.getText(), base);
        requestBody = body.getText();
        super.okPressed();
    }
}
