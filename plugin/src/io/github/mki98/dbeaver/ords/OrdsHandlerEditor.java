package io.github.mki98.dbeaver.ords;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.jface.window.Window;
import org.eclipse.swt.SWT;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.layout.RowLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Combo;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Table;
import org.eclipse.swt.widgets.TableColumn;
import org.eclipse.swt.widgets.TableItem;
import org.eclipse.swt.widgets.Text;
import org.eclipse.ui.IEditorInput;
import org.eclipse.ui.IEditorSite;
import org.eclipse.ui.PartInitException;
import org.jkiss.dbeaver.DBException;
import org.jkiss.dbeaver.model.navigator.DBNDatabaseFolder;
import org.jkiss.dbeaver.model.navigator.DBNDatabaseItem;
import org.jkiss.dbeaver.model.navigator.DBNDatabaseNode;
import org.jkiss.dbeaver.model.preferences.DBPPreferenceStore;
import org.jkiss.dbeaver.ui.editors.IDatabaseEditorInput;
import org.jkiss.dbeaver.ui.editors.MultiPageAbstractEditor;
import org.jkiss.dbeaver.utils.RuntimeUtils;

/** Main-area editor for an ORDS handler. SQL uses DBeaver's native SQL editor services. */
public final class OrdsHandlerEditor extends MultiPageAbstractEditor {
    public static final String ID = "io.github.mki98.dbeaver.ords.handlerEditor";
    private static final String[] SOURCE_TYPES = {"json/collection", "json/item", "resource/lob", "plsql/block",
            "json/query", "csv/query", "json/query;type=single", "json/query;type=feed"};

    private OrdsTemplate template;
    private DBNDatabaseNode refreshNode;
    private OrdsHandlerWriter.Snapshot original;
    private final List<OrdsParameterInput> parameters = new ArrayList<>();
    private OrdsHandlerSourcePage sqlPage;
    private String sourceAtOpen = "";
    private boolean newHandler;
    private boolean fieldsDirty;
    private Combo method;
    private Combo sourceType;
    private Text pageSize;
    private Text mimes;
    private Text comments;
    private Label validation;
    private Table parameterTable;
    private int sqlIndex = -1;
    private int parametersIndex = -1;
    private int propertiesIndex = -1;
    private int testEndpointIndex = -1;
    private Label testNotice;
    private Label testSchemaPatternValue;
    private Label testModuleValue;
    private Label testTemplateValue;
    private Label testMethodValue;
    private Text testBaseUrl;
    private Text testEndpointUrl;
    private Text testRequestBody;
    private Button sendTestButton;
    private Label testValidation;
    private Text testResponse;
    private String schemaPattern = "";
    private final Map<String, Text> placeholderInputs = new LinkedHashMap<>();
    private boolean updatingUrl;
    private boolean testRunning;

    @Override public void init(IEditorSite site, IEditorInput input) throws PartInitException {
        if (!(input instanceof IDatabaseEditorInput databaseInput)) {
            throw new PartInitException("An ORDS navigator input is required.");
        }
        DBNDatabaseNode node = databaseInput.getNavigatorNode();
        OrdsHandler handler = null;
        if (node instanceof DBNDatabaseFolder folder && "Handlers".equals(folder.getName())
                && folder.getParentObject() instanceof OrdsTemplate parent) {
            template = parent;
            refreshNode = folder;
            newHandler = true;
        } else if (node instanceof DBNDatabaseItem item && item.getObject() instanceof OrdsHandler selected
                && item.getParentNode() instanceof DBNDatabaseFolder folder) {
            template = selected.getParentObject();
            refreshNode = folder;
            handler = selected;
        } else {
            throw new PartInitException("Select an ORDS handler or its Handlers folder.");
        }
        if (handler != null) {
            try {
                original = OrdsHandlerWriter.load(RuntimeUtils.makeMonitor(new org.eclipse.core.runtime.NullProgressMonitor()),
                        template, handler);
                if (original == null || original.id() != handler.id()) {
                    throw new DBException("This handler changed. Refresh it before editing.");
                }
                sourceAtOpen = original.input().source();
                parameters.addAll(original.input().parameters());
            } catch (DBException e) {
                throw new PartInitException("Could not load ORDS handler: " + e.getMessage(), e);
            }
        }
        super.init(site, input);
        schemaPattern = OrdsReader.schemaPattern(
                RuntimeUtils.makeMonitor(new org.eclipse.core.runtime.NullProgressMonitor()),
                template.getParentObject().getParentObject());
        setPartName(newHandler ? "New ORDS Handler" : handler.getName());
    }

