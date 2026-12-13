package io.github.mki98.dbeaver.ords;

public final class OrdsTemplateInputTest {
    public static void main(String[] args) {
        OrdsTemplateInput valid = OrdsTemplateInput.parse(" items/:id? ", "9", "QUERY", "select 1 from dual", " note ");
        check("items/:id?".equals(valid.pattern()), "Pattern should be trimmed");
        check(valid.priority() == 9, "Priority should be parsed");
        check("select 1 from dual".equals(valid.etagQuery()), "ETag query should be retained");
        check("note".equals(valid.comments()), "Comments should be trimmed");
        check(OrdsTemplateInput.parse("items/", "0", "HASH", "", "").etagQuery() == null,
                "Absent ETag query should be null");
        invalid("", "0", "HASH", "", "");
        invalid("item name/", "0", "HASH", "", "");
        invalid("items/", "-1", "HASH", "", "");
        invalid("items/", "10", "HASH", "", "");
        invalid("items/", "a", "HASH", "", "");
        invalid("items/", "0", "QUERY", "", "");
        invalid("items/", "0", "NONE", "select 1 from dual", "");
        System.out.println("ORDS template input validation passed");
    }

    private static void invalid(String pattern, String priority, String etagType, String query, String comments) {
        try {
            OrdsTemplateInput.parse(pattern, priority, etagType, query, comments);
            throw new AssertionError("Expected invalid input");
        } catch (IllegalArgumentException expected) {
            // Expected validation failure.
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
