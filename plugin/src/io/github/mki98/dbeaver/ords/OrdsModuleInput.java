package io.github.mki98.dbeaver.ords;

record OrdsModuleInput(String name, String basePath, int itemsPerPage, String status, String comments) {
    static OrdsModuleInput parse(String name, String basePath, String itemsPerPage, String status, String comments) {
        String moduleName = name.trim();
        String path = basePath.trim();
        if (moduleName.isEmpty()) {
            throw new IllegalArgumentException("Enter a module name.");
        }
        if (path.isEmpty()) {
            throw new IllegalArgumentException("Enter a base path.");
        }
        if (path.chars().anyMatch(Character::isWhitespace)) {
            throw new IllegalArgumentException("The base path cannot contain whitespace.");
        }
        int pageSize;
        try {
            pageSize = Integer.parseInt(itemsPerPage.trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Items per page must be a positive whole number.");
        }
        if (pageSize <= 0) {
            throw new IllegalArgumentException("Items per page must be a positive whole number.");
        }
        if (!"PUBLISHED".equals(status) && !"NOT_PUBLISHED".equals(status)) {
            throw new IllegalArgumentException("Choose a publication status.");
        }
        return new OrdsModuleInput(moduleName, path, pageSize, status,
                comments.isBlank() ? null : comments.trim());
    }
}
