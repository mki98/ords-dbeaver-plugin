package io.github.mki98.dbeaver.ords;

import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Pure Java 21 endpoint test planning: parameter discovery, URL assembly, JSON body prefill, and header/auth validation. */
final class OrdsEndpointTestPlan {
    enum ParamLocation { PATH, QUERY, HEADER, BODY }

    enum ParamOrigin {
        TEMPLATE_URI("Template URI"),
        DEFINED_PARAM("Parameters"),
        TEMPLATE_AND_PARAM("Template + Params"),
        SQL_BIND("Handler SQL (:bind)"),
        JSON_PATH("Handler SQL (JSON)");

        private final String label;

        ParamOrigin(String label) {
            this.label = label;
        }

        String label() {
            return label;
        }
    }

    record DiscoveredParam(
            String name,
            String bindName,
            ParamLocation location,
            String paramType,
            String accessMethod,
            ParamOrigin origin) {
        String key() {
            return location.name() + ":" + name.toUpperCase(Locale.ROOT);
        }
    }

    enum AuthType { NONE, BEARER, BASIC }

    record AuthConfig(AuthType type, String bearerToken, String basicUser, String basicPassword) {
        static AuthConfig none() {
            return new AuthConfig(AuthType.NONE, "", "", "");
        }
    }

    record HeaderEntry(String name, String value, boolean enabled) { }

    private record JsonFieldHint(String path, String paramType) { }

    private static final Set<String> ALWAYS_IMPLICIT_BINDS = Set.of(
            "BODY", "BODY_TEXT", "CONTENT_TYPE", "CURRENT_USER",
            "ROW_OFFSET", "ROW_COUNT", "PAGE_OFFSET", "PAGE_SIZE");

    private static final Set<String> IMPLICIT_RESPONSE_BINDS = Set.of(
            "STATUS", "STATUS_CODE", "FORWARD_LOCATION", "LOCATION");

    private static final Set<String> RESTRICTED_HEADERS = Set.of(
            "connection", "content-length", "expect", "host", "upgrade");

    private static final Pattern HEADER_TOKEN = Pattern.compile("^[!#$%&'*+.^_`|~0-9A-Za-z-]+$");

    private static final Pattern JSON_PATH_LITERAL = Pattern.compile(
            "^\\$\\.([A-Za-z_][A-Za-z0-9_-]*(?:(?:\\[\\*\\]|\\[\\d+\\])?(?:\\.[A-Za-z_][A-Za-z0-9_-]*))*)$");

    private static final Pattern RETURNING_TYPE = Pattern.compile(
            "(?i)^\\s*RETURNING\\s+(NUMBER|NUMERIC|FLOAT|DOUBLE|BINARY_DOUBLE|BINARY_FLOAT|DECIMAL|INT|INTEGER|DATE|TIMESTAMP|BOOLEAN)\\b");

    private static final Pattern JSON_OBJ_STRING = Pattern.compile(
            "(?i)\\.(?:get_string|get_varchar2|get_clob)\\s*\\(\\s*'([A-Za-z_][A-Za-z0-9_-]*)'");
    private static final Pattern JSON_OBJ_NUMBER = Pattern.compile(
            "(?i)\\.get_number\\s*\\(\\s*'([A-Za-z_][A-Za-z0-9_-]*)'");
    private static final Pattern JSON_OBJ_BOOLEAN = Pattern.compile(
            "(?i)\\.get_boolean\\s*\\(\\s*'([A-Za-z_][A-Za-z0-9_-]*)'");
    private static final Pattern JSON_OBJ_DATE = Pattern.compile(
            "(?i)\\.(?:get_date|get_timestamp)\\s*\\(\\s*'([A-Za-z_][A-Za-z0-9_-]*)'");
    private static final Pattern APEX_JSON_GET = Pattern.compile(
            "(?i)apex_json\\.get_(varchar2|number|boolean|date)\\s*\\(\\s*(?:p_path\\s*=>\\s*)?'([A-Za-z_][A-Za-z0-9_.-]*)'");

    private OrdsEndpointTestPlan() { }

