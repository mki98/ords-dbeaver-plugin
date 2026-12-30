package io.github.mki98.dbeaver.ords;

import java.io.IOException;
import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.swt.SWT;
import org.eclipse.swt.custom.CTabFolder;
import org.eclipse.swt.custom.CTabItem;
import org.eclipse.swt.custom.SashForm;
import org.eclipse.swt.custom.ScrolledComposite;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Combo;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Group;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Text;
import org.jkiss.dbeaver.model.preferences.DBPPreferenceStore;

/** Reusable SWT panel for configuring and sending live ORDS endpoint test requests. */
final class OrdsEndpointRequestPanel {
    private static final String[] HEADER_PRESETS = {
            "Accept", "X-API-Key", "X-Requested-With", "Cache-Control", "If-None-Match", "Prefer"
    };
    private static final String[] CONTENT_TYPES = {
            "application/json; charset=utf-8",
            "application/json",
            "text/plain; charset=utf-8",
            "application/x-www-form-urlencoded",
            "application/xml"
    };

    private final Shell shell;
    private final DBPPreferenceStore preferences;
    private final boolean showMetadataHeader;
    private final Composite root;

    private Label noticeLabel;
    private Label schemaPatternValue;
    private Label moduleValue;
    private Label templateValue;
    private Label methodValue;
    private Text baseUrlText;
    private Text endpointUrlText;
    private Button sendButton;
    private Label validationLabel;

    private CTabFolder tabs;
    private CTabItem paramsTab;
    private ScrolledComposite paramsScroll;
    private Composite paramsContent;

    private CTabItem authHeadersTab;
    private Group authGroup;
    private Combo authTypeCombo;
    private Composite bearerComposite;
    private GridData bearerData;
    private Text bearerTokenText;
    private Button bearerShowCheck;
    private char bearerEchoChar;
    private Composite basicComposite;
    private GridData basicData;
    private Text basicUserText;
    private Text basicPasswordText;
    private Button basicShowCheck;
    private char basicEchoChar;
    private ScrolledComposite headersScroll;
    private Composite headersContent;
    private final List<HeaderRow> headerRows = new ArrayList<>();

    private CTabItem bodyTab;
    private Combo contentTypeCombo;
    private Text bodyText;
    private Text responseText;

    private String currentSchemaPattern = "";
    private String currentModulePath = "";
    private String currentTemplatePath = "";
    private String currentMethod = "GET";
    private String currentSourceType = "json/collection";
    private String currentMimesAllowed = "";
    private String currentSqlSource = "";
    private List<OrdsEndpointTestPlan.DiscoveredParam> discoveredParams = List.of();
    private final Map<String, String> paramValues = new LinkedHashMap<>();

    private boolean baseUrlEditedByUser;
    private boolean updatingBaseUrl;
    private boolean updatingEndpointUrl;
    private boolean bodyAutoManaged = true;
    private String lastGeneratedBody = "";
    private boolean updatingBody;
    private boolean requestRunning;

    OrdsEndpointRequestPanel(Composite parent, Shell shell, DBPPreferenceStore preferences, boolean showMetadataHeader) {
        this.shell = shell;
        this.preferences = preferences;
        this.showMetadataHeader = showMetadataHeader;
        this.root = new Composite(parent, SWT.NONE);
        this.root.setLayout(new GridLayout(1, false));

        createTopArea();
        createSplitPane();
        validate();
    }

    Control control() {
        return root;
    }

