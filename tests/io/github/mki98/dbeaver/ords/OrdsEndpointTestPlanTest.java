package io.github.mki98.dbeaver.ords;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpServer;
import io.github.mki98.dbeaver.ords.OrdsEndpointTestPlan.AuthConfig;
import io.github.mki98.dbeaver.ords.OrdsEndpointTestPlan.AuthType;
import io.github.mki98.dbeaver.ords.OrdsEndpointTestPlan.DiscoveredParam;
import io.github.mki98.dbeaver.ords.OrdsEndpointTestPlan.HeaderEntry;
import io.github.mki98.dbeaver.ords.OrdsEndpointTestPlan.ParamLocation;
import io.github.mki98.dbeaver.ords.OrdsEndpointTestPlan.ParamOrigin;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

public final class OrdsEndpointTestPlanTest {
    public static void main(String[] args) throws Exception {
        testParameterDiscovery();
        testUrlConstruction();
        testJsonBodyPrefill();
        testAuthAndHeaders();
        testLiveHttpEndToEnd();
        System.out.println("ORDS endpoint test plan & HTTP checks passed");
    }

    private static void testParameterDiscovery() {
        // 1. Template :path placeholder alone
        List<DiscoveredParam> pathAlone = OrdsEndpointTestPlan.discoverParameters(
                "GET", "json/collection", "orders/:id", "SELECT * FROM orders WHERE id = :id", List.of());
        assertEquals(1, pathAlone.size(), "Expected single path param");
        assertParam(pathAlone.get(0), "id", "id", ParamLocation.PATH, "STRING", "IN", ParamOrigin.TEMPLATE_URI);

        // 2. Template :path merged with URI IN param (INT, TEMPLATE_AND_PARAM) and ignoring OUT on path match
        List<OrdsParameterInput> pathParams = List.of(
                OrdsParameterInput.parse("id", "", "URI", "INT", "IN", ""),
                OrdsParameterInput.parse("sub_id", "", "URI", "INT", "OUT", ""));
        List<DiscoveredParam> merged = OrdsEndpointTestPlan.discoverParameters(
                "GET", "json/item", "orders/:id/items/:sub_id",
                "SELECT * FROM items WHERE order_id = :id AND sub_id = :sub_id", pathParams);
        assertEquals(2, merged.size(), "Expected 2 path params");
        assertParam(merged.get(0), "id", "id", ParamLocation.PATH, "INT", "IN", ParamOrigin.TEMPLATE_AND_PARAM);
        assertParam(merged.get(1), "sub_id", "sub_id", ParamLocation.PATH, "STRING", "IN", ParamOrigin.TEMPLATE_URI);

        // 3. Defined HEADER IN, URI IN/INOUT query params, and exclusion of OUT (RESPONSE / HEADER OUT)
        List<OrdsParameterInput> defined = List.of(
                OrdsParameterInput.parse("X-Tenant", "p_tenant", "HEADER", "STRING", "IN", ""),
                OrdsParameterInput.parse("limit", "", "URI", "INT", "IN", ""),
                OrdsParameterInput.parse("cursor", "p_cursor", "URI", "STRING", "INOUT", ""),
                OrdsParameterInput.parse("X-Out-Header", "", "HEADER", "STRING", "OUT", ""),
                OrdsParameterInput.parse("result_msg", "", "RESPONSE", "STRING", "OUT", ""));
        List<DiscoveredParam> definedDiscovered = OrdsEndpointTestPlan.discoverParameters(
                "GET", "json/collection", "items/", "SELECT * FROM items", defined);
        assertEquals(3, definedDiscovered.size(), "OUT params must be excluded");
        assertParam(definedDiscovered.get(0), "X-Tenant", "p_tenant", ParamLocation.HEADER, "STRING", "IN",
                ParamOrigin.DEFINED_PARAM);
        assertParam(definedDiscovered.get(1), "limit", "limit", ParamLocation.QUERY, "INT", "IN",
                ParamOrigin.DEFINED_PARAM);
        assertParam(definedDiscovered.get(2), "cursor", "p_cursor", ParamLocation.QUERY, "STRING", "INOUT",
                ParamOrigin.DEFINED_PARAM);

        // 4. Undeclared SQL :bind variables routed to QUERY on GET/DELETE and BODY on POST/PUT
        String sqlWithBind = "BEGIN :out_note := process_item(:item_code); END;";
        List<DiscoveredParam> getBinds = OrdsEndpointTestPlan.discoverParameters(
                "GET", "plsql/block", "items/", "SELECT * FROM items WHERE code = :item_code", List.of());
        assertParam(getBinds.get(0), "item_code", "item_code", ParamLocation.QUERY, "STRING", "IN",
                ParamOrigin.SQL_BIND);

        List<DiscoveredParam> deleteBinds = OrdsEndpointTestPlan.discoverParameters(
                "DELETE", "plsql/block", "items/", "DELETE FROM items WHERE code = :item_code", List.of());
        assertParam(deleteBinds.get(0), "item_code", "item_code", ParamLocation.QUERY, "STRING", "IN",
                ParamOrigin.SQL_BIND);

        List<DiscoveredParam> postBinds = OrdsEndpointTestPlan.discoverParameters(
                "POST", "plsql/block", "items/", sqlWithBind, List.of());
        assertEquals(2, postBinds.size(), "Expected 2 undeclared binds on POST");
        assertParam(postBinds.get(0), "out_note", "out_note", ParamLocation.BODY, "STRING", "IN",
                ParamOrigin.SQL_BIND);
        assertParam(postBinds.get(1), "item_code", "item_code", ParamLocation.BODY, "STRING", "IN",
                ParamOrigin.SQL_BIND);

        List<DiscoveredParam> putBinds = OrdsEndpointTestPlan.discoverParameters(
                "PUT", "plsql/block", "items/", "UPDATE items SET name = :new_name", List.of());
        assertParam(putBinds.get(0), "new_name", "new_name", ParamLocation.BODY, "STRING", "IN",
                ParamOrigin.SQL_BIND);

        // 5. Exclusion of ORDS implicit binds & PL/SQL assigned response binds, preserving WHERE status = :status
        String implicitSql = """
                DECLARE
                  l_body CLOB := :body;
                  l_txt  VARCHAR2(4000) := :body_text;
                  l_ct   VARCHAR2(200) := :content_type;
                  l_usr  VARCHAR2(200) := :current_user;
                  l_ro   NUMBER := :row_offset;
                  l_rc   NUMBER := :row_count;
                  l_po   NUMBER := :page_offset;
                  l_ps   NUMBER := :page_size;
                BEGIN
                  :status := 201;
                  :status_code := 200;
                  :forward_location := 'https://example.test/next';
                  INSERT INTO t(x) VALUES (:real_bind);
                END;
                """;
        List<DiscoveredParam> filteredPost = OrdsEndpointTestPlan.discoverParameters(
                "POST", "plsql/block", "t/", implicitSql, List.of());
        assertEquals(1, filteredPost.size(), "Only :real_bind should remain after excluding implicits/assigned");
        assertParam(filteredPost.get(0), "real_bind", "real_bind", ParamLocation.BODY, "STRING", "IN",
                ParamOrigin.SQL_BIND);

        List<DiscoveredParam> statusQuery = OrdsEndpointTestPlan.discoverParameters(
                "GET", "json/collection", "orders/", "SELECT * FROM orders WHERE status = :status", List.of());
        assertEquals(1, statusQuery.size(), "WHERE status = :status must be preserved as QUERY on GET");
        assertParam(statusQuery.get(0), "status", "status", ParamLocation.QUERY, "STRING", "IN",
                ParamOrigin.SQL_BIND);

        // 6. JSON field discovery from JSON_VALUE, nested paths, and json_object_t getters
        String jsonSql = """
                DECLARE
                  l_name VARCHAR2(200);
                  l_tot  NUMBER;
                  l_obj  JSON_OBJECT_T := JSON_OBJECT_T.parse(:body_text);
                  l_amt  NUMBER;
                  l_act  BOOLEAN;
                BEGIN
                  SELECT JSON_VALUE(:body_text, '$.customer_name'),
                         JSON_VALUE(:body_text, '$.order.total' RETURNING NUMBER)
                    INTO l_name, l_tot
                    FROM dual;
                  l_amt := l_obj.get_Number('amount');
                  l_act := l_obj.get_Boolean('active');
                END;
                """;
        List<DiscoveredParam> jsonDiscovered = OrdsEndpointTestPlan.discoverParameters(
                "POST", "plsql/block", "orders/", jsonSql, List.of());
        assertEquals(3, jsonDiscovered.size(),
                "Top-level JSON_VALUE and JSON_OBJECT_T fields should be discovered; nested paths omitted from flat params");
        assertParam(jsonDiscovered.get(0), "customer_name", null, ParamLocation.BODY, "STRING", "IN",
                ParamOrigin.JSON_PATH);
        assertParam(jsonDiscovered.get(1), "amount", null, ParamLocation.BODY, "DOUBLE", "IN",
                ParamOrigin.JSON_PATH);
        assertParam(jsonDiscovered.get(2), "active", null, ParamLocation.BODY, "BOOLEAN", "IN",
                ParamOrigin.JSON_PATH);
    }