    static List<DiscoveredParam> discoverParameters(
            String method,
            String sourceType,
            String templatePattern,
            String sqlSource,
            List<OrdsParameterInput> definedParams) {
        String httpMethod = normalizeMethod(method);
        List<String> pathPlaceholders = OrdsWorksheetSql.extractPathPlaceholders(templatePattern);
        List<OrdsParameterInput> params = definedParams == null ? List.of() : definedParams;

        Set<String> allDefinedKeys = new HashSet<>();
        for (OrdsParameterInput p : params) {
            if (p == null) continue;
            String name = safeTrim(p.name());
            if (!name.isEmpty()) {
                allDefinedKeys.add(name.toUpperCase(Locale.ROOT));
            }
            String bind = effectiveBind(p);
            if (!bind.isEmpty()) {
                allDefinedKeys.add(bind.toUpperCase(Locale.ROOT));
            }
        }

        boolean[] consumed = new boolean[params.size()];
        List<DiscoveredParam> discovered = new ArrayList<>();
        Set<String> pathKeys = new HashSet<>();

        // Pass 1: Path placeholders
        for (String placeholder : pathPlaceholders) {
            pathKeys.add(placeholder.toUpperCase(Locale.ROOT));
            int matchIdx = findMatchingUriParam(params, consumed, placeholder);
            if (matchIdx >= 0) {
                consumed[matchIdx] = true;
                OrdsParameterInput p = params.get(matchIdx);
                discovered.add(new DiscoveredParam(
                        placeholder,
                        effectiveBind(p),
                        ParamLocation.PATH,
                        nonBlankOr(p.paramType(), "STRING"),
                        nonBlankOr(p.accessMethod(), "IN"),
                        ParamOrigin.TEMPLATE_AND_PARAM));
            } else {
                discovered.add(new DiscoveredParam(
                        placeholder,
                        placeholder,
                        ParamLocation.PATH,
                        "STRING",
                        "IN",
                        ParamOrigin.TEMPLATE_URI));
            }
        }

        // Pass 2: Defined handler parameters
        for (int i = 0; i < params.size(); i++) {
            if (consumed[i]) continue;
            OrdsParameterInput p = params.get(i);
            if (p == null || "OUT".equalsIgnoreCase(safeTrim(p.accessMethod()))) continue;
            String name = safeTrim(p.name());
            if (name.isEmpty()) continue;
            String bind = effectiveBind(p);
            ParamLocation loc = resolveDefinedLocation(p.sourceType(), httpMethod);
            discovered.add(new DiscoveredParam(
                    name,
                    bind,
                    loc,
                    nonBlankOr(p.paramType(), "STRING"),
                    nonBlankOr(p.accessMethod(), "IN"),
                    ParamOrigin.DEFINED_PARAM));
        }

        // Pass 3: Undeclared SQL/PLSQL :bind variables
        List<String> sqlBinds = OrdsWorksheetSql.extractBinds(sqlSource);
        Set<String> assignedBinds = extractAssignedBinds(sqlSource);
        ParamLocation undeclaredLocation = ("POST".equals(httpMethod) || "PUT".equals(httpMethod))
                ? ParamLocation.BODY
                : ParamLocation.QUERY;

        for (String bind : sqlBinds) {
            String upper = bind.toUpperCase(Locale.ROOT);
            if (pathKeys.contains(upper) || allDefinedKeys.contains(upper) || ALWAYS_IMPLICIT_BINDS.contains(upper)) {
                continue;
            }
            if (IMPLICIT_RESPONSE_BINDS.contains(upper) && assignedBinds.contains(upper)) {
                continue;
            }
            discovered.add(new DiscoveredParam(
                    bind,
                    bind,
                    undeclaredLocation,
                    "STRING",
                    "IN",
                    ParamOrigin.SQL_BIND));
        }

        // Pass 4: JSON body field extraction for POST / PUT / DELETE
        if (("POST".equals(httpMethod) || "PUT".equals(httpMethod) || "DELETE".equals(httpMethod))
                && sqlSource != null && !sqlSource.isBlank()) {
            Set<String> existingBodyNames = new HashSet<>();
            for (DiscoveredParam dp : discovered) {
                if (dp.location() == ParamLocation.BODY) {
                    existingBodyNames.add(dp.name().toUpperCase(Locale.ROOT));
                }
            }
            for (JsonFieldHint hint : extractJsonFields(sqlSource)) {
                String path = hint.path();
                if (path.indexOf('.') >= 0 || path.indexOf('[') >= 0) {
                    continue;
                }
                String upper = path.toUpperCase(Locale.ROOT);
                if (existingBodyNames.add(upper)) {
                    discovered.add(new DiscoveredParam(
                            path,
                            null,
                            ParamLocation.BODY,
                            hint.paramType(),
                            "IN",
                            ParamOrigin.JSON_PATH));
                }
            }
        }

        return List.copyOf(discovered);
    }

