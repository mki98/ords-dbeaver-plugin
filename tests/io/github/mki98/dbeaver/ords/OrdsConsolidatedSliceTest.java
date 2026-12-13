package io.github.mki98.dbeaver.ords;

import java.net.URI;
import java.util.List;

public final class OrdsConsolidatedSliceTest {
    public static void main(String[] args) {
        URI base = OrdsEndpointUrl.base("https://example.test/ords/schema/");
        URI endpoint = OrdsEndpointUrl.endpoint(base, "/module/", "items/:id");
        if (!endpoint.toASCIIString().equals("https://example.test/ords/schema/module/items/:id"))
            throw new AssertionError(endpoint);
        if (!"http://localhost:8080/ords/tms/".equals(OrdsEndpointUrl.initialBaseUrl(null, "tms")))
            throw new AssertionError("Expected SQL Developer style default base URL");
        if (!"http://localhost:8080/ords/tms/".equals(OrdsEndpointUrl.initialBaseUrl("   ", "/tms/")))
            throw new AssertionError("Expected normalized default base URL");
        if (!"http://localhost:8080/ords/".equals(OrdsEndpointUrl.initialBaseUrl("", null)))
            throw new AssertionError("Expected fallback /ords/ base URL when schema pattern blank");
        if (!"https://saved.example/ords/custom/".equals(
                OrdsEndpointUrl.initialBaseUrl("https://saved.example/ords/custom/", "tms")))
            throw new AssertionError("Expected saved base URL to take precedence over default");
        URI defaultEndpoint = OrdsEndpointUrl.endpoint(
                OrdsEndpointUrl.defaultBase("tms"), "/tms_module/", "ftk_zain");
        if (!"http://localhost:8080/ords/tms/tms_module/ftk_zain".equals(defaultEndpoint.toASCIIString()))
            throw new AssertionError(defaultEndpoint);
        OrdsEndpointUrl.requestUrl("https://example.test/ords/schema/module/items/3", base);
        rejected(() -> OrdsEndpointUrl.base("https://user:secret@example.test/ords/schema/"));
        rejected(() -> OrdsEndpointUrl.requestUrl(endpoint.toASCIIString(), base));
        rejected(() -> OrdsEndpointUrl.requestUrl("https://other.test/ords/schema/module/items/3", base));
        rejected(() -> OrdsEndpointUrl.requestUrl("https://example.test/ords/schema/../private", base));

        OrdsDeletePlan plan = new OrdsDeletePlan(OrdsDeletePlan.Kind.TEMPLATE, 2L, "module", "items/", null,
                List.of("Module: module\t[details]", "  Template: items/\t[details]",
                        "    Handler: GET\t[source text]", "      Parameter: id\t[details]"));
        String confirmation = plan.confirmationText();
        if (confirmation.contains("source text") || confirmation.contains("Module: module")
                || !confirmation.contains("Parameter: id")) throw new AssertionError(confirmation);
        System.out.println("Consolidated slice model checks passed");
    }

    private static void rejected(Runnable action) {
        try { action.run(); }
        catch (IllegalArgumentException expected) { return; }
        throw new AssertionError("Expected validation failure");
    }
}