    private static void testUrlConstruction() {
        URI base = OrdsEndpointUrl.base("https://example.test/ords/schema/");
        List<DiscoveredParam> params = List.of(
                new DiscoveredParam("id", "id", ParamLocation.PATH, "STRING", "IN", ParamOrigin.TEMPLATE_URI),
                new DiscoveredParam("id_sub", "id_sub", ParamLocation.PATH, "STRING", "IN", ParamOrigin.TEMPLATE_URI),
                new DiscoveredParam("q", "q", ParamLocation.QUERY, "STRING", "IN", ParamOrigin.SQL_BIND),
                new DiscoveredParam("empty_param", "empty_param", ParamLocation.QUERY, "STRING", "IN",
                        ParamOrigin.SQL_BIND));

        Map<String, String> values = new LinkedHashMap<>();
        values.put(params.get(0).key(), "hello world");
        values.put(params.get(1).key(), "sub42");
        values.put(params.get(2).key(), "a&b");
        values.put(params.get(3).key(), "   ");

        // Verify space encoded as %20, :id does not clobber :id_sub, blank query param omitted, unmanaged ?debug=1 preserved
        String built = OrdsEndpointTestPlan.buildEndpointUrl(
                base, "/mod/", "items/:id/sub/:id_sub", params, values,
                "https://example.test/ords/schema/mod/items/:id/sub/:id_sub?debug=1&q=stale");
        assertEquals("https://example.test/ords/schema/mod/items/hello%20world/sub/sub42?debug=1&q=a%26b",
                built, "URL assembly mismatch");
    }