    static String buildEndpointUrl(
            URI base,
            String modulePath,
            String templatePath,
            List<DiscoveredParam> params,
            Map<String, String> paramValues,
            String currentEndpointUrl) {
        String url = OrdsEndpointUrl.endpoint(base, modulePath, templatePath).toASCIIString();
        int qIdx = url.indexOf('?');
        String pathPart = qIdx >= 0 ? url.substring(0, qIdx) : url;
        String templateQueryPart = qIdx >= 0 ? url.substring(qIdx + 1) : "";

        List<DiscoveredParam> paramList = params == null ? List.of() : params;
        for (DiscoveredParam p : paramList) {
            if (p.location() != ParamLocation.PATH) continue;
            String val = paramValues == null ? null : paramValues.get(p.key());
            if (val != null && !val.isBlank()) {
                String encoded = encodeQuery(val.trim());
                pathPart = pathPart.replaceAll(
                        ":" + Pattern.quote(p.name()) + "(?![A-Za-z0-9_])",
                        Matcher.quoteReplacement(encoded));
            }
        }

        Set<String> managedQueryNames = new HashSet<>();
        for (DiscoveredParam p : paramList) {
            if (p.location() == ParamLocation.QUERY) {
                managedQueryNames.add(p.name().toUpperCase(Locale.ROOT));
            }
        }

        List<String> queryPairs = new ArrayList<>();
        String existingQuery = null;
        if (currentEndpointUrl != null && currentEndpointUrl.indexOf('?') >= 0) {
            existingQuery = currentEndpointUrl.substring(currentEndpointUrl.indexOf('?') + 1);
        } else if ((currentEndpointUrl == null || currentEndpointUrl.isBlank()) && !templateQueryPart.isEmpty()) {
            existingQuery = templateQueryPart;
        }

        if (existingQuery != null && !existingQuery.isEmpty()) {
            for (String rawPair : existingQuery.split("&")) {
                if (rawPair.isEmpty()) continue;
                int eq = rawPair.indexOf('=');
                String rawKey = eq >= 0 ? rawPair.substring(0, eq) : rawPair;
                String decodedKey = decodeQueryComponent(rawKey);
                if (!decodedKey.isEmpty() && !managedQueryNames.contains(decodedKey.toUpperCase(Locale.ROOT))) {
                    queryPairs.add(rawPair);
                }
            }
        }

        for (DiscoveredParam p : paramList) {
            if (p.location() != ParamLocation.QUERY) continue;
            String val = paramValues == null ? null : paramValues.get(p.key());
            if (val != null && !val.isBlank()) {
                queryPairs.add(encodeQuery(p.name()) + "=" + encodeQuery(val.trim()));
            }
        }

        return queryPairs.isEmpty() ? pathPart : pathPart + "?" + String.join("&", queryPairs);
    }

