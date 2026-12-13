package io.github.mki98.dbeaver.ords;

public final class OrdsModuleInputTest {
    public static void main(String[] args) {
        OrdsModuleInput input = OrdsModuleInput.parse("  demo.module  ", " /demo/ ", "25",
                "PUBLISHED", "  example  ");
        require("demo.module".equals(input.name()) && "/demo/".equals(input.basePath())
                && input.itemsPerPage() == 25 && "example".equals(input.comments()),
                "Valid fields should be normalized");
        reject("", "/demo/", "25", "PUBLISHED");
        reject("demo.module", "", "25", "PUBLISHED");
        reject("demo.module", "/de mo/", "25", "PUBLISHED");
        reject("demo.module", "/demo/", "0", "PUBLISHED");
        reject("demo.module", "/demo/", "not-a-number", "PUBLISHED");
        reject("demo.module", "/demo/", "25", "INVALID");
        System.out.println("ORDS module input validation passed");
    }

    private static void reject(String name, String path, String pageSize, String status) {
        try {
            OrdsModuleInput.parse(name, path, pageSize, status, "");
            throw new AssertionError("Invalid module input was accepted");
        } catch (IllegalArgumentException expected) {
            // Expected validation failure.
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