    private static void testJsonBodyPrefill() {
        // 1. Empty for GET / HEAD
        List<DiscoveredParam> bodyParams = List.of(
                new DiscoveredParam("count", "count", ParamLocation.BODY, "INT", "IN", ParamOrigin.SQL_BIND),
                new DiscoveredParam("price", "price", ParamLocation.BODY, "DOUBLE", "IN", ParamOrigin.SQL_BIND),
                new DiscoveredParam("enabled", "enabled", ParamLocation.BODY, "BOOLEAN", "IN", ParamOrigin.SQL_BIND),
                new DiscoveredParam("note", "note", ParamLocation.BODY, "STRING", "IN", ParamOrigin.SQL_BIND));

        assertEquals("", OrdsEndpointTestPlan.prefillJsonBody("GET", "plsql/block", "application/json",
                "BEGIN NULL; END;", bodyParams, Map.of()), "GET must produce empty body");
        assertEquals("", OrdsEndpointTestPlan.prefillJsonBody("HEAD", "plsql/block", "application/json",
                "BEGIN NULL; END;", bodyParams, Map.of()), "HEAD must produce empty body");

        // 2. Typed defaults
        String defaultsJson = OrdsEndpointTestPlan.prefillJsonBody(
                "POST", "plsql/block", "application/json", "", bodyParams, Map.of());
        String expectedDefaults = """
                {
                  "count": 0,
                  "price": 0.0,
                  "enabled": false,
                  "note": ""
                }""";
        assertEquals(expectedDefaults, defaultsJson, "Typed JSON defaults mismatch");

        // 3. Typed non-blank values + escaped strings (quotes, newlines, control chars) + nested JSON paths
        Map<String, String> values = new LinkedHashMap<>();
        values.put(bodyParams.get(0).key(), "42");
        values.put(bodyParams.get(1).key(), "19.5");
        values.put(bodyParams.get(2).key(), "true");
        values.put(bodyParams.get(3).key(), "line1\n\u0007\"quoted\"");

        String nestedSql = """
                SELECT JSON_VALUE(:body_text, '$.order.total' RETURNING NUMBER),
                       JSON_VALUE(:body_text, '$.items[*].sku')
                  FROM dual;
                """;
        String populatedJson = OrdsEndpointTestPlan.prefillJsonBody(
                "POST", "plsql/block", "application/json", nestedSql, bodyParams, values);
        String expectedPopulated = """
                {
                  "count": 42,
                  "price": 19.5,
                  "enabled": true,
                  "note": "line1\\n\\u0007\\"quoted\\"",
                  "order": {
                    "total": 0.0
                  },
                  "items": [
                    {
                      "sku": ""
                    }
                  ]
                }""";
        assertEquals(expectedPopulated, populatedJson, "Typed + nested JSON prefill mismatch");

        // 4. Fallback "{\n  \n}" when raw :body / :body_text is referenced in POST/PUT with no structured fields
        assertEquals("{\n  \n}",
                OrdsEndpointTestPlan.prefillJsonBody("POST", "plsql/block", "", "DECLARE l CLOB := :body; BEGIN NULL; END;",
                        List.of(), Map.of()),
                "POST raw :body fallback mismatch");
        assertEquals("{\n  \n}",
                OrdsEndpointTestPlan.prefillJsonBody("PUT", "plsql/block", "application/json",
                        "DECLARE l CLOB := :body_text; BEGIN NULL; END;", List.of(), Map.of()),
                "PUT raw :body_text fallback mismatch");
    }