    static String prefillJsonBody(
            String method,
            String sourceType,
            String mimesAllowed,
            String sqlSource,
            List<DiscoveredParam> params,
            Map<String, String> paramValues) {
        String httpMethod = normalizeMethod(method);
        if ("GET".equals(httpMethod) || "HEAD".equals(httpMethod)) {
            return "";
        }

        List<DiscoveredParam> bodyParams = new ArrayList<>();
        if (params != null) {
            for (DiscoveredParam p : params) {
                if (p.location() == ParamLocation.BODY) {
                    bodyParams.add(p);
                }
            }
        }

        boolean jsonAllowed = true;
        if (mimesAllowed != null && !mimesAllowed.isBlank()) {
            String lowerMimes = mimesAllowed.toLowerCase(Locale.ROOT);
            jsonAllowed = lowerMimes.contains("json") || lowerMimes.contains("*/*");
        }
        if (!jsonAllowed && bodyParams.isEmpty()) {
            return "";
        }

        Map<String, Object> root = new LinkedHashMap<>();
        for (DiscoveredParam p : bodyParams) {
            String rawVal = paramValues == null ? null : paramValues.get(p.key());
            root.put(p.name(), toJsonValue(p.paramType(), rawVal));
        }

        if (sqlSource != null && !sqlSource.isBlank()) {
            for (JsonFieldHint hint : extractJsonFields(sqlSource)) {
                String path = hint.path();
                if (path.indexOf('.') >= 0 || path.indexOf('[') >= 0) {
                    insertNestedPath(root, path, toJsonValue(hint.paramType(), null));
                }
            }
        }

        if (!root.isEmpty()) {
            StringBuilder sb = new StringBuilder();
            writeJsonValue(sb, root, 0);
            return sb.toString();
        }

        if (("POST".equals(httpMethod) || "PUT".equals(httpMethod)) && jsonAllowed) {
            for (String bind : OrdsWorksheetSql.extractBinds(sqlSource)) {
                if ("BODY".equalsIgnoreCase(bind) || "BODY_TEXT".equalsIgnoreCase(bind)) {
                    return "{\n  \n}";
                }
            }
        }
        return "";
    }

    static void validateAuthAndHeaders(
            AuthConfig auth,
            List<DiscoveredParam> params,
            Map<String, String> paramValues,
            List<HeaderEntry> customHeaders) {
        if (auth != null) {
            if (auth.type() == AuthType.BEARER) {
                rejectCrLf(auth.bearerToken(), "Bearer token");
            } else if (auth.type() == AuthType.BASIC) {
                rejectCrLf(auth.basicUser(), "Basic auth username");
                rejectCrLf(auth.basicPassword(), "Basic auth password");
                if (auth.basicUser() != null && auth.basicUser().contains(":")) {
                    throw new IllegalArgumentException("Basic auth username cannot contain ':'.");
                }
            }
        }

        if (params != null) {
            for (DiscoveredParam p : params) {
                if (p.location() != ParamLocation.HEADER) continue;
                String name = safeTrim(p.name());
                rejectCrLf(p.name(), "Header name");
                String val = paramValues == null ? null : paramValues.get(p.key());
                if (val != null) {
                    rejectCrLf(val, "Header value");
                }
                if (!name.isEmpty()) {
                    validateHeaderName(name);
                }
            }
        }

        if (customHeaders != null) {
            for (HeaderEntry entry : customHeaders) {
                if (entry == null || !entry.enabled()) continue;
                rejectCrLf(entry.name(), "Header name");
                rejectCrLf(entry.value(), "Header value");
                String name = safeTrim(entry.name());
                String value = entry.value() == null ? "" : entry.value();
                if (name.isEmpty() && value.isBlank()) {
                    continue;
                }
                if (name.isEmpty()) {
                    throw new IllegalArgumentException("Enter a header name for every enabled custom header.");
                }
                validateHeaderName(name);
            }
        }
    }

