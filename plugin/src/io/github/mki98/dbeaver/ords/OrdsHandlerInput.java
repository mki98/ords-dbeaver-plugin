package io.github.mki98.dbeaver.ords;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

record OrdsHandlerInput(String method, String sourceType, String source, Integer itemsPerPage,
                        String mimesAllowed, String comments, List<OrdsParameterInput> parameters) {
    static OrdsHandlerInput parse(String method, String sourceType, String source, String itemsPerPage,
                                  String mimesAllowed, String comments, List<OrdsParameterInput> parameters) {
        if (!oneOf(method, "GET", "POST", "PUT", "DELETE")) {
            throw new IllegalArgumentException("Choose an HTTP method.");
        }
        if (!oneOf(sourceType, "json/collection", "json/item", "resource/lob", "plsql/block",
                "json/query", "csv/query", "json/query;type=single", "json/query;type=feed")) {
            throw new IllegalArgumentException("Choose a source type.");
        }
        if (("GET".equals(method) && "plsql/block".equals(sourceType))
                || (!"GET".equals(method) && !"plsql/block".equals(sourceType))) {
            throw new IllegalArgumentException("PL/SQL blocks require POST, PUT, or DELETE; queries require GET.");
        }
        if (source.isBlank()) {
            throw new IllegalArgumentException("Enter SQL or PL/SQL source.");
        }
        Integer pageSize = null;
        if (!itemsPerPage.isBlank()) {
            try {
                pageSize = Integer.valueOf(itemsPerPage.trim());
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("Items per page must be a nonnegative whole number.");
            }
            if (pageSize < 0) {
                throw new IllegalArgumentException("Items per page must be a nonnegative whole number.");
            }
        }
        if (!"GET".equals(method) && pageSize != null) {
            throw new IllegalArgumentException("Pagination applies only to GET handlers.");
        }
        if (!oneOf(method, "POST", "PUT") && !mimesAllowed.isBlank()) {
            throw new IllegalArgumentException("Allowed MIME types apply only to POST and PUT.");
        }
        Set<String> names = new HashSet<>();
        Set<String> binds = new HashSet<>();
        for (OrdsParameterInput parameter : parameters) {
            if (!names.add(parameter.name().toUpperCase(java.util.Locale.ROOT))) {
                throw new IllegalArgumentException("Parameter names must be unique.");
            }
            if (parameter.bindName() != null && !binds.add(parameter.bindName().toUpperCase(java.util.Locale.ROOT))) {
                throw new IllegalArgumentException("Bind variable names must be unique.");
            }
        }
        return new OrdsHandlerInput(method, sourceType, source, pageSize,
                mimesAllowed.isBlank() ? null : mimesAllowed.trim(),
                comments.isBlank() ? null : comments, List.copyOf(parameters));
    }

    private static boolean oneOf(String value, String... allowed) {
        for (String item : allowed) {
            if (item.equals(value)) return true;
        }
        return false;
    }
}