    String sourceAtOpen() { return sourceAtOpen; }
    void sourceSaved(String text) { sourceAtOpen = text; }
    OrdsTemplate template() { return template; }
    List<OrdsParameterInput> handlerParameters() { return List.copyOf(parameters); }
    String currentSourceType() {
        if (sourceType != null && !sourceType.isDisposed() && !sourceType.getText().isEmpty()) {
            return sourceType.getText();
        }
        return original != null && original.input() != null ? original.input().sourceType() : "json/collection";
    }

    @Override protected Control createTopRightControl(Composite parent) {
        Composite bar = new Composite(parent, SWT.NONE);
        RowLayout layout = new RowLayout(SWT.HORIZONTAL);
        layout.marginTop = 0;
        layout.marginBottom = 0;
        layout.marginLeft = 2;
        layout.marginRight = 2;
        layout.spacing = 4;
        bar.setLayout(layout);
        pageButton(bar, "SQL", () -> switchToPage(sqlIndex));
        pageButton(bar, "Parameters", () -> switchToPage(parametersIndex));
        pageButton(bar, "Properties", () -> switchToPage(propertiesIndex));
        pageButton(bar, "Test Endpoint", () -> switchToPage(testEndpointIndex));
        return bar;
    }

    private static void pageButton(Composite bar, String label, Runnable action) {
        Button button = new Button(bar, SWT.PUSH);
        button.setText(label);
        button.addListener(SWT.Selection, e -> action.run());
    }

    private void switchToPage(int index) {
        if (index >= 0 && index < getPageCount()) {
            setActivePage(index);
        }
    }

    @Override protected void createPages() {
        super.createPages();
        try {
            sqlPage = new OrdsHandlerSourcePage(this);
            sqlIndex = addPage(sqlPage, getEditorInput());
            setPageText(sqlIndex, "SQL");
            parametersIndex = addPage(createParametersPage(getContainer()));
            setPageText(parametersIndex, "Parameters");
            propertiesIndex = addPage(createPropertiesPage(getContainer()));
            setPageText(propertiesIndex, "Properties");
            testEndpointIndex = addPage(createTestEndpointPage(getContainer()));
            setPageText(testEndpointIndex, "Test Endpoint");
            setActivePage(sqlIndex);
        } catch (PartInitException e) {
            MessageDialog.openError(getSite().getShell(), "Could not open ORDS handler", e.getMessage());
        }
    }