    static Map<String, String> buildHeaders(
            AuthConfig auth,
            List<DiscoveredParam> params,
            Map<String, String> paramValues,
            List<HeaderEntry> customHeaders,
            String contentType,
            boolean hasBody) {
        validateAuthAndHeaders(auth, params, paramValues, customHeaders);

        Map<String, String> headers = new LinkedHashMap<>();
        putHeader(headers, "Accept", "application/json, text/plain, */*");

        if (hasBody) {
            String ct = (contentType == null || contentType.isBlank())
                    ? "application/json; charset=utf-8"
                    : contentType.trim();
            rejectCrLf(ct, "Content-Type");
            putHeader(headers, "Content-Type", ct);
        }

        if (params != null) {
            for (DiscoveredParam p : params) {
                if (p.location() != ParamLocation.HEADER) continue;
                String val = paramValues == null ? null : paramValues.get(p.key());
                if (val != null && !val.isBlank()) {
                    putHeader(headers, p.name().trim(), val.trim());
                }
            }
        }

        if (customHeaders != null) {
            for (HeaderEntry entry : customHeaders) {
                if (entry == null || !entry.enabled()) continue;
                String name = safeTrim(entry.name());
                if (name.isEmpty()) continue;
                String val = entry.value() == null ? "" : entry.value().trim();
                putHeader(headers, name, val);
            }
        }

        if (auth != null && auth.type() == AuthType.BEARER
                && auth.bearerToken() != null && !auth.bearerToken().isBlank()) {
            String stripped = auth.bearerToken().trim().replaceFirst("(?i)^bearer\\s+", "");
            if (!stripped.isEmpty()) {
                putHeader(headers, "Authorization", "Bearer " + stripped);
            }
        } else if (auth != null && auth.type() == AuthType.BASIC
                && ((auth.basicUser() != null && !auth.basicUser().isEmpty())
                || (auth.basicPassword() != null && !auth.basicPassword().isEmpty()))) {
            String user = auth.basicUser() == null ? "" : auth.basicUser();
            String pass = auth.basicPassword() == null ? "" : auth.basicPassword();
            String encoded = Base64.getEncoder().encodeToString((user + ":" + pass).getBytes(StandardCharsets.UTF_8));
            putHeader(headers, "Authorization", "Basic " + encoded);
        }

        return Collections.unmodifiableMap(headers);
    }

    private static int findMatchingUriParam(List<OrdsParameterInput> params, boolean[] consumed, String placeholder) {
        for (int i = 0; i < params.size(); i++) {
            if (consumed[i]) continue;
            OrdsParameterInput p = params.get(i);
            if (p == null) continue;
            if ("OUT".equalsIgnoreCase(safeTrim(p.accessMethod()))) continue;
            if (!"URI".equalsIgnoreCase(safeTrim(p.sourceType()))) continue;
            if (placeholder.equalsIgnoreCase(safeTrim(p.name())) || placeholder.equalsIgnoreCase(effectiveBind(p))) {
                return i;
            }
        }
        return -1;
    }

    private static ParamLocation resolveDefinedLocation(String sourceType, String httpMethod) {
        String src = safeTrim(sourceType).toUpperCase(Locale.ROOT);
        return switch (src) {
            case "HEADER" -> ParamLocation.HEADER;
            case "RESPONSE" -> ("POST".equals(httpMethod) || "PUT".equals(httpMethod))
                    ? ParamLocation.BODY
                    : ParamLocation.QUERY;
            default -> ParamLocation.QUERY;
        };
    }

    private static Set<String> extractAssignedBinds(String sql) {
        Set<String> assigned = new HashSet<>();
        if (sql == null || sql.isEmpty()) return assigned;
        int len = sql.length();
        int at = 0;
        while (at < len) {
            char ch = sql.charAt(at);
            if (sql.startsWith("--", at)) {
                int nl = sql.indexOf('\n', at + 2);
                at = nl < 0 ? len : nl + 1;
                continue;
            }
            if (sql.startsWith("/*", at)) {
                int end = sql.indexOf("*/", at + 2);
                at = end < 0 ? len : end + 2;
                continue;
            }
            int qEnd = matchQQuote(sql, at);
            if (qEnd > at) {
                at = qEnd;
                continue;
            }
            if (ch == '\'' || ch == '"') {
                at = skipQuoted(sql, at, ch);
                continue;
            }
            if (sql.startsWith(":=", at) || sql.startsWith("::", at)) {
                at += 2;
                continue;
            }
            if (ch == ':' && at + 1 < len && isBindStart(sql.charAt(at + 1))
                    && (at == 0 || !isIdentPart(sql.charAt(at - 1)))) {
                int end = at + 2;
                while (end < len && isIdentPart(sql.charAt(end))) end++;
                String bindName = sql.substring(at + 1, end);
                int ws = end;
                while (ws < len && Character.isWhitespace(sql.charAt(ws))) ws++;
                if (sql.startsWith(":=", ws)) {
                    assigned.add(bindName.toUpperCase(Locale.ROOT));
                }
                at = end;
                continue;
            }
            at++;
        }
        return assigned;
    }