    private static void testAuthAndHeaders() {
        // Bearer raw "abc" and "Bearer abc"
        Map<String, String> bearerRaw = OrdsEndpointTestPlan.buildHeaders(
                new AuthConfig(AuthType.BEARER, "abc", "", ""),
                List.of(), Map.of(), List.of(), null, false);
        assertEquals("Bearer abc", bearerRaw.get("Authorization"), "Bearer raw token");

        Map<String, String> bearerPrefixed = OrdsEndpointTestPlan.buildHeaders(
                new AuthConfig(AuthType.BEARER, "Bearer abc", "", ""),
                List.of(), Map.of(), List.of(), null, false);
        assertEquals("Bearer abc", bearerPrefixed.get("Authorization"), "Bearer prefixed token");

        // Basic UTF-8 Base64 encoding
        Map<String, String> basicHeaders = OrdsEndpointTestPlan.buildHeaders(
                new AuthConfig(AuthType.BASIC, "", "josé", "päss"),
                List.of(), Map.of(), List.of(), null, false);
        String expectedBasic = "Basic " + Base64.getEncoder()
                .encodeToString("josé:päss".getBytes(StandardCharsets.UTF_8));
        assertEquals(expectedBasic, basicHeaders.get("Authorization"), "Basic UTF-8 Base64");

        // Custom header overrides Accept/Content-Type, HEADER param inclusion/omission, blank custom row ignored
        DiscoveredParam headerIncluded = new DiscoveredParam(
                "X-Included", "X-Included", ParamLocation.HEADER, "STRING", "IN", ParamOrigin.DEFINED_PARAM);
        DiscoveredParam headerBlank = new DiscoveredParam(
                "X-Blank", "X-Blank", ParamLocation.HEADER, "STRING", "IN", ParamOrigin.DEFINED_PARAM);
        Map<String, String> pVals = new LinkedHashMap<>();
        pVals.put(headerIncluded.key(), "val-1");
        pVals.put(headerBlank.key(), "   ");

        List<HeaderEntry> custom = List.of(
                new HeaderEntry("", "   ", true), // completely blank custom row: ignored
                new HeaderEntry("accept", "application/xml", true),
                new HeaderEntry("content-type", "text/plain; charset=utf-8", true),
                new HeaderEntry("X-Disabled", "nope", false));

        Map<String, String> built = OrdsEndpointTestPlan.buildHeaders(
                AuthConfig.none(), List.of(headerIncluded, headerBlank), pVals, custom,
                "application/json", true);
        assertEquals("application/xml", built.get("accept"), "Custom Accept override");
        assertEquals("text/plain; charset=utf-8", built.get("content-type"), "Custom Content-Type override");
        assertEquals("val-1", built.get("X-Included"), "Non-blank HEADER param included");
        assertTrue(!built.containsKey("X-Blank"), "Blank HEADER param omitted");
        assertTrue(!built.containsKey("X-Disabled"), "Disabled custom header omitted");
        assertTrue(!built.containsKey("Accept"), "Original Accept key replaced case-insensitively");
        assertTrue(!built.containsKey("Content-Type"), "Original Content-Type key replaced case-insensitively");

        // Rejections: CRLF, ':' in Basic username, restricted headers
        rejected(() -> OrdsEndpointTestPlan.buildHeaders(
                new AuthConfig(AuthType.BEARER, "abc\r\nX-Evil: 1", "", ""),
                List.of(), Map.of(), List.of(), null, false));
        rejected(() -> OrdsEndpointTestPlan.buildHeaders(
                new AuthConfig(AuthType.BASIC, "", "bad:user", "pass"),
                List.of(), Map.of(), List.of(), null, false));
        rejected(() -> OrdsEndpointTestPlan.buildHeaders(
                AuthConfig.none(), List.of(), Map.of(),
                List.of(new HeaderEntry("X-Bad", "one\ntwo", true)), null, false));
        rejected(() -> OrdsEndpointTestPlan.buildHeaders(
                AuthConfig.none(), List.of(), Map.of(),
                List.of(new HeaderEntry("Host", "evil.test", true)), null, false));
        rejected(() -> OrdsEndpointTestPlan.buildHeaders(
                AuthConfig.none(), List.of(), Map.of(),
                List.of(new HeaderEntry("Content-Length", "99", true)), null, false));
        rejected(() -> OrdsEndpointTestPlan.buildHeaders(
                AuthConfig.none(), List.of(), Map.of(),
                List.of(new HeaderEntry("   ", "non-blank-val", true)), null, false));
    }