    private Control createParametersPage(Composite parent) {
        Composite page = new Composite(parent, SWT.NONE);
        page.setLayout(new GridLayout(1, false));
        parameterTable = new Table(page, SWT.BORDER | SWT.FULL_SELECTION | SWT.SINGLE);
        parameterTable.setHeaderVisible(true);
        parameterTable.setLinesVisible(true);
        parameterTable.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));
        for (String heading : new String[] {"Name", "Bind", "Source", "Type", "Access", "Comments"}) {
            TableColumn column = new TableColumn(parameterTable, SWT.NONE);
            column.setText(heading);
            column.setWidth(heading.equals("Comments") ? 220 : 130);
        }
        Composite buttons = new Composite(page, SWT.NONE);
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
                markFieldsDirty();
            }
        });
        redrawParameters();
        return page;
    }

    private void editParameter(int index) {
        if (index < -1 || index >= parameters.size()) return;
        ParameterDialog dialog = new ParameterDialog(getSite().getShell(), index < 0 ? null : parameters.get(index));
        if (dialog.open() == Window.OK) {
            if (index < 0) parameters.add(dialog.result());
            else parameters.set(index, dialog.result());
            redrawParameters();
            markFieldsDirty();
        }
    }

    private void redrawParameters() {
        parameterTable.removeAll();
        for (OrdsParameterInput parameter : parameters) {
            TableItem row = new TableItem(parameterTable, SWT.NONE);
            row.setText(new String[] {parameter.name(), safe(parameter.bindName()), parameter.sourceType(),
                    parameter.paramType(), parameter.accessMethod(), safe(parameter.comments())});
        }
    }

    private Control createPropertiesPage(Composite parent) {
        Composite page = new Composite(parent, SWT.NONE);
        page.setLayout(new GridLayout(2, false));
        OrdsHandlerInput old = original == null ? null : original.input();
        method = combo(page, "HTTP method", new String[] {"GET", "POST", "PUT", "DELETE"},
                old == null ? "GET" : old.method());
        sourceType = combo(page, "Source type", SOURCE_TYPES,
                old == null ? "json/collection" : old.sourceType());
        pageSize = field(page, "Items per page (blank = module default)",
                old == null || old.itemsPerPage() == null ? "" : old.itemsPerPage().toString());
        mimes = field(page, "Allowed MIME types (POST/PUT)", old == null ? "" : safe(old.mimesAllowed()));
        comments = field(page, "Comments", old == null ? "" : safe(old.comments()));
        validation = new Label(page, SWT.WRAP);
        GridData validationLayout = new GridData(SWT.FILL, SWT.TOP, true, false, 2, 1);
        validationLayout.heightHint = 42;
        validation.setLayoutData(validationLayout);
        method.addModifyListener(e -> markFieldsDirty());
        sourceType.addModifyListener(e -> markFieldsDirty());
        pageSize.addModifyListener(e -> markFieldsDirty());
        mimes.addModifyListener(e -> markFieldsDirty());
        comments.addModifyListener(e -> markFieldsDirty());
        validateFields();
        return page;
    }

    private Control createTestEndpointPage(Composite parent) {
        Composite page = new Composite(parent, SWT.NONE);
        page.setLayout(new GridLayout(2, false));

        testNotice = new Label(page, SWT.WRAP);
        testNotice.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 2, 1));

        testSchemaPatternValue = metadataLabel(page, "Schema Pattern");
        testModuleValue = metadataLabel(page, "URI Module");
        testTemplateValue = metadataLabel(page, "URI Pattern");
        testMethodValue = metadataLabel(page, "Method");

        DBPPreferenceStore prefs = preferences();
        String existingBase = prefs.getString(OrdsEndpointCommand.BASE_KEY);
        testBaseUrl = field(page, "ORDS schema base URL",
                OrdsEndpointUrl.initialBaseUrl(existingBase, schemaPattern));

        placeholderInputs.clear();
        for (String placeholder : OrdsWorksheetSql.extractPathPlaceholders(template.getName())) {
            Text input = field(page, "Path placeholder :" + placeholder, "");
            input.addModifyListener(e -> rebuildEndpointUrlFromBaseAndPlaceholders());
            placeholderInputs.put(placeholder, input);
        }

        testEndpointUrl = field(page, "Endpoint URL (replace :path placeholders)", "");

        Label bodyLabel = new Label(page, SWT.NONE);
        bodyLabel.setText("Request body (optional)");
        bodyLabel.setLayoutData(new GridData(SWT.LEFT, SWT.TOP, false, false, 2, 1));

        testRequestBody = new Text(page, SWT.BORDER | SWT.MULTI | SWT.WRAP | SWT.V_SCROLL);
        GridData bodyLayout = new GridData(SWT.FILL, SWT.FILL, true, false, 2, 1);
        bodyLayout.heightHint = 90;
        testRequestBody.setLayoutData(bodyLayout);

        Composite actions = new Composite(page, SWT.NONE);
        actions.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 2, 1));
        RowLayout row = new RowLayout(SWT.HORIZONTAL);
        row.marginTop = 0;
        row.marginBottom = 0;
        row.marginLeft = 0;
        row.marginRight = 0;
        row.spacing = 8;
        row.center = true;
        actions.setLayout(row);

        sendTestButton = new Button(actions, SWT.PUSH);
        sendTestButton.setText("Send Request");
        sendTestButton.addListener(SWT.Selection, e -> sendTestRequest());

        testValidation = new Label(actions, SWT.NONE);

        Label responseLabel = new Label(page, SWT.NONE);
        responseLabel.setText("HTTP Response");
        responseLabel.setLayoutData(new GridData(SWT.LEFT, SWT.TOP, false, false, 2, 1));

        testResponse = new Text(page, SWT.BORDER | SWT.MULTI | SWT.READ_ONLY | SWT.V_SCROLL | SWT.H_SCROLL);
        testResponse.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true, 2, 1));

        testBaseUrl.addModifyListener(e -> rebuildEndpointUrlFromBaseAndPlaceholders());
        testEndpointUrl.addModifyListener(e -> validateTestEndpoint());

        rebuildEndpointUrlFromBaseAndPlaceholders();
        refreshTestEndpointState();
        return page;
    }

    private DBPPreferenceStore preferences() {
        return template.getDataSource().getContainer().getPreferenceStore();
    }

    private void rebuildEndpointUrlFromBaseAndPlaceholders() {
        if (testBaseUrl == null || testBaseUrl.isDisposed() || testEndpointUrl == null || testEndpointUrl.isDisposed()) {
            return;
        }
        try {
            URI base = OrdsEndpointUrl.base(testBaseUrl.getText());
            URI suggested = OrdsEndpointUrl.endpoint(base,
                    template.getParentObject().getDescription(), template.getName());
            String url = suggested.toASCIIString();
            for (Map.Entry<String, Text> entry : placeholderInputs.entrySet()) {
                String val = entry.getValue().getText();
                if (val != null && !val.isBlank()) {
                    String encoded = URLEncoder.encode(val.trim(), StandardCharsets.UTF_8).replace("+", "%20");
                    url = Pattern.compile(":" + Pattern.quote(entry.getKey()) + "\\b")
                            .matcher(url)
                            .replaceAll(Matcher.quoteReplacement(encoded));
                }
            }
            String existing = testEndpointUrl.getText();
            int queryIndex = existing.indexOf('?');
            if (queryIndex >= 0) {
                url += existing.substring(queryIndex);
            }
            updatingUrl = true;
            try {
                testEndpointUrl.setText(url);
            } finally {
                updatingUrl = false;
            }
        } catch (IllegalArgumentException ignored) {
            if (!updatingUrl && testEndpointUrl.getText().isEmpty()) {
                validateTestEndpoint();
                return;
            }
        }
        validateTestEndpoint();
    }

    private void validateTestEndpoint() {
        if (sendTestButton == null || sendTestButton.isDisposed()) return;
        String activeMethod = activeTestMethod();
        try {
            URI base = OrdsEndpointUrl.base(testBaseUrl.getText());
            OrdsEndpointUrl.requestUrl(testEndpointUrl.getText(), base);
            testValidation.setText("Method: " + activeMethod);
            sendTestButton.setEnabled(!testRunning);
        } catch (IllegalArgumentException e) {
            testValidation.setText(e.getMessage());
            sendTestButton.setEnabled(false);
        }
        testValidation.getParent().layout(true, true);
    }

    private String activeTestMethod() {
        if (original != null && original.input() != null) {
            return original.input().method();
        }
        return method != null && !method.isDisposed() && !method.getText().isEmpty() ? method.getText() : "GET";
    }

    private void refreshTestEndpointState() {
        if (testNotice != null && !testNotice.isDisposed()) {
            testNotice.setText(isDirty()
                    ? "Save (Ctrl+S) to test your latest changes"
                    : "Saved handler ready to test.");
        }
        if (testSchemaPatternValue != null && !testSchemaPatternValue.isDisposed()) {
            testSchemaPatternValue.setText(safe(schemaPattern));
        }
        if (testModuleValue != null && !testModuleValue.isDisposed() && template != null
                && template.getParentObject() != null) {
            testModuleValue.setText(safe(template.getParentObject().getDescription()));
        }
        if (testTemplateValue != null && !testTemplateValue.isDisposed() && template != null) {
            testTemplateValue.setText(safe(template.getName()));
        }
        if (testMethodValue != null && !testMethodValue.isDisposed()) {
            testMethodValue.setText(activeTestMethod());
        }
        rebuildEndpointUrlFromBaseAndPlaceholders();
        validateTestEndpoint();
    }

    private void sendTestRequest() {
        if (testRunning) return;
        final URI base;
        final URI target;
        try {
            base = OrdsEndpointUrl.base(testBaseUrl.getText());
            target = OrdsEndpointUrl.requestUrl(testEndpointUrl.getText(), base);
        } catch (IllegalArgumentException e) {
            testValidation.setText(e.getMessage());
            return;
        }
        try {
            DBPPreferenceStore prefs = preferences();
            prefs.setValue(OrdsEndpointCommand.BASE_KEY, base.toASCIIString());
            prefs.save();
        } catch (IOException e) {
            MessageDialog.openError(getSite().getShell(), "ORDS base URL", e.getMessage());
            return;
        }
        final String httpMethod = activeTestMethod();
        if (!"GET".equals(httpMethod) && !"HEAD".equals(httpMethod)
                && !MessageDialog.openConfirm(getSite().getShell(), "Send " + httpMethod + " request?",
                        "This request can change server data. Send " + httpMethod + " to\n" + target + "?")) {
            return;
        }
        final String body = testRequestBody.getText();
        testRunning = true;
        sendTestButton.setEnabled(false);
        testResponse.setText("Sending " + httpMethod + " " + target + " ...");
        final Display display = getSite().getShell().getDisplay();

        Job job = new Job("Test ORDS Endpoint") {
            @Override protected IStatus run(IProgressMonitor monitor) {
                String output;
                try {
                    output = OrdsEndpointCommand.request(httpMethod, target, body);
                } catch (IOException | InterruptedException e) {
                    if (e instanceof InterruptedException) Thread.currentThread().interrupt();
                    output = "Request failed: " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
                }
                final String finalOutput = output;
                if (display != null && !display.isDisposed()) {
                    display.asyncExec(() -> {
                        testRunning = false;
                        if (testResponse != null && !testResponse.isDisposed()) {
                            testResponse.setText(finalOutput);
                        }
                        validateTestEndpoint();
                    });
                }
                return Status.OK_STATUS;
            }
        };
        job.setUser(true);
        job.schedule();
    }

    private static Label metadataLabel(Composite page, String label) {
        new Label(page, SWT.NONE).setText(label);
        Label value = new Label(page, SWT.NONE);
        value.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        return value;
    }

    private static Combo combo(Composite page, String label, String[] values, String value) {
        new Label(page, SWT.NONE).setText(label);
        Combo input = new Combo(page, SWT.READ_ONLY);
        input.setItems(values);
        input.setText(value);
        input.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        return input;
    }

    private static Text field(Composite page, String label, String value) {
        new Label(page, SWT.NONE).setText(label);
        Text input = new Text(page, SWT.BORDER);
        input.setText(value);
        input.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        return input;
    }

    private static String safe(String value) { return value == null ? "" : value; }

    private void markFieldsDirty() {
        fieldsDirty = true;
        firePropertyChange(PROP_DIRTY);
        validateFields();
        refreshTestEndpointState();
        if (sqlPage != null) {
            sqlPage.scheduleValidation(300L);
        }
    }

    @Override protected void handlePropertyChange(int propertyId) {
        super.handlePropertyChange(propertyId);
        if (propertyId == PROP_DIRTY) {
            refreshTestEndpointState();
        }
    }

    @Override protected void pageChange(int newPageIndex) {
        super.pageChange(newPageIndex);
        if (newPageIndex == testEndpointIndex) {
            refreshTestEndpointState();
        }
    }

    private OrdsHandlerInput input() {
        return OrdsHandlerInput.parse(method.getText(), sourceType.getText(), sqlPage.source(),
                pageSize.getText(), mimes.getText(), comments.getText(), parameters);
    }

    private void validateFields() {
        if (validation == null || validation.isDisposed() || sqlPage == null) return;
        try {
            input();
            validation.setText("Ready to save. Use Ctrl+S or File > Save.");
        } catch (IllegalArgumentException e) {
            validation.setText(e.getMessage());
        }
    }

    @Override public void doSave(IProgressMonitor monitor) {
        final OrdsHandlerInput edited;
        try {
            edited = input();
        } catch (IllegalArgumentException e) {
            setActivePage(propertiesIndex);
            validation.setText(e.getMessage());
            MessageDialog.openError(getSite().getShell(), "Invalid ORDS handler", e.getMessage());
            return;
        }
        try {
            OrdsHandlerWriter.save(RuntimeUtils.makeMonitor(monitor), template, original, edited);
            original = OrdsHandlerWriter.load(RuntimeUtils.makeMonitor(monitor), template,
                    new OrdsHandler(template, 0, edited.method(), edited.sourceType()));
            if (original == null) throw new DBException("Saved handler could not be read back.");
            newHandler = false;
            sourceAtOpen = edited.source();
            fieldsDirty = false;
            sqlPage.doSave(monitor);
            setPartName(edited.method());
            firePropertyChange(PROP_DIRTY);
            refreshTestEndpointState();
            if (template.getDataSource() != template.getDataSource().getContainer().getDataSource()) {
                MessageDialog.openInformation(getSite().getShell(), "ORDS handler saved",
                        "Saved through the reconnected Oracle connection. Press F5 on the Handlers folder to refresh it.");
                return;
            }
            try {
                refreshNode.refreshNode(RuntimeUtils.makeMonitor(monitor), this);
            } catch (DBException refreshError) {
                MessageDialog.openWarning(getSite().getShell(), "ORDS handler saved",
                        "Saved, but the navigator could not refresh. Press F5. " + refreshError.getMessage());
            }
        } catch (DBException e) {
            if (sqlPage != null) {
                sqlPage.triggerValidationNow();
            }
            MessageDialog.openError(getSite().getShell(), "Could not save ORDS handler", e.getMessage());
        }
    }

    @Override public boolean isDirty() {
        return newHandler || fieldsDirty || (sqlPage != null && sqlPage.isDirty());
    }

    @Override public void doSaveAs() { }
    @Override public boolean isSaveAsAllowed() { return false; }
}
