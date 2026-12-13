package io.github.mki98.dbeaver.ords;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.InvocationTargetException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;
import org.eclipse.core.commands.AbstractHandler;
import org.eclipse.core.commands.ExecutionEvent;
import org.eclipse.core.commands.ExecutionException;
import org.eclipse.jface.dialogs.InputDialog;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.jface.dialogs.ProgressMonitorDialog;
import org.eclipse.jface.viewers.IStructuredSelection;
import org.eclipse.jface.window.Window;
import org.eclipse.swt.program.Program;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.ui.handlers.HandlerUtil;
import org.jkiss.dbeaver.model.navigator.DBNDatabaseItem;
import org.jkiss.dbeaver.model.preferences.DBPPreferenceStore;

/** Opens and probes only an explicitly configured ORDS HTTP endpoint. */
public final class OrdsEndpointCommand extends AbstractHandler {
    static final String BASE_KEY = "io.github.mki98.dbeaver.ords.schemaBaseUrl";

    @Override public Object execute(ExecutionEvent event) throws ExecutionException {
        if (!(HandlerUtil.getCurrentSelection(event) instanceof IStructuredSelection selection)
                || !(selection.getFirstElement() instanceof DBNDatabaseItem item)
                || !(item.getObject() instanceof OrdsHandler handler)) return null;
        Shell shell = HandlerUtil.getActiveShell(event);
        DBPPreferenceStore preferences = handler.getDataSource().getContainer().getPreferenceStore();
        URI base;
        try {
            base = configuredBase(shell, preferences);
            if (base == null) return null;
        } catch (IllegalArgumentException | IOException e) {
            MessageDialog.openError(shell, "ORDS base URL", e.getMessage());
            return null;
        }
        OrdsTemplate template = handler.getParentObject();
        URI suggested;
        try {
            suggested = OrdsEndpointUrl.endpoint(base,
                    template.getParentObject().getDescription(), template.getName());
        } catch (IllegalArgumentException e) {
            MessageDialog.openError(shell, "ORDS endpoint URL", e.getMessage());
            return null;
        }
        String commandId = event.getCommand().getId();
        if (commandId.endsWith("openEndpoint")) {
            InputDialog dialog = new InputDialog(shell, "Open ORDS endpoint",
                    "Review the endpoint URL and replace any :path placeholders.", suggested.toASCIIString(),
                    value -> {
                        try { OrdsEndpointUrl.requestUrl(value, base); return null; }
                        catch (IllegalArgumentException e) { return e.getMessage(); }
                    });
            if (dialog.open() == Window.OK && !Program.launch(dialog.getValue())) {
                MessageDialog.openError(shell, "Open ORDS endpoint", "The system browser could not open this URL.");
            }
            return null;
        }
        OrdsEndpointDialog dialog = new OrdsEndpointDialog(shell, handler.getName(), base, suggested.toASCIIString());
        if (dialog.open() != Window.OK) return null;
        String method = handler.getName();
        if (!"GET".equals(method) && !"HEAD".equals(method)
                && !MessageDialog.openConfirm(shell, "Send " + method + " request?",
                        "This request can change server data. Send " + method + " to\n" + dialog.requested() + "?")) {
            return null;
        }
        AtomicReference<String> result = new AtomicReference<>();
        try {
            new ProgressMonitorDialog(shell).run(true, true, progress -> {
                try {
                    result.set(request(method, dialog.requested(), dialog.requestBody()));
                } catch (IOException | InterruptedException e) {
                    throw new InvocationTargetException(e);
                }
            });
            MessageDialog.openInformation(shell, "ORDS response", result.get());
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            MessageDialog.openError(shell, "ORDS request failed", cause.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return null;
    }

    private static URI configuredBase(Shell shell, DBPPreferenceStore preferences) throws IOException {
        String existing = preferences.getString(BASE_KEY);
        InputDialog dialog = new InputDialog(shell, "ORDS schema base URL",
                "Enter the public HTTP(S) URL through the connected schema, ending in /. Example: https://host/ords/schema/",
                existing == null ? "" : existing,
                value -> {
                    try { OrdsEndpointUrl.base(value); return null; }
                    catch (IllegalArgumentException e) { return e.getMessage(); }
                });
        if (dialog.open() != Window.OK) return null;
        URI base = OrdsEndpointUrl.base(dialog.getValue());
        preferences.setValue(BASE_KEY, base.toASCIIString());
        preferences.save();
        return base;
    }

    static String request(String method, URI url, String body) throws IOException, InterruptedException {
        HttpRequest.Builder builder = HttpRequest.newBuilder(url).timeout(Duration.ofSeconds(30))
                .header("Accept", "application/json, text/plain, */*");
        if ("GET".equals(method)) builder.GET();
        else if ("HEAD".equals(method)) builder.method("HEAD", HttpRequest.BodyPublishers.noBody());
        else builder.method(method, body.isEmpty() ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body));
        if (!body.isEmpty()) builder.header("Content-Type", "application/json; charset=utf-8");
        try (HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NEVER).build()) {
            HttpResponse<InputStream> response = client.send(builder.build(), HttpResponse.BodyHandlers.ofInputStream());
            byte[] bytes;
            try (InputStream stream = response.body()) { bytes = stream.readNBytes(12001); }
            String responseBody = new String(bytes, 0, Math.min(bytes.length, 12000), StandardCharsets.UTF_8);
            if (bytes.length > 12000) responseBody += "\n[truncated]";
            return "HTTP " + response.statusCode() + "\nContent-Type: "
                    + response.headers().firstValue("content-type").orElse("unknown") + "\n\n" + responseBody;
        }
    }
}