    private static void testLiveHttpEndToEnd() throws Exception {
        AtomicInteger callCount = new AtomicInteger();
        AtomicReference<String> seenMethod = new AtomicReference<>();
        AtomicReference<String> seenQuery = new AtomicReference<>();
        AtomicReference<String> seenAuth = new AtomicReference<>();
        AtomicReference<String> seenTenant = new AtomicReference<>();
        AtomicReference<String> seenCustom = new AtomicReference<>();
        AtomicReference<String> seenContentType = new AtomicReference<>();
        AtomicReference<String> seenBody = new AtomicReference<>();

        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        try {
            server.createContext("/ords/hr/orders/42", exchange -> {
                int n = callCount.incrementAndGet();
                seenMethod.set(exchange.getRequestMethod());
                seenQuery.set(exchange.getRequestURI().getRawQuery());
                Headers reqHeaders = exchange.getRequestHeaders();
                seenAuth.set(reqHeaders.getFirst("Authorization"));
                seenTenant.set(reqHeaders.getFirst("X-Tenant"));
                seenCustom.set(reqHeaders.getFirst("X-Custom"));
                seenContentType.set(reqHeaders.getFirst("Content-Type"));
                seenBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));

                if (n == 1) {
                    byte[] resp = "{\"ok\":true,\"msg\":\"héllo\"}".getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
                    exchange.getResponseHeaders().add("X-Ords-Out", "out-123");
                    exchange.sendResponseHeaders(200, resp.length);
                    exchange.getResponseBody().write(resp);
                } else if (n == 2) {
                    byte[] resp = "redirecting".getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().add("Location", "https://example.test/elsewhere");
                    exchange.getResponseHeaders().add("WWW-Authenticate", "Bearer realm=\"ords\"");
                    exchange.sendResponseHeaders(302, resp.length);
                    exchange.getResponseBody().write(resp);
                } else {
                    byte[] resp = "legacy-ok".getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().add("Content-Type", "text/plain; charset=utf-8");
                    exchange.sendResponseHeaders(200, resp.length);
                    exchange.getResponseBody().write(resp);
                }
                exchange.close();
            });
            server.createContext("/ords/hr/orders/never-follow", exchange -> {
                callCount.incrementAndGet();
                exchange.sendResponseHeaders(500, 0);
                exchange.close();
            });
            server.start();

            int port = server.getAddress().getPort();
            URI base = OrdsEndpointUrl.base("http://127.0.0.1:" + port + "/ords/hr/");
            List<DiscoveredParam> params = List.of(
                    new DiscoveredParam("id", "id", ParamLocation.PATH, "INT", "IN", ParamOrigin.TEMPLATE_URI),
                    new DiscoveredParam("filter", "filter", ParamLocation.QUERY, "STRING", "IN", ParamOrigin.SQL_BIND),
                    new DiscoveredParam("X-Tenant", "X-Tenant", ParamLocation.HEADER, "STRING", "IN",
                            ParamOrigin.DEFINED_PARAM),
                    new DiscoveredParam("amount", "amount", ParamLocation.BODY, "DOUBLE", "IN", ParamOrigin.JSON_PATH));