    private static List<JsonFieldHint> extractJsonFields(String sql) {
        Map<String, JsonFieldHint> hints = new LinkedHashMap<>();
        String stripped = stripSqlComments(sql);
        int len = stripped.length();
        int at = 0;

        while (at < len) {
            char ch = stripped.charAt(at);
            int qEnd = matchQQuote(stripped, at);
            if (qEnd > at) {
                at = qEnd;
                continue;
            }
            if (ch == '"') {
                at = skipQuoted(stripped, at, '"');
                continue;
            }
            if (ch == '\'') {
                int end = skipQuoted(stripped, at, '\'');
                String literal = stripped.substring(at + 1, Math.max(at + 1, end - 1)).replace("''", "'");
                Matcher pathMatcher = JSON_PATH_LITERAL.matcher(literal);
                if (pathMatcher.matches()) {
                    String path = pathMatcher.group(1);
                    String inferred = inferReturningType(stripped, end);
                    addJsonHint(hints, path, inferred);
                }
                at = end;
                continue;
            }
            at++;
        }

        collectPatternHints(hints, JSON_OBJ_STRING.matcher(stripped), "STRING", 1);
        collectPatternHints(hints, JSON_OBJ_NUMBER.matcher(stripped), "DOUBLE", 1);
        collectPatternHints(hints, JSON_OBJ_BOOLEAN.matcher(stripped), "BOOLEAN", 1);
        collectPatternHints(hints, JSON_OBJ_DATE.matcher(stripped), "TIMESTAMP", 1);

        Matcher apex = APEX_JSON_GET.matcher(stripped);
        while (apex.find()) {
            String kind = apex.group(1).toLowerCase(Locale.ROOT);
            String path = apex.group(2);
            String type = switch (kind) {
                case "number" -> "DOUBLE";
                case "boolean" -> "BOOLEAN";
                case "date" -> "TIMESTAMP";
                default -> "STRING";
            };
            addJsonHint(hints, path, type);
        }

        return List.copyOf(hints.values());
    }

    private static void collectPatternHints(Map<String, JsonFieldHint> hints, Matcher m, String type, int group) {
        while (m.find()) {
            addJsonHint(hints, m.group(group), type);
        }
    }

    private static void addJsonHint(Map<String, JsonFieldHint> hints, String path, String type) {
        String key = path.toUpperCase(Locale.ROOT);
        JsonFieldHint existing = hints.get(key);
        if (existing == null || ("STRING".equals(existing.paramType()) && !"STRING".equals(type))) {
            hints.put(key, new JsonFieldHint(path, type));
        }
    }

    private static String inferReturningType(String sql, int afterQuoteIdx) {
        int end = Math.min(sql.length(), afterQuoteIdx + 64);
        Matcher m = RETURNING_TYPE.matcher(sql.substring(afterQuoteIdx, end));
        if (!m.find()) return "STRING";
        return switch (m.group(1).toUpperCase(Locale.ROOT)) {
            case "NUMBER", "NUMERIC", "FLOAT", "DOUBLE", "BINARY_DOUBLE", "BINARY_FLOAT", "DECIMAL" -> "DOUBLE";
            case "INT", "INTEGER" -> "INT";
            case "DATE", "TIMESTAMP" -> "TIMESTAMP";
            case "BOOLEAN" -> "BOOLEAN";
            default -> "STRING";
        };
    }

