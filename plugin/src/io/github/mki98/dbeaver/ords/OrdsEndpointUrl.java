package io.github.mki98.dbeaver.ords;

import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/** A user-supplied schema root; wallet and JDBC settings never determine the HTTP URL. */
final class OrdsEndpointUrl {
    private OrdsEndpointUrl() { }

    static URI defaultBase(String schemaPattern) {
        String cleaned = schemaPattern == null ? "" : schemaPattern.trim().replaceAll("^/+|/+$", "");
        if (cleaned.isEmpty()) {
            return URI.create("http://localhost:8080/ords/");
        }
        String encoded = URLEncoder.encode(cleaned, StandardCharsets.UTF_8).replace("+", "%20");
        return base("http://localhost:8080/ords/" + encoded + "/");
    }

    static String initialBaseUrl(String savedBase, String schemaPattern) {
        if (savedBase != null && !savedBase.isBlank()) {
            return savedBase.trim();
        }
        return defaultBase(schemaPattern).toASCIIString();
    }

    static URI base(String value) {
        try {
            URI uri = new URI(value.trim());
            if (!("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))
                    || uri.getHost() == null || uri.getRawUserInfo() != null
                    || uri.getRawQuery() != null || uri.getRawFragment() != null) {
                throw new IllegalArgumentException("Enter an HTTP(S) ORDS URL with no credentials, query, or fragment.");
            }
            if (!uri.getPath().endsWith("/") || hasParentSegment(uri)) {
                throw new IllegalArgumentException("The ORDS schema base URL must end with /.");
            }
            return uri;
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException("Enter a valid ORDS schema base URL.", e);
        }
    }

    static URI endpoint(URI base, String modulePath, String templatePath) {
        String module = stripLeading(modulePath);
        String suffix = module + (module.endsWith("/") ? "" : "/") + stripLeading(templatePath);
        try {
            URI result = new URI(base.toASCIIString() + suffix);
            if (!base.getScheme().equalsIgnoreCase(result.getScheme())
                    || !base.getHost().equalsIgnoreCase(result.getHost())
                    || result.getRawUserInfo() != null || result.getRawFragment() != null
                    || hasParentSegment(result) || !result.getPath().startsWith(base.getPath())) {
                throw new IllegalArgumentException("The endpoint path must stay under the configured ORDS schema URL.");
            }
            return result;
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException("The module path or template is not a valid URL path.", e);
        }
    }

    static URI requestUrl(String value, URI base) {
        try {
            URI url = new URI(value.trim());
            if (!base.getScheme().equalsIgnoreCase(url.getScheme())
                    || !base.getHost().equalsIgnoreCase(url.getHost())
                    || base.getPort() != url.getPort() || url.getRawUserInfo() != null
                    || url.getRawFragment() != null || hasParentSegment(url)
                    || !url.getPath().startsWith(base.getPath())) {
                throw new IllegalArgumentException("Use a URL under the configured ORDS schema base.");
            }
            if (url.getRawPath().matches(".*:[A-Za-z_][A-Za-z0-9_]*.*")) {
                throw new IllegalArgumentException("Replace all :parameter path placeholders with actual values.");
            }
            return url;
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException("Enter a valid endpoint URL.", e);
        }
    }

    private static String stripLeading(String value) {
        return value.replaceFirst("^/+", "");
    }

    private static boolean hasParentSegment(URI uri) {
        for (String segment : uri.getPath().split("/")) if ("..".equals(segment)) return true;
        return false;
    }
}