    void refreshHandler(String schemaPattern, String modulePath, String templatePath, String method,
                        String sourceType, String mimesAllowed, String sqlSource,
                        List<OrdsParameterInput> definedParams, String noticeText) {
        currentSchemaPattern = safe(schemaPattern);
        currentModulePath = safe(modulePath);
        currentTemplatePath = safe(templatePath);
        currentMethod = method == null || method.isBlank() ? "GET" : method.trim();
        currentSourceType = sourceType == null || sourceType.isBlank() ? "json/collection" : sourceType.trim();
        currentMimesAllowed = safe(mimesAllowed);
        currentSqlSource = safe(sqlSource);

        if (showMetadataHeader) {
            if (noticeLabel != null && !noticeLabel.isDisposed()) {
                noticeLabel.setText(safe(noticeText));
            }
            if (schemaPatternValue != null && !schemaPatternValue.isDisposed()) {
                schemaPatternValue.setText(currentSchemaPattern);
            }
            if (moduleValue != null && !moduleValue.isDisposed()) {
                moduleValue.setText(currentModulePath);
            }
            if (templateValue != null && !templateValue.isDisposed()) {
                templateValue.setText(currentTemplatePath);
            }
            if (methodValue != null && !methodValue.isDisposed()) {
                methodValue.setText(currentMethod);
            }
        }

        if (!baseUrlEditedByUser && baseUrlText != null && !baseUrlText.isDisposed()) {
            String initialBase = OrdsEndpointUrl.initialBaseUrl(
                    preferences.getString(OrdsEndpointCommand.BASE_KEY), currentSchemaPattern);
            updatingBaseUrl = true;
            try {
                baseUrlText.setText(initialBase);
            } finally {
                updatingBaseUrl = false;
            }
        }

        List<OrdsEndpointTestPlan.DiscoveredParam> nextParams = OrdsEndpointTestPlan.discoverParameters(
                currentMethod, currentSourceType, currentTemplatePath, currentSqlSource,
                definedParams == null ? List.of() : definedParams);
        if (!nextParams.equals(discoveredParams)) {
            discoveredParams = List.copyOf(nextParams);
            rebuildParameterRows();
        }
        updateParamsTabTitle();
        updateAuthHeadersTabTitle();
        rebuildEndpointUrl();
        if (bodyAutoManaged) {
            applyPrefilledBody(false);
        }
        validate();
    }