            Map<String, String> values = new LinkedHashMap<>();
            values.put(params.get(0).key(), "42");
            values.put(params.get(1).key(), "open");
            values.put(params.get(2).key(), "acme");
            values.put(params.get(3).key(), "12.5");

            String urlStr = OrdsEndpointTestPlan.buildEndpointUrl(
                    base, "/orders/", ":id", params, values, null);
            String jsonBody = OrdsEndpointTestPlan.prefillJsonBody(
                    "POST", "plsql/block", "application/json", "", params, values);
            Map<String, String> headers = OrdsEndpointTestPlan.buildHeaders(
                    new AuthConfig(AuthType.BEARER, "tok-99", "", ""),
                    params, values, List.of(new HeaderEntry("X-Custom", "yes", true)),
                    null, !jsonBody.isEmpty());

            String resp1 = OrdsEndpointCommand.request("POST", URI.create(urlStr), headers, jsonBody);
            assertEquals("POST", seenMethod.get(), "HTTP method");
            assertEquals("filter=open", seenQuery.get(), "Query string");
            assertEquals("Bearer tok-99", seenAuth.get(), "Authorization header");
            assertEquals("acme", seenTenant.get(), "HEADER param");
            assertEquals("yes", seenCustom.get(), "Custom header");
            assertEquals("application/json; charset=utf-8", seenContentType.get(), "Content-Type header");
            assertEquals("{\n  \"amount\": 12.5\n}", seenBody.get(), "JSON request body");

            assertTrue(resp1.startsWith("HTTP 200 ("), "Expected HTTP 200 status line: " + resp1);
            assertTrue(resp1.toLowerCase(Locale.ROOT).contains("x-ords-out: out-123"),
                    "Expected custom response header: " + resp1);
            assertTrue(resp1.contains("{\"ok\":true,\"msg\":\"héllo\"}"), "Expected UTF-8 response body: " + resp1);

            // 302 without following redirect + Location + WWW-Authenticate
            String resp2 = OrdsEndpointCommand.request("GET",
                    URI.create("http://127.0.0.1:" + port + "/ords/hr/orders/42"), Map.of(), "");
            assertEquals(2, callCount.get(), "302 must not follow redirect");
            assertTrue(resp2.startsWith("HTTP 302 ("), "Expected HTTP 302: " + resp2);
            assertTrue(resp2.toLowerCase(Locale.ROOT).contains("location: https://example.test/elsewhere"),
                    "Expected Location header: " + resp2);
            assertTrue(resp2.toLowerCase(Locale.ROOT).contains("www-authenticate: bearer realm=\"ords\""),
                    "Expected WWW-Authenticate header: " + resp2);

            // 3-arg backwards-compatible OrdsEndpointCommand.request(method, uri, body)
            String resp3 = OrdsEndpointCommand.request("POST",
                    URI.create("http://127.0.0.1:" + port + "/ords/hr/orders/42"), "{\"ping\":1}");
            assertEquals("{\"ping\":1}", seenBody.get(), "3-arg request body");
            assertTrue(resp3.startsWith("HTTP 200 (") && resp3.contains("legacy-ok"),
                    "Expected 3-arg request response: " + resp3);
        } finally {
            server.stop(0);
        }
    }

    private static void assertParam(
            DiscoveredParam actual,
            String name,
            String bindName,
            ParamLocation location,
            String paramType,
            String accessMethod,
            ParamOrigin origin) {
        assertEquals(name, actual.name(), "param.name");
        assertEquals(bindName, actual.bindName(), "param.bindName");
        assertEquals(location, actual.location(), "param.location");
        assertEquals(paramType, actual.paramType(), "param.paramType");
        assertEquals(accessMethod, actual.accessMethod(), "param.accessMethod");
        assertEquals(origin, actual.origin(), "param.origin");
    }

    private static void assertEquals(Object expected, Object actual, String label) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError(label + ": expected <" + expected + "> but got <" + actual + ">");
        }
    }

    private static void assertTrue(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    private static void rejected(Runnable action) {
        try {
            action.run();
        } catch (IllegalArgumentException expected) {
            return;
        }
        throw new AssertionError("Expected IllegalArgumentException");
    }
}
