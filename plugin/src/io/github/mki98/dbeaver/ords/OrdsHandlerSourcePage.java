package io.github.mki98.dbeaver.ords;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.jface.text.DocumentEvent;
import org.eclipse.jface.text.IDocument;
import org.eclipse.jface.text.IDocumentListener;
import org.eclipse.jface.text.Position;
import org.eclipse.jface.text.TextViewer;
import org.eclipse.jface.text.source.Annotation;
import org.eclipse.jface.text.source.IAnnotationModel;
import org.eclipse.jface.text.source.IAnnotationModelExtension;
import org.eclipse.jface.text.source.ISourceViewer;
import org.eclipse.jface.window.Window;
import org.eclipse.swt.SWT;
import org.eclipse.swt.custom.CTabFolder;
import org.eclipse.swt.custom.CTabItem;
import org.eclipse.swt.custom.SashForm;
import org.eclipse.swt.custom.StyledText;
import org.eclipse.swt.layout.FillLayout;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.layout.RowLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Table;
import org.eclipse.swt.widgets.TableColumn;
import org.eclipse.swt.widgets.TableItem;
import org.eclipse.swt.widgets.Text;
import org.eclipse.ui.IEditorInput;
import org.eclipse.ui.texteditor.IDocumentProvider;
import org.jkiss.dbeaver.DBException;
import org.jkiss.dbeaver.Log;
import org.jkiss.dbeaver.ext.oracle.model.OracleDataSource;
import org.jkiss.dbeaver.model.DBUtils;
import org.jkiss.dbeaver.model.exec.jdbc.JDBCSession;
import org.jkiss.dbeaver.model.runtime.DBRProgressMonitor;
import org.jkiss.dbeaver.model.struct.DBSObject;
import org.jkiss.dbeaver.ui.editors.sql.SQLEditorNested;
import org.jkiss.dbeaver.utils.RuntimeUtils;

/** DBeaver's SQL source editor with an embedded isolated Oracle JDBC worksheet runner. */
final class OrdsHandlerSourcePage extends SQLEditorNested<DBSObject> {
    private static final Log log = Log.getLog(OrdsHandlerSourcePage.class);
    private static final String ERROR_ANNOTATION_TYPE = "org.eclipse.ui.workbench.texteditor.error";
    private static final long VALIDATION_DEBOUNCE_MS = 800L;

    private final OrdsHandlerEditor owner;
    private final OrdsWorksheetSession worksheetSession = new OrdsWorksheetSession();
    private final Map<String, OrdsWorksheetSql.BindSpec> lastBindValues = new LinkedHashMap<>();
    private final List<Annotation> validationAnnotations = new ArrayList<>();
    private final AtomicLong validationGeneration = new AtomicLong();

    private Composite root;
    private Button runStatementButton;
    private Button runScriptButton;
    private Button commitButton;
    private Button rollbackButton;
    private Button autoCommitCheck;
    private Label statusLabel;
    private Label validationBanner;
    private Job validationJob;
    private IDocument listenedDocument;
    private IDocumentListener documentListener;
    private CTabFolder resultsTabs;
    private CTabItem resultGridTab;
    private CTabItem outputTab;
    private Table resultTable;
    private Text outputText;
    private boolean running;

    OrdsHandlerSourcePage(OrdsHandlerEditor owner) {
        this.owner = owner;
    }

    @Override protected String getSourceText(DBRProgressMonitor monitor) throws DBException {
        return owner.sourceAtOpen();
    }

    @Override protected void setSourceText(DBRProgressMonitor monitor, String text) {
        owner.sourceSaved(text);
    }

    String source() {
        ISourceViewer viewer = getSourceViewer();
        IDocument viewerDoc = viewer == null ? null : viewer.getDocument();
        if (viewerDoc != null) {
            return viewerDoc.get();
        }
        IDocumentProvider provider = getDocumentProvider();
        IDocument document = provider == null ? null : provider.getDocument(getEditorInput());
        return document == null ? owner.sourceAtOpen() : document.get();
    }