    private static String stripSqlComments(String sql) {
        if (sql == null || sql.isEmpty()) return "";
        StringBuilder out = new StringBuilder(sql.length());
        int len = sql.length();
        int at = 0;
        while (at < len) {
            char ch = sql.charAt(at);
            if (sql.startsWith("--", at)) {
                int nl = sql.indexOf('\n', at + 2);
                int end = nl < 0 ? len : nl;
                out.append(' ');
                at = end;
                continue;
            }
            if (sql.startsWith("/*", at)) {
                int end = sql.indexOf("*/", at + 2);
                int stop = end < 0 ? len : end + 2;
                out.append(' ');
                at = stop;
                continue;
            }
            int qEnd = matchQQuote(sql, at);
            if (qEnd > at) {
                out.append(sql, at, qEnd);
                at = qEnd;
                continue;
            }
            if (ch == '\'' || ch == '"') {
                int end = skipQuoted(sql, at, ch);
                out.append(sql, at, end);
                at = end;
                continue;
            }
            out.append(ch);
            at++;
        }
        return out.toString();
    }

    @SuppressWarnings("unchecked")
    private static void insertNestedPath(Map<String, Object> root, String path, Object leafValue) {
        String[] parts = path.split("\\.");
        Map<String, Object> current = root;
        for (int i = 0; i < parts.length; i++) {
            String part = parts[i];
            int bracket = part.indexOf('[');
            boolean isArray = bracket >= 0;
            String key = isArray ? part.substring(0, bracket) : part;
            boolean isLeaf = (i == parts.length - 1);

            if (isLeaf) {
                if (isArray) {
                    if (!current.containsKey(key)) {
                        List<Object> list = new ArrayList<>();
                        list.add(leafValue);
                        current.put(key, list);
                    }
                } else {
                    current.putIfAbsent(key, leafValue);
                }
                return;
            }

            if (isArray) {
                Object existing = current.get(key);
                List<Object> list;
                if (existing == null) {
                    if (current.containsKey(key)) return;
                    list = new ArrayList<>();
                    current.put(key, list);
                } else if (existing instanceof List<?> l) {
                    list = (List<Object>) l;
                } else {
                    return;
                }
                if (list.isEmpty()) {
                    Map<String, Object> elem = new LinkedHashMap<>();
                    list.add(elem);
                    current = elem;
                } else if (list.get(0) instanceof Map<?, ?> m) {
                    current = (Map<String, Object>) m;
                } else {
                    return;
                }
            } else {
                Object existing = current.get(key);
                if (existing == null) {
                    if (current.containsKey(key)) return;
                    Map<String, Object> child = new LinkedHashMap<>();
                    current.put(key, child);
                    current = child;
                } else if (existing instanceof Map<?, ?> m) {
                    current = (Map<String, Object>) m;
                } else {
                    return;
                }
            }
        }
    }

    private static Object toJsonValue(String paramType, String rawVal) {
        String type = paramType == null ? "STRING" : paramType.trim().toUpperCase(Locale.ROOT);
        if (rawVal != null && !rawVal.isBlank()) {
            String trimmed = rawVal.trim();
            return switch (type) {
                case "INT", "LONG" -> {
                    try {
                        yield Long.parseLong(trimmed);
                    } catch (NumberFormatException e) {
                        yield trimmed;
                    }
                }
                case "DOUBLE" -> {
                    try {
                        double d = Double.parseDouble(trimmed);
                        yield Double.isFinite(d) ? d : trimmed;
                    } catch (NumberFormatException e) {
                        yield trimmed;
                    }
                }
                case "BOOLEAN" -> {
                    if ("true".equalsIgnoreCase(trimmed) || "1".equals(trimmed)) yield Boolean.TRUE;
                    if ("false".equalsIgnoreCase(trimmed) || "0".equals(trimmed)) yield Boolean.FALSE;
                    yield trimmed;
                }
                default -> trimmed;
            };
        }
        return switch (type) {
            case "INT", "LONG" -> 0L;
            case "DOUBLE" -> 0.0d;
            case "BOOLEAN" -> Boolean.FALSE;
            default -> "";
        };
    }

