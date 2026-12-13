package io.github.mki98.dbeaver.ords;

record OrdsParameterInput(String name, String bindName, String sourceType, String paramType,
                          String accessMethod, String comments) {
    static OrdsParameterInput parse(String name, String bindName, String sourceType, String paramType,
                                    String accessMethod, String comments) {
        String trimmedName = name.trim();
        String trimmedBind = bindName.trim();
        if (trimmedName.isEmpty()) {
            throw new IllegalArgumentException("Enter a parameter name.");
        }
        if (!trimmedBind.isEmpty() && !trimmedBind.matches("[A-Za-z][A-Za-z0-9_$#]*")) {
            throw new IllegalArgumentException("Bind variable must be a SQL identifier without a colon.");
        }
        if (!oneOf(sourceType, "HEADER", "RESPONSE", "URI")) {
            throw new IllegalArgumentException("Choose a parameter source.");
        }
        if (!oneOf(paramType, "STRING", "INT", "DOUBLE", "BOOLEAN", "LONG", "TIMESTAMP", "RESULTSET")) {
            throw new IllegalArgumentException("Choose a parameter type.");
        }
        if (!oneOf(accessMethod, "IN", "OUT", "INOUT")) {
            throw new IllegalArgumentException("Choose a parameter access method.");
        }
        return new OrdsParameterInput(trimmedName, trimmedBind.isEmpty() ? null : trimmedBind,
                sourceType, paramType, accessMethod, comments.isBlank() ? null : comments);
    }

    private static boolean oneOf(String value, String... allowed) {
        for (String item : allowed) {
            if (item.equals(value)) return true;
        }
        return false;
    }
}
