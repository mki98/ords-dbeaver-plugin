package io.github.mki98.dbeaver.ords;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.eclipse.core.commands.AbstractHandler;
import org.eclipse.core.commands.ExecutionEvent;
import org.eclipse.core.commands.ExecutionException;
import org.eclipse.core.runtime.NullProgressMonitor;
import org.eclipse.jface.dialogs.InputDialog;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.jface.viewers.IStructuredSelection;
import org.eclipse.jface.window.Window;
import org.eclipse.swt.program.Program;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.ui.handlers.HandlerUtil;
import org.jkiss.dbeaver.DBException;
import org.jkiss.dbeaver.model.navigator.DBNDatabaseItem;
import org.jkiss.dbeaver.model.preferences.DBPPreferenceStore;
import org.jkiss.dbeaver.model.runtime.DBRProgressMonitor;
import org.jkiss.dbeaver.utils.RuntimeUtils;

/** Opens and probes only an explicitly configured ORDS HTTP endpoint. */
public final class OrdsEndpointCommand extends AbstractHandler {
    static final String BASE_KEY = "io.github.mki98.dbeaver.ords.schemaBaseUrl";

    @Override public Object execute(ExecutionEvent event) throws ExecutionException {
        if (!(HandlerUtil.getCurrentSelection(event) instanceof IStructuredSelection selection)
                || !(selection.getFirstElement() instanceof DBNDatabaseItem item)
                || !(item.getObject() instanceof OrdsHandler handler)) return null;
        Shell shell = HandlerUtil.getActiveShell(event);
        DBPPreferenceStore preferences = handler.getDataSource().getContainer().getPreferenceStore();
        OrdsTemplate template = handler.getParentObject();
        String commandId = event.getCommand().getId();
        if (commandId.endsWith("openEndpoint")) {
            URI base;
            try {
                base = configuredBase(shell, preferences);
                if (base == null) return null;
            } catch (IllegalArgumentException | IOException e) {
                MessageDialog.openError(shell, "ORDS base URL", e.getMessage());
                return null;
            }
            URI suggested;
            try {
                suggested = OrdsEndpointUrl.endpoint(base,
                        template.getParentObject().getDescription(), template.getName());
            } catch (IllegalArgumentException e) {
                MessageDialog.openError(shell, "ORDS endpoint URL", e.getMessage());
                return null;
            }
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

        String schemaPattern = "";
        String method = handler.getName();
        String sourceType = handler.getDescription();
        String mimesAllowed = "";
        String sqlSource = "";
        List<OrdsParameterInput> params = List.of();
        DBRProgressMonitor monitor = RuntimeUtils.makeMonitor(new NullProgressMonitor());
        try {
            schemaPattern = OrdsReader.schemaPattern(monitor, template.getParentObject().getParentObject());
        } catch (RuntimeException ignored) {
            // Keep empty schemaPattern if offline.
        }
        try {
            OrdsHandlerWriter.Snapshot snapshot = OrdsHandlerWriter.load(monitor, template, handler);
            if (snapshot != null && snapshot.input() != null) {
                OrdsHandlerInput input = snapshot.input();
                method = input.method();
                sourceType = input.sourceType();
                mimesAllowed = input.mimesAllowed() == null ? "" : input.mimesAllowed();
                sqlSource = input.source() == null ? "" : input.source();
                params = input.parameters();
            }
        } catch (DBException | RuntimeException ignored) {
            // Keep handler metadata fallback so Test ORDS Endpoint still opens offline.
        }

        OrdsEndpointDialog dialog = new OrdsEndpointDialog(
                shell, preferences, schemaPattern,
                template.getParentObject().getDescription(), template.getName(),
                method, sourceType, mimesAllowed, sqlSource, params);
        dialog.open();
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
        return request(method, url, Map.of(), body);
    }

    static String request(String method, URI url, Map<String, String> headers, String body)
            throws IOException, InterruptedException {
        String safeBody = body == null ? "" : body;
        HttpRequest.Builder builder = HttpRequest.newBuilder(url).timeout(Duration.ofSeconds(30));
        boolean hasAccept = false;
        boolean hasContentType = false;
        if (headers != null) {
            for (Map.Entry<String, String> entry : headers.entrySet()) {
                String key = entry.getKey();
                String value = entry.getValue();
                if (key == null || key.isBlank() || value == null) continue;
                builder.header(key, value);
                if ("accept".equalsIgnoreCase(key)) hasAccept = true;
                if ("content-type".equalsIgnoreCase(key)) hasContentType = true;
            }
        }
        if (!hasAccept) {
            builder.header("Accept", "application/json, text/plain, */*");
        }
        if ("GET".equals(method)) {
            builder.GET();
        } else if ("HEAD".equals(method)) {
            builder.method("HEAD", HttpRequest.BodyPublishers.noBody());
        } else {
            builder.method(method, safeBody.isEmpty()
                    ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofString(safeBody));
        }
        if (!safeBody.isEmpty() && !hasContentType) {
            builder.header("Content-Type", "application/json; charset=utf-8");
        }
        long startNanos = System.nanoTime();
        try (HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NEVER).build()) {
            HttpResponse<InputStream> response = client.send(builder.build(), HttpResponse.BodyHandlers.ofInputStream());
            long elapsedMs = Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);
            byte[] bytes;
            try (InputStream stream = response.body()) { bytes = stream.readNBytes(12001); }
            String responseBody = new String(bytes, 0, Math.min(bytes.length, 12000), StandardCharsets.UTF_8);
            if (bytes.length > 12000) responseBody += "\n[truncated]";
            String contentType = response.headers().firstValue("content-type").orElse("unknown");
            StringBuilder out = new StringBuilder();
            out.append("HTTP ").append(response.statusCode())
                    .append(" (").append(elapsedMs).append(" ms)\nContent-Type: ").append(contentType);
            List<Map.Entry<String, List<String>>> sortedHeaders = new ArrayList<>(response.headers().map().entrySet());
            sortedHeaders.sort(Map.Entry.comparingByKey(String.CASE_INSENSITIVE_ORDER));
            for (Map.Entry<String, List<String>> entry : sortedHeaders) {
                String headerName = entry.getKey();
                if (headerName.startsWith(":") || "content-type".equalsIgnoreCase(headerName)) continue;
                out.append('\n').append(headerName).append(": ").append(String.join(", ", entry.getValue()));
            }
            out.append("\n\n").append(responseBody);
            return out.toString();
        }
    }
}