    private static void writeJsonValue(StringBuilder sb, Object value, int indent) {
        if (value == null) {
            sb.append("null");
        } else if (value instanceof Boolean || value instanceof Number) {
            sb.append(value);
        } else if (value instanceof Map<?, ?> map) {
            if (map.isEmpty()) {
                sb.append("{}");
                return;
            }
            sb.append("{\n");
            int idx = 0;
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (idx++ > 0) sb.append(",\n");
                appendIndent(sb, indent + 2);
                appendJsonString(sb, String.valueOf(entry.getKey()));
                sb.append(": ");
                writeJsonValue(sb, entry.getValue(), indent + 2);
            }
            sb.append('\n');
            appendIndent(sb, indent);
            sb.append('}');
        } else if (value instanceof List<?> list) {
            if (list.isEmpty()) {
                sb.append("[]");
                return;
            }
            sb.append("[\n");
            for (int i = 0; i < list.size(); i++) {
                if (i > 0) sb.append(",\n");
                appendIndent(sb, indent + 2);
                writeJsonValue(sb, list.get(i), indent + 2);
            }
            sb.append('\n');
            appendIndent(sb, indent);
            sb.append(']');
        } else {
            appendJsonString(sb, String.valueOf(value));
        }
    }

    private static void appendIndent(StringBuilder sb, int spaces) {
        for (int i = 0; i < spaces; i++) sb.append(' ');
    }

    private static void appendJsonString(StringBuilder sb, String s) {
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        sb.append('"');
    }

    private static void validateHeaderName(String name) {
        if (!HEADER_TOKEN.matcher(name).matches()) {
            throw new IllegalArgumentException("Invalid header name: '" + name + "'.");
        }
        if (RESTRICTED_HEADERS.contains(name.toLowerCase(Locale.ROOT))) {
            throw new IllegalArgumentException("Header '" + name + "' is managed automatically by the HTTP client.");
        }
    }

    private static void rejectCrLf(String value, String label) {
        if (value != null && (value.indexOf('\r') >= 0 || value.indexOf('\n') >= 0)) {
            throw new IllegalArgumentException(label + " cannot contain CR or LF characters.");
        }
    }

    private static void putHeader(Map<String, String> headers, String name, String value) {
        headers.keySet().removeIf(k -> k.equalsIgnoreCase(name));
        headers.put(name, value);
    }

    private static String encodeQuery(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static String decodeQueryComponent(String s) {
        try {
            return URLDecoder.decode(s, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            return s;
        }
    }

    private static String normalizeMethod(String method) {
        return (method == null || method.isBlank()) ? "GET" : method.trim().toUpperCase(Locale.ROOT);
    }

    private static String effectiveBind(OrdsParameterInput p) {
        String bind = safeTrim(p.bindName());
        return bind.isEmpty() ? safeTrim(p.name()) : bind;
    }

    private static String safeTrim(String s) {
        return s == null ? "" : s.trim();
    }

    private static String nonBlankOr(String s, String fallback) {
        return (s == null || s.isBlank()) ? fallback : s.trim();
    }

    private static int matchQQuote(String s, int at) {
        int len = s.length();
        if (at + 3 >= len) return at;
        char q = s.charAt(at);
        if ((q != 'q' && q != 'Q') || s.charAt(at + 1) != '\'') return at;
        char open = s.charAt(at + 2);
        char close = switch (open) {
            case '[' -> ']';
            case '(' -> ')';
            case '{' -> '}';
            case '<' -> '>';
            default -> open;
        };
        int i = at + 3;
        while (i + 1 < len) {
            if (s.charAt(i) == close && s.charAt(i + 1) == '\'') {
                return i + 2;
            }
            i++;
        }
        return len;
    }

    private static int skipQuoted(String s, int at, char quote) {
        int len = s.length();
        int i = at + 1;
        while (i < len) {
            if (s.charAt(i++) == quote) {
                if (i < len && s.charAt(i) == quote) i++;
                else return i;
            }
        }
        return len;
    }

    private static boolean isBindStart(char ch) {
        return Character.isLetter(ch) || ch == '_';
    }

    private static boolean isIdentPart(char ch) {
        return Character.isLetterOrDigit(ch) || ch == '_' || ch == '$' || ch == '#';
    }
}