    private void createTopArea() {
        Composite top = new Composite(root, SWT.NONE);
        top.setLayoutData(new GridData(SWT.FILL, SWT.TOP, true, false));
        top.setLayout(new GridLayout(2, false));

        if (showMetadataHeader) {
            noticeLabel = new Label(top, SWT.WRAP);
            noticeLabel.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 2, 1));
            schemaPatternValue = metadataLabel(top, "Schema Pattern");
            moduleValue = metadataLabel(top, "URI Module");
            templateValue = metadataLabel(top, "URI Pattern");
            methodValue = metadataLabel(top, "Method");
        }

        new Label(top, SWT.NONE).setText("ORDS schema base URL");
        baseUrlText = new Text(top, SWT.BORDER);
        baseUrlText.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        String initialBase = OrdsEndpointUrl.initialBaseUrl(
                preferences.getString(OrdsEndpointCommand.BASE_KEY), "");
        updatingBaseUrl = true;
        try {
            baseUrlText.setText(initialBase);
        } finally {
            updatingBaseUrl = false;
        }
        baseUrlText.addModifyListener(e -> {
            if (!updatingBaseUrl) {
                baseUrlEditedByUser = true;
            }
            rebuildEndpointUrl();
            validate();
        });

        new Label(top, SWT.NONE).setText("Endpoint URL");
        endpointUrlText = new Text(top, SWT.BORDER);
        endpointUrlText.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        endpointUrlText.addModifyListener(e -> {
            if (!updatingEndpointUrl) {
                validate();
            }
        });

        Composite actions = new Composite(top, SWT.NONE);
        actions.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 2, 1));
        GridLayout actionsLayout = new GridLayout(2, false);
        actionsLayout.marginWidth = 0;
        actionsLayout.marginHeight = 0;
        actions.setLayout(actionsLayout);

        sendButton = new Button(actions, SWT.PUSH);
        sendButton.setText("Send Request");
        sendButton.addListener(SWT.Selection, e -> sendRequest());

        validationLabel = new Label(actions, SWT.WRAP);
        validationLabel.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
    }

    private void createSplitPane() {
        SashForm sash = new SashForm(root, SWT.VERTICAL);
        sash.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));

        tabs = new CTabFolder(sash, SWT.BORDER | SWT.TOP);
        createParametersTab();
        createAuthHeadersTab();
        createBodyTab();
        tabs.setSelection(0);

        Composite responsePane = new Composite(sash, SWT.NONE);
        GridLayout responseLayout = new GridLayout(1, false);
        responseLayout.marginWidth = 0;
        responseLayout.marginHeight = 0;
        responsePane.setLayout(responseLayout);

        Label responseLabel = new Label(responsePane, SWT.NONE);
        responseLabel.setText("HTTP Response");
        responseText = new Text(responsePane, SWT.BORDER | SWT.MULTI | SWT.READ_ONLY | SWT.V_SCROLL | SWT.H_SCROLL);
        responseText.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));

        sash.setWeights(56, 44);
    }

    private void createParametersTab() {
        paramsTab = new CTabItem(tabs, SWT.NONE);
        paramsTab.setText("Parameters (0)");

        Composite container = new Composite(tabs, SWT.NONE);
        container.setLayout(new GridLayout(1, false));
        paramsScroll = new ScrolledComposite(container, SWT.V_SCROLL | SWT.H_SCROLL);
        paramsScroll.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));
        paramsScroll.setExpandHorizontal(true);
        paramsScroll.setExpandVertical(true);

        paramsContent = new Composite(paramsScroll, SWT.NONE);
        paramsContent.setLayout(new GridLayout(5, false));
        paramsScroll.setContent(paramsContent);

        rebuildParameterRows();
        paramsTab.setControl(container);
    }

    private void rebuildParameterRows() {
        if (paramsContent == null || paramsContent.isDisposed()) return;
        for (Control child : paramsContent.getChildren()) {
            child.dispose();
        }
        if (discoveredParams.isEmpty()) {
            Label empty = new Label(paramsContent, SWT.WRAP);
            empty.setText("No input parameters detected in Handler Parameters, URI template, or SQL source.");
            empty.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 5, 1));
        } else {
            new Label(paramsContent, SWT.NONE).setText("Parameter");
            new Label(paramsContent, SWT.NONE).setText("Location");
            new Label(paramsContent, SWT.NONE).setText("Type");
            new Label(paramsContent, SWT.NONE).setText("Defined In");
            new Label(paramsContent, SWT.NONE).setText("Value");

            for (OrdsEndpointTestPlan.DiscoveredParam param : discoveredParams) {
                String displayName = param.name();
                if (param.bindName() != null && !param.bindName().equalsIgnoreCase(param.name())) {
                    displayName += " (:" + param.bindName() + ")";
                }
                new Label(paramsContent, SWT.NONE).setText(displayName);
                new Label(paramsContent, SWT.NONE).setText(param.location().name());
                new Label(paramsContent, SWT.NONE).setText(param.paramType());
                new Label(paramsContent, SWT.NONE).setText(param.origin().label());

                Text valueText = new Text(paramsContent, SWT.BORDER);
                GridData gd = new GridData(SWT.FILL, SWT.CENTER, true, false);
                gd.widthHint = 180;
                valueText.setLayoutData(gd);
                valueText.setText(paramValues.getOrDefault(param.key(), ""));
                valueText.addModifyListener(e -> {
                    paramValues.put(param.key(), valueText.getText());
                    onParameterValueChanged(param);
                });
            }
        }
        paramsContent.layout(true, true);
        paramsScroll.setMinSize(paramsContent.computeSize(SWT.DEFAULT, SWT.DEFAULT));
    }

    private void onParameterValueChanged(OrdsEndpointTestPlan.DiscoveredParam param) {
        switch (param.location()) {
            case PATH, QUERY -> rebuildEndpointUrl();
            case HEADER -> updateAuthHeadersTabTitle();
            case BODY -> {
                if (bodyAutoManaged) {
                    applyPrefilledBody(false);
                }
            }
        }
        validate();
    }

    private void createAuthHeadersTab() {
        authHeadersTab = new CTabItem(tabs, SWT.NONE);
        authHeadersTab.setText("Auth & Headers (0)");

        Composite container = new Composite(tabs, SWT.NONE);
        container.setLayout(new GridLayout(1, false));

        authGroup = new Group(container, SWT.NONE);
        authGroup.setText("Authentication");
        authGroup.setLayoutData(new GridData(SWT.FILL, SWT.TOP, true, false));
        authGroup.setLayout(new GridLayout(3, false));

        new Label(authGroup, SWT.NONE).setText("Auth Type");
        authTypeCombo = new Combo(authGroup, SWT.READ_ONLY);
        authTypeCombo.setItems("None", "Bearer Token", "Basic Auth");
        authTypeCombo.select(0);
        authTypeCombo.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 2, 1));

        bearerComposite = new Composite(authGroup, SWT.NONE);
        bearerData = new GridData(SWT.FILL, SWT.CENTER, true, false, 3, 1);
        bearerData.exclude = true;
        bearerComposite.setLayoutData(bearerData);
        bearerComposite.setVisible(false);
        GridLayout bearerLayout = new GridLayout(3, false);
        bearerLayout.marginWidth = 0;
        bearerLayout.marginHeight = 0;
        bearerComposite.setLayout(bearerLayout);

        new Label(bearerComposite, SWT.NONE).setText("Token");
        bearerTokenText = new Text(bearerComposite, SWT.BORDER | SWT.PASSWORD);
        bearerTokenText.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        bearerEchoChar = bearerTokenText.getEchoChar();
        bearerShowCheck = new Button(bearerComposite, SWT.CHECK);
        bearerShowCheck.setText("Show");
        bearerShowCheck.addListener(SWT.Selection, e ->
                bearerTokenText.setEchoChar(bearerShowCheck.getSelection() ? '\0' : bearerEchoChar));

        basicComposite = new Composite(authGroup, SWT.NONE);
        basicData = new GridData(SWT.FILL, SWT.CENTER, true, false, 3, 1);
        basicData.exclude = true;
        basicComposite.setLayoutData(basicData);
        basicComposite.setVisible(false);
        GridLayout basicLayout = new GridLayout(3, false);
        basicLayout.marginWidth = 0;
        basicLayout.marginHeight = 0;
        basicComposite.setLayout(basicLayout);

        new Label(basicComposite, SWT.NONE).setText("Username");
        basicUserText = new Text(basicComposite, SWT.BORDER);
        basicUserText.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 2, 1));

        new Label(basicComposite, SWT.NONE).setText("Password");
        basicPasswordText = new Text(basicComposite, SWT.BORDER | SWT.PASSWORD);
        basicPasswordText.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        basicEchoChar = basicPasswordText.getEchoChar();
        basicShowCheck = new Button(basicComposite, SWT.CHECK);
        basicShowCheck.setText("Show");
        basicShowCheck.addListener(SWT.Selection, e ->
                basicPasswordText.setEchoChar(basicShowCheck.getSelection() ? '\0' : basicEchoChar));

        Label authHint = new Label(authGroup, SWT.WRAP);
        authHint.setText("Database/wallet credentials are never sent");
        authHint.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 3, 1));

        authTypeCombo.addListener(SWT.Selection, e -> {
            updateAuthVisibility(container);
            updateAuthHeadersTabTitle();
            validate();
        });
        bearerTokenText.addModifyListener(e -> {
            updateAuthHeadersTabTitle();
            validate();
        });
        basicUserText.addModifyListener(e -> {
            updateAuthHeadersTabTitle();
            validate();
        });
        basicPasswordText.addModifyListener(e -> {
            updateAuthHeadersTabTitle();
            validate();
        });

        Composite headerToolbar = new Composite(container, SWT.NONE);
        headerToolbar.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        GridLayout toolbarLayout = new GridLayout(2, false);
        toolbarLayout.marginWidth = 0;
        toolbarLayout.marginHeight = 0;
        headerToolbar.setLayout(toolbarLayout);

        Button addHeaderButton = new Button(headerToolbar, SWT.PUSH);
        addHeaderButton.setText("+ Add Header");
        addHeaderButton.addListener(SWT.Selection, e -> addHeaderRow());

        Label headerHint = new Label(headerToolbar, SWT.WRAP);
        headerHint.setText("Non-blank HEADER parameters from the Parameters tab are sent automatically.");
        headerHint.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));

        headersScroll = new ScrolledComposite(container, SWT.V_SCROLL | SWT.H_SCROLL | SWT.BORDER);
        headersScroll.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));
        headersScroll.setExpandHorizontal(true);
        headersScroll.setExpandVertical(true);

        headersContent = new Composite(headersScroll, SWT.NONE);
        headersContent.setLayout(new GridLayout(4, false));
        headersScroll.setContent(headersContent);

        authHeadersTab.setControl(container);
    }

    private void updateAuthVisibility(Composite container) {
        String selected = authTypeCombo.getText();
        boolean isBearer = "Bearer Token".equals(selected);
        boolean isBasic = "Basic Auth".equals(selected);
        bearerData.exclude = !isBearer;
        bearerComposite.setVisible(isBearer);
        basicData.exclude = !isBasic;
        basicComposite.setVisible(isBasic);
        authGroup.layout(true, true);
        container.layout(true, true);
    }

    private void addHeaderRow() {
        Button enabled = new Button(headersContent, SWT.CHECK);
        enabled.setSelection(true);

        Combo name = new Combo(headersContent, SWT.DROP_DOWN);
        name.setItems(HEADER_PRESETS);
        GridData nameGd = new GridData(SWT.FILL, SWT.CENTER, false, false);
        nameGd.widthHint = 170;
        name.setLayoutData(nameGd);

        Text value = new Text(headersContent, SWT.BORDER);
        value.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));

        Button remove = new Button(headersContent, SWT.PUSH);
        remove.setText("Remove");

        HeaderRow row = new HeaderRow(enabled, name, value, remove);
        headerRows.add(row);

        enabled.addListener(SWT.Selection, e -> {
            updateAuthHeadersTabTitle();
            validate();
        });
        name.addModifyListener(e -> {
            updateAuthHeadersTabTitle();
            validate();
        });
        value.addModifyListener(e -> {
            updateAuthHeadersTabTitle();
            validate();
        });
        remove.addListener(SWT.Selection, e -> {
            headerRows.remove(row);
            row.dispose();
            headersContent.layout(true, true);
            headersScroll.setMinSize(headersContent.computeSize(SWT.DEFAULT, SWT.DEFAULT));
            updateAuthHeadersTabTitle();
            validate();
        });

        headersContent.layout(true, true);
        headersScroll.setMinSize(headersContent.computeSize(SWT.DEFAULT, SWT.DEFAULT));
        updateAuthHeadersTabTitle();
        validate();
    }

    private void createBodyTab() {
        bodyTab = new CTabItem(tabs, SWT.NONE);
        bodyTab.setText("Body");

        Composite container = new Composite(tabs, SWT.NONE);
        container.setLayout(new GridLayout(1, false));

        Composite toolbar = new Composite(container, SWT.NONE);
        toolbar.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        GridLayout toolbarLayout = new GridLayout(4, false);
        toolbarLayout.marginWidth = 0;
        toolbarLayout.marginHeight = 0;
        toolbar.setLayout(toolbarLayout);

        new Label(toolbar, SWT.NONE).setText("Content-Type");
        contentTypeCombo = new Combo(toolbar, SWT.DROP_DOWN);
        contentTypeCombo.setItems(CONTENT_TYPES);
        contentTypeCombo.setText(CONTENT_TYPES[0]);
        contentTypeCombo.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));

        Button prefillButton = new Button(toolbar, SWT.PUSH);
        prefillButton.setText("Prefill / Reset Body");
        prefillButton.addListener(SWT.Selection, e -> applyPrefilledBody(true));

        Button clearButton = new Button(toolbar, SWT.PUSH);
        clearButton.setText("Clear");
        clearButton.addListener(SWT.Selection, e -> {
            updatingBody = true;
            try {
                bodyText.setText("");
                bodyAutoManaged = false;
            } finally {
                updatingBody = false;
            }
            updateBodyTabTitle();
        });

        bodyText = new Text(container, SWT.BORDER | SWT.MULTI | SWT.WRAP | SWT.V_SCROLL);
        bodyText.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));
        bodyText.addModifyListener(e -> {
            if (updatingBody) return;
            bodyAutoManaged = bodyText.getText().equals(lastGeneratedBody);
            updateBodyTabTitle();
        });

        bodyTab.setControl(container);
    }

    private void applyPrefilledBody(boolean forceReset) {
        if (bodyText == null || bodyText.isDisposed()) return;
        String generated = OrdsEndpointTestPlan.prefillJsonBody(
                currentMethod, currentSourceType, currentMimesAllowed, currentSqlSource, discoveredParams, paramValues);
        updatingBody = true;
        try {
            lastGeneratedBody = generated == null ? "" : generated;
            bodyText.setText(lastGeneratedBody);
            if (forceReset) {
                bodyAutoManaged = true;
            }
        } finally {
            updatingBody = false;
        }
        updateBodyTabTitle();
    }

    private void updateParamsTabTitle() {
        if (paramsTab != null && !paramsTab.isDisposed()) {
            paramsTab.setText("Parameters (" + discoveredParams.size() + ")");
        }
    }

    private void updateAuthHeadersTabTitle() {
        if (authHeadersTab == null || authHeadersTab.isDisposed()) return;
        int count = 0;
        OrdsEndpointTestPlan.AuthConfig auth = currentAuthConfig();
        if (auth.type() != OrdsEndpointTestPlan.AuthType.NONE) {
            count++;
        }
        for (HeaderRow row : headerRows) {
            if (row.enabled.getSelection() && !row.name.getText().isBlank()) {
                count++;
            }
        }
        for (OrdsEndpointTestPlan.DiscoveredParam param : discoveredParams) {
            if (param.location() == OrdsEndpointTestPlan.ParamLocation.HEADER) {
                String value = paramValues.get(param.key());
                if (value != null && !value.isBlank()) {
                    count++;
                }
            }
        }
        authHeadersTab.setText("Auth & Headers (" + count + ")");
    }

    private void updateBodyTabTitle() {
        if (bodyTab != null && !bodyTab.isDisposed() && bodyText != null && !bodyText.isDisposed()) {
            bodyTab.setText(bodyText.getText().isEmpty() ? "Body" : "Body *");
        }
    }

    private void rebuildEndpointUrl() {
        if (baseUrlText == null || baseUrlText.isDisposed()
                || endpointUrlText == null || endpointUrlText.isDisposed()) {
            return;
        }
        try {
            URI base = OrdsEndpointUrl.base(baseUrlText.getText());
            String built = OrdsEndpointTestPlan.buildEndpointUrl(
                    base, currentModulePath, currentTemplatePath, discoveredParams, paramValues,
                    endpointUrlText.getText());
            updatingEndpointUrl = true;
            try {
                endpointUrlText.setText(built);
            } finally {
                updatingEndpointUrl = false;
            }
        } catch (IllegalArgumentException ignored) {
            // Leave endpointUrlText as-is so validate() surfaces the base URL error.
        }
    }

    private OrdsEndpointTestPlan.AuthConfig currentAuthConfig() {
        if (authTypeCombo == null || authTypeCombo.isDisposed()) {
            return OrdsEndpointTestPlan.AuthConfig.none();
        }
        return switch (authTypeCombo.getText()) {
            case "Bearer Token" -> new OrdsEndpointTestPlan.AuthConfig(
                    OrdsEndpointTestPlan.AuthType.BEARER, bearerTokenText.getText(), "", "");
            case "Basic Auth" -> new OrdsEndpointTestPlan.AuthConfig(
                    OrdsEndpointTestPlan.AuthType.BASIC, "", basicUserText.getText(), basicPasswordText.getText());
            default -> OrdsEndpointTestPlan.AuthConfig.none();
        };
    }

    private List<OrdsEndpointTestPlan.HeaderEntry> currentCustomHeaders() {
        List<OrdsEndpointTestPlan.HeaderEntry> entries = new ArrayList<>(headerRows.size());
        for (HeaderRow row : headerRows) {
            entries.add(new OrdsEndpointTestPlan.HeaderEntry(
                    row.name.getText(), row.value.getText(), row.enabled.getSelection()));
        }
        return entries;
    }

    private void validate() {
        if (sendButton == null || sendButton.isDisposed()
                || validationLabel == null || validationLabel.isDisposed()) {
            return;
        }
        try {
            URI base = OrdsEndpointUrl.base(baseUrlText.getText());
            OrdsEndpointUrl.requestUrl(endpointUrlText.getText(), base);
            OrdsEndpointTestPlan.validateAuthAndHeaders(
                    currentAuthConfig(), discoveredParams, paramValues, currentCustomHeaders());
            validationLabel.setText("Method: " + currentMethod);
            sendButton.setEnabled(!requestRunning);
        } catch (IllegalArgumentException e) {
            validationLabel.setText(e.getMessage());
            sendButton.setEnabled(false);
        }
        validationLabel.getParent().layout(true, true);
    }

    private void sendRequest() {
        if (requestRunning) return;
        final URI base;
        final URI target;
        final Map<String, String> headers;
        final String body = bodyText.getText();
        final String contentType = contentTypeCombo.getText().trim();
        try {
            base = OrdsEndpointUrl.base(baseUrlText.getText());
            target = OrdsEndpointUrl.requestUrl(endpointUrlText.getText(), base);
            OrdsEndpointTestPlan.AuthConfig auth = currentAuthConfig();
            List<OrdsEndpointTestPlan.HeaderEntry> customHeaders = currentCustomHeaders();
            OrdsEndpointTestPlan.validateAuthAndHeaders(auth, discoveredParams, paramValues, customHeaders);
            headers = OrdsEndpointTestPlan.buildHeaders(
                    auth, discoveredParams, paramValues, customHeaders, contentType, !body.isEmpty());
        } catch (IllegalArgumentException e) {
            validationLabel.setText(e.getMessage());
            validationLabel.getParent().layout(true, true);
            return;
        }
        try {
            preferences.setValue(OrdsEndpointCommand.BASE_KEY, base.toASCIIString());
            preferences.save();
        } catch (IOException e) {
            MessageDialog.openError(shell, "ORDS base URL", e.getMessage());
            return;
        }
        final String httpMethod = currentMethod;
        if (!"GET".equals(httpMethod) && !"HEAD".equals(httpMethod)
                && !MessageDialog.openConfirm(shell, "Send " + httpMethod + " request?",
                        "This request can change server data. Send " + httpMethod + " to\n" + target + "?")) {
            return;
        }
        requestRunning = true;
        sendButton.setEnabled(false);
        responseText.setText("Sending " + httpMethod + " " + target + " ...");
        final Display display = shell.getDisplay();

        Job job = new Job("Test ORDS Endpoint") {
            @Override protected IStatus run(IProgressMonitor monitor) {
                String output;
                try {
                    output = OrdsEndpointCommand.request(httpMethod, target, headers, body);
                } catch (IOException | InterruptedException e) {
                    if (e instanceof InterruptedException) Thread.currentThread().interrupt();
                    output = "Request failed: "
                            + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
                }
                final String finalOutput = output;
                if (display != null && !display.isDisposed()) {
                    display.asyncExec(() -> {
                        requestRunning = false;
                        if (responseText != null && !responseText.isDisposed()) {
                            responseText.setText(finalOutput);
                        }
                        validate();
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

    private static String safe(String value) {
        return value == null ? "" : value;
    }

    private static final class HeaderRow {
        final Button enabled;
        final Combo name;
        final Text value;
        final Button remove;

        HeaderRow(Button enabled, Combo name, Text value, Button remove) {
            this.enabled = enabled;
            this.name = name;
            this.value = value;
            this.remove = remove;
        }

        void dispose() {
            enabled.dispose();
            name.dispose();
            value.dispose();
            remove.dispose();
        }
    }
}
