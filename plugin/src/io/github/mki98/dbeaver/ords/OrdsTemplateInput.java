package io.github.mki98.dbeaver.ords;

record OrdsTemplateInput(String pattern, int priority, String etagType, String etagQuery, String comments) {
    static OrdsTemplateInput parse(String pattern, String priority, String etagType,
                                   String etagQuery, String comments) {
        String uriPattern = pattern.trim();
        if (uriPattern.isEmpty()) {
            throw new IllegalArgumentException("Enter a URI pattern.");
        }
        if (uriPattern.chars().anyMatch(Character::isWhitespace)) {
            throw new IllegalArgumentException("The URI pattern cannot contain whitespace.");
        }
        int parsedPriority;
        try {
            parsedPriority = Integer.parseInt(priority.trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Priority must be a whole number from 0 to 9.");
        }
        if (parsedPriority < 0 || parsedPriority > 9) {
            throw new IllegalArgumentException("Priority must be a whole number from 0 to 9.");
        }
        if (!"HASH".equals(etagType) && !"QUERY".equals(etagType) && !"NONE".equals(etagType)) {
            throw new IllegalArgumentException("Choose an ETag type.");
        }
        String query = etagQuery.trim();
        if ("QUERY".equals(etagType) && query.isEmpty()) {
            throw new IllegalArgumentException("Enter the ETag query for QUERY type.");
        }
        if (!"QUERY".equals(etagType) && !query.isEmpty()) {
            throw new IllegalArgumentException("An ETag query is only used with QUERY type.");
        }
        return new OrdsTemplateInput(uriPattern, parsedPriority, etagType,
                query.isEmpty() ? null : query, comments.isBlank() ? null : comments.trim());
    }
}