    @Override public void createPartControl(Composite parent) {
        root = new Composite(parent, SWT.NONE);
        GridLayout rootLayout = new GridLayout(1, false);
        rootLayout.marginWidth = 0;
        rootLayout.marginHeight = 0;
        rootLayout.verticalSpacing = 2;
        root.setLayout(rootLayout);

        createToolbar(root);

        validationBanner = new Label(root, SWT.NONE);
        validationBanner.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        validationBanner.setForeground(root.getDisplay().getSystemColor(SWT.COLOR_DARK_RED));

        SashForm sash = new SashForm(root, SWT.VERTICAL);
        sash.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));

        Composite editorHost = new Composite(sash, SWT.NONE);
        editorHost.setLayout(new FillLayout());
        super.createPartControl(editorHost);

        createResultsArea(sash);
        sash.setWeights(new int[] {55, 45});

        hookShortcuts();
        hookValidationListener();
        updateToolbarState(null);
        if (isDocumentLoaded()) {
            scheduleValidation(150L);
        }
    }

    @Override protected void doSetInput(IEditorInput input) throws CoreException {
        super.doSetInput(input);
        hookValidationListener();
        if (isDocumentLoaded()) {
            scheduleValidation(150L);
        }
    }

    @Override public void reloadSyntaxRules() {
        super.reloadSyntaxRules();
        hookValidationListener();
        if (isDocumentLoaded()) {
            scheduleValidation(150L);
        }
    }

    private void createToolbar(Composite parent) {
        Composite bar = new Composite(parent, SWT.NONE);
        bar.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        GridLayout barLayout = new GridLayout(2, false);
        barLayout.marginWidth = 4;
        barLayout.marginHeight = 2;
        bar.setLayout(barLayout);

        Composite buttons = new Composite(bar, SWT.NONE);
        RowLayout row = new RowLayout(SWT.HORIZONTAL);
        row.marginTop = 0;
        row.marginBottom = 0;
        row.marginLeft = 0;
        row.marginRight = 0;
        row.spacing = 4;
        row.center = true;
        buttons.setLayout(row);

        runStatementButton = new Button(buttons, SWT.PUSH);
        runStatementButton.setText("Run Statement");
        runStatementButton.setToolTipText("Run current or selected statement (Ctrl+Enter)");
        runStatementButton.addListener(SWT.Selection, e -> execute(false));

        runScriptButton = new Button(buttons, SWT.PUSH);
        runScriptButton.setText("Run Script");
        runScriptButton.setToolTipText("Run script or selected statements (Alt+X)");
        runScriptButton.addListener(SWT.Selection, e -> execute(true));

        commitButton = new Button(buttons, SWT.PUSH);
        commitButton.setText("Commit");
        commitButton.setToolTipText("Commit the isolated worksheet session");
        commitButton.addListener(SWT.Selection, e -> commit());

        rollbackButton = new Button(buttons, SWT.PUSH);
        rollbackButton.setText("Rollback");
        rollbackButton.setToolTipText("Rollback the isolated worksheet session");
        rollbackButton.addListener(SWT.Selection, e -> rollback());

        autoCommitCheck = new Button(buttons, SWT.CHECK);
        autoCommitCheck.setText("Auto-Commit");
        autoCommitCheck.setSelection(false);
        autoCommitCheck.setToolTipText("Toggle between Manual Commit (default) and Auto-Commit");
        autoCommitCheck.addListener(SWT.Selection, e -> toggleAutoCommit());

        statusLabel = new Label(bar, SWT.NONE);
        statusLabel.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
    }

    private void createResultsArea(Composite parent) {
        resultsTabs = new CTabFolder(parent, SWT.BORDER | SWT.TOP);

        resultGridTab = new CTabItem(resultsTabs, SWT.NONE);
        resultGridTab.setText("Result Grid");
        resultTable = new Table(resultsTabs, SWT.BORDER | SWT.FULL_SELECTION | SWT.MULTI);
        resultTable.setHeaderVisible(true);
        resultTable.setLinesVisible(true);
        resultGridTab.setControl(resultTable);

        outputTab = new CTabItem(resultsTabs, SWT.NONE);
        outputTab.setText("Output");
        outputText = new Text(resultsTabs, SWT.BORDER | SWT.MULTI | SWT.READ_ONLY | SWT.V_SCROLL | SWT.H_SCROLL);
        outputTab.setControl(outputText);

        resultsTabs.setSelection(resultGridTab);
    }

    private void hookShortcuts() {
        TextViewer viewer = getTextViewer();
        if (viewer == null) return;
        StyledText widget = viewer.getTextWidget();
        if (widget == null || widget.isDisposed()) return;
        widget.addVerifyKeyListener(event -> {
            if ((event.stateMask & SWT.MOD1) != 0 && (event.keyCode == SWT.CR || event.keyCode == SWT.KEYPAD_CR)) {
                event.doit = false;
                execute(false);
            } else if ((event.stateMask & SWT.ALT) != 0 && (event.keyCode == 'x' || event.keyCode == 'X')) {
                event.doit = false;
                execute(true);
            }
        });
    }

    private void execute(boolean scriptMode) {
        if (running) return;
        String fullSource = source();
        String selection = "";
        int caretOffset = 0;
        TextViewer viewer = getTextViewer();
        if (viewer != null && viewer.getTextWidget() != null && !viewer.getTextWidget().isDisposed()) {
            selection = viewer.getTextWidget().getSelectionText();
            caretOffset = viewer.getTextWidget().getCaretOffset();
        }

        List<OrdsWorksheetSql.StatementSpan> statements = resolveStatements(fullSource, selection, caretOffset, scriptMode);
        if (statements.isEmpty()) {
            outputText.setText("No SQL or PL/SQL statement to execute.");
            resultsTabs.setSelection(outputTab);
            return;
        }

        Map<String, String> uniqueBinds = new LinkedHashMap<>();
        for (OrdsWorksheetSql.StatementSpan span : statements) {
            for (String bind : OrdsWorksheetSql.extractBinds(span.sql())) {
                uniqueBinds.putIfAbsent(bind.toUpperCase(Locale.ROOT), bind);
            }
        }
        if (!uniqueBinds.isEmpty()) {
            List<OrdsWorksheetSql.BindSpec> plan = OrdsWorksheetSql.buildBindPlan(
                    new ArrayList<>(uniqueBinds.values()), owner.handlerParameters(), lastBindValues);
            OrdsBindDialog dialog = new OrdsBindDialog(getSite().getShell(), plan);
            if (dialog.open() != Window.OK) {
                return;
            }
            lastBindValues.putAll(dialog.values());
        }

        final Map<String, OrdsWorksheetSql.BindSpec> bindSnapshot = Map.copyOf(lastBindValues);
        running = true;
        updateToolbarState("Running...");

        Job job = new Job("Execute ORDS Handler Worksheet") {
            @Override protected IStatus run(IProgressMonitor monitor) {
                OrdsWorksheetSession.ExecutionResult result = null;
                String failure = null;
                try {
                    result = worksheetSession.execute(RuntimeUtils.makeMonitor(monitor), owner.template(),
                            statements, bindSnapshot);
                } catch (DBException | SQLException | RuntimeException e) {
                    failure = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                }
                final OrdsWorksheetSession.ExecutionResult finalResult = result;
                final String finalFailure = failure;
                asyncUi(() -> applyExecutionResult(finalResult, finalFailure));
                return Status.OK_STATUS;
            }
        };
        job.setUser(true);
        job.schedule();
    }

    private static List<OrdsWorksheetSql.StatementSpan> resolveStatements(String fullSource, String selection,
                                                                         int caretOffset, boolean scriptMode) {
        if (scriptMode) {
            String target = selection != null && !selection.isBlank() ? selection : fullSource;
            return OrdsWorksheetSql.splitStatements(target);
        }
        if (selection != null && !selection.isBlank()) {
            List<OrdsWorksheetSql.StatementSpan> selectedSpans = OrdsWorksheetSql.splitStatements(selection);
            return selectedSpans.isEmpty() ? List.of() : List.of(selectedSpans.get(0));
        }
        OrdsWorksheetSql.StatementSpan atCaret = OrdsWorksheetSql.statementAtCaret(fullSource, caretOffset);
        return atCaret == null ? List.of() : List.of(atCaret);
    }

    private void applyExecutionResult(OrdsWorksheetSession.ExecutionResult result, String failure) {
        running = false;
        if (failure != null) {
            outputText.setText("Error: " + failure);
            resultsTabs.setSelection(outputTab);
            updateToolbarState("Error");
            return;
        }
        if (result.resultTable() != null) {
            populateResultGrid(result.resultTable());
        } else {
            clearResultGrid();
        }
        outputText.setText(formatOutput(result));
        if (result.errorMessage() != null || result.resultTable() == null) {
            resultsTabs.setSelection(outputTab);
        } else {
            resultsTabs.setSelection(resultGridTab);
        }
        updateToolbarState(result.errorMessage() != null ? "Error" : "Done");
    }

    private void populateResultGrid(OrdsWorksheetSession.ResultTable tableData) {
        resultTable.setRedraw(false);
        try {
            resultTable.removeAll();
            for (TableColumn column : resultTable.getColumns()) {
                column.dispose();
            }
            for (String heading : tableData.columns()) {
                TableColumn col = new TableColumn(resultTable, SWT.NONE);
                col.setText(heading);
                col.setWidth(140);
            }
            for (List<String> rowValues : tableData.rows()) {
                TableItem item = new TableItem(resultTable, SWT.NONE);
                item.setText(rowValues.toArray(String[]::new));
            }
        } finally {
            resultTable.setRedraw(true);
        }
    }

    private void clearResultGrid() {
        resultTable.setRedraw(false);
        try {
            resultTable.removeAll();
            for (TableColumn column : resultTable.getColumns()) {
                column.dispose();
            }
        } finally {
            resultTable.setRedraw(true);
        }
    }

    private static String formatOutput(OrdsWorksheetSession.ExecutionResult result) {
        StringBuilder sb = new StringBuilder();
        sb.append(result.summary());
        if (!result.outParams().isEmpty()) {
            sb.append("\n\n--- OUT Parameters ---");
            for (OrdsWorksheetSession.OutParamValue out : result.outParams()) {
                sb.append('\n').append(':').append(out.name()).append(" = ").append(out.value());
            }
        }
        if (!result.dbmsOutputLines().isEmpty()) {
            sb.append("\n\n--- DBMS_OUTPUT ---\n");
            sb.append(String.join("\n", result.dbmsOutputLines()));
        }
        return sb.toString();
    }

    private void commit() {
        if (running) return;
        running = true;
        updateToolbarState("Committing...");
        Job job = new Job("Commit ORDS Worksheet") {
            @Override protected IStatus run(IProgressMonitor monitor) {
                String error = null;
                try {
                    worksheetSession.commit();
                } catch (SQLException | RuntimeException e) {
                    error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                }
                final String finalError = error;
                asyncUi(() -> {
                    running = false;
                    if (finalError != null) {
                        outputText.setText("Commit failed: " + finalError);
                        resultsTabs.setSelection(outputTab);
                        updateToolbarState("Commit failed");
                    } else {
                        outputText.setText("Commit complete.");
                        updateToolbarState("Committed");
                    }
                });
                return Status.OK_STATUS;
            }
        };
        job.setUser(true);
        job.schedule();
    }

    private void rollback() {
        if (running) return;
        running = true;
        updateToolbarState("Rolling back...");
        Job job = new Job("Rollback ORDS Worksheet") {
            @Override protected IStatus run(IProgressMonitor monitor) {
                String error = null;
                try {
                    worksheetSession.rollback();
                } catch (SQLException | RuntimeException e) {
                    error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                }
                final String finalError = error;
                asyncUi(() -> {
                    running = false;
                    if (finalError != null) {
                        outputText.setText("Rollback failed: " + finalError);
                        resultsTabs.setSelection(outputTab);
                        updateToolbarState("Rollback failed");
                    } else {
                        outputText.setText("Rollback complete.");
                        updateToolbarState("Rolled back");
                    }
                });
                return Status.OK_STATUS;
            }
        };
        job.setUser(true);
        job.schedule();
    }

    private void toggleAutoCommit() {
        final boolean target = autoCommitCheck.getSelection();
        if (running) {
            autoCommitCheck.setSelection(!target);
            return;
        }
        running = true;
        updateToolbarState("Updating Auto-Commit...");
        Job job = new Job("Toggle Worksheet Auto-Commit") {
            @Override protected IStatus run(IProgressMonitor monitor) {
                String error = null;
                try {
                    worksheetSession.setAutoCommit(target);
                } catch (SQLException | RuntimeException e) {
                    error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                }
                final String finalError = error;
                asyncUi(() -> {
                    running = false;
                    if (finalError != null) {
                        autoCommitCheck.setSelection(worksheetSession.isAutoCommit());
                        outputText.setText("Could not change Auto-Commit: " + finalError);
                        resultsTabs.setSelection(outputTab);
                        updateToolbarState("Error");
                    } else {
                        updateToolbarState(target ? "Auto-Commit enabled" : "Manual Commit enabled");
                    }
                });
                return Status.OK_STATUS;
            }
        };
        job.setUser(false);
        job.schedule();
    }

    private void updateToolbarState(String detail) {
        if (root == null || root.isDisposed()) return;
        boolean enabled = !running;
        boolean manual = !worksheetSession.isAutoCommit();
        runStatementButton.setEnabled(enabled);
        runScriptButton.setEnabled(enabled);
        commitButton.setEnabled(enabled && manual);
        rollbackButton.setEnabled(enabled && manual);
        autoCommitCheck.setEnabled(enabled);
        autoCommitCheck.setSelection(!manual);

        String mode = manual
                ? (worksheetSession.isUncommitted() ? "Manual Commit (Uncommitted)" : "Manual Commit")
                : "Auto-Commit";
        String text = detail == null || detail.isBlank() ? mode + " | Ready" : mode + " | " + detail;
        statusLabel.setText(text);
    }

    private void asyncUi(Runnable action) {
        if (root == null || root.isDisposed()) return;
        Display display = root.getDisplay();
        if (display == null || display.isDisposed()) return;
        display.asyncExec(() -> {
            if (root != null && !root.isDisposed()) {
                action.run();
            }
        });
    }

    void triggerValidationNow() {
        scheduleValidation(0L);
    }

    void scheduleValidation(long delayMs) {
        if (root == null || root.isDisposed()) return;
        if (!isDocumentLoaded()) {
            validationGeneration.incrementAndGet();
            if (validationJob != null) {
                validationJob.cancel();
            }
            Display display = root.getDisplay();
            if (display != null && !display.isDisposed()) {
                display.asyncExec(() -> {
                    if (root != null && !root.isDisposed() && !isDocumentLoaded()) {
                        applyValidationDiagnostics(List.of());
                    }
                });
            }
            return;
        }
        if (validationJob != null) {
            validationJob.cancel();
        }
        final long generation = validationGeneration.incrementAndGet();
        final Display display = root.getDisplay();
        final String sourceSnapshot = source();
        final String sourceTypeSnapshot = owner.currentSourceType();
        final List<OrdsParameterInput> paramsSnapshot = owner.handlerParameters();
        final OrdsTemplate templateSnapshot = owner.template();

        Job job = new Job("Validate ORDS Handler SQL") {
            @Override protected IStatus run(IProgressMonitor monitor) {
                if (monitor.isCanceled() || generation != validationGeneration.get()) {
                    return Status.CANCEL_STATUS;
                }
                List<OrdsSourceValidator.ValidationDiagnostic> diagnostics;
                boolean connected = templateSnapshot != null
                        && templateSnapshot.getDataSource() != null
                        && templateSnapshot.getDataSource().getContainer() != null
                        && templateSnapshot.getDataSource().getContainer().isConnected();
                if (connected) {
                    try {
                        OracleDataSource activeDs = OrdsHandlerWriter.activeDataSource(templateSnapshot.getDataSource());
                        try (JDBCSession session = DBUtils.openMetaSession(
                                RuntimeUtils.makeMonitor(monitor), activeDs, "Validate ORDS handler SQL")) {
                            diagnostics = OrdsSourceValidator.diagnose(
                                    session.getOriginal(), sourceTypeSnapshot, sourceSnapshot, paramsSnapshot);
                        }
                    } catch (DBException | SQLException | RuntimeException e) {
                        log.warn("Background ORDS SQL validation fallback to local checks: " + e.getMessage(), e);
                        diagnostics = OrdsSourceValidator.diagnose(
                                null, sourceTypeSnapshot, sourceSnapshot, paramsSnapshot);
                    }
                } else {
                    diagnostics = OrdsSourceValidator.diagnose(
                            null, sourceTypeSnapshot, sourceSnapshot, paramsSnapshot);
                }
                if (monitor.isCanceled() || generation != validationGeneration.get()) {
                    return Status.CANCEL_STATUS;
                }
                final List<OrdsSourceValidator.ValidationDiagnostic> finalDiagnostics = diagnostics;
                if (display != null && !display.isDisposed()) {
                    display.asyncExec(() -> {
                        if (root != null && !root.isDisposed() && generation == validationGeneration.get()) {
                            applyValidationDiagnostics(finalDiagnostics);
                        }
                    });
                }
                return Status.OK_STATUS;
            }
        };
        job.setSystem(true);
        validationJob = job;
        job.schedule(Math.max(0L, delayMs));
    }

    private void hookValidationListener() {
        ISourceViewer viewer = getSourceViewer();
        IDocument current = viewer != null && viewer.getDocument() != null ? viewer.getDocument() : null;
        if (current == null) {
            IDocumentProvider provider = getDocumentProvider();
            current = provider == null ? null : provider.getDocument(getEditorInput());
        }
        if (current == listenedDocument) {
            return;
        }
        if (listenedDocument != null && documentListener != null) {
            listenedDocument.removeDocumentListener(documentListener);
        }
        listenedDocument = current;
        if (listenedDocument == null) {
            return;
        }
        if (documentListener == null) {
            documentListener = new IDocumentListener() {
                @Override public void documentAboutToBeChanged(DocumentEvent event) { }
                @Override public void documentChanged(DocumentEvent event) {
                    scheduleValidation(VALIDATION_DEBOUNCE_MS);
                }
            };
        }
        listenedDocument.addDocumentListener(documentListener);
    }

    private void applyValidationDiagnostics(List<OrdsSourceValidator.ValidationDiagnostic> diagnostics) {
        IAnnotationModel model = annotationModel();
        if (model != null) {
            Map<Annotation, Position> additions = new LinkedHashMap<>();
            for (OrdsSourceValidator.ValidationDiagnostic diag : diagnostics) {
                Annotation annotation = new Annotation(ERROR_ANNOTATION_TYPE, false, diag.message());
                additions.put(annotation, new Position(diag.offset(), Math.max(0, diag.length())));
            }
            if (model instanceof IAnnotationModelExtension ext) {
                ext.replaceAnnotations(validationAnnotations.toArray(Annotation[]::new), additions);
            } else {
                for (Annotation old : validationAnnotations) {
                    model.removeAnnotation(old);
                }
                for (Map.Entry<Annotation, Position> entry : additions.entrySet()) {
                    model.addAnnotation(entry.getKey(), entry.getValue());
                }
            }
            validationAnnotations.clear();
            validationAnnotations.addAll(additions.keySet());
        }
        if (validationBanner != null && !validationBanner.isDisposed()) {
            if (diagnostics.isEmpty()) {
                validationBanner.setText("");
            } else {
                OrdsSourceValidator.ValidationDiagnostic first = diagnostics.get(0);
                String singleLine = first.message().replace('\r', ' ').replace('\n', ' ').strip();
                validationBanner.setText("Line " + first.line() + ", Col " + first.column() + ": " + singleLine);
            }
        }
    }

    private IAnnotationModel annotationModel() {
        ISourceViewer viewer = getSourceViewer();
        if (viewer != null && viewer.getAnnotationModel() != null) {
            return viewer.getAnnotationModel();
        }
        IDocumentProvider provider = getDocumentProvider();
        return provider == null ? null : provider.getAnnotationModel(getEditorInput());
    }

    @Override public void dispose() {
        validationGeneration.incrementAndGet();
        if (validationJob != null) {
            validationJob.cancel();
        }
        if (listenedDocument != null && documentListener != null) {
            listenedDocument.removeDocumentListener(documentListener);
        }
        Job closeJob = new Job("Close ORDS Worksheet Session") {
            @Override protected IStatus run(IProgressMonitor monitor) {
                worksheetSession.close();
                return Status.OK_STATUS;
            }
        };
        closeJob.setSystem(true);
        closeJob.schedule();
        super.dispose();
    }
}
