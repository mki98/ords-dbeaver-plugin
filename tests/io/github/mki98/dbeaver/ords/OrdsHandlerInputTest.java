package io.github.mki98.dbeaver.ords;

import java.util.List;

public final class OrdsHandlerInputTest {
    public static void main(String[] args) {
        String source = "select 'a;''b' as value\nfrom dual\nwhere :id = 1";
        OrdsHandlerInput get = OrdsHandlerInput.parse("GET", "json/collection", source,
                "25", "", "", List.of(OrdsParameterInput.parse("id", "id", "URI", "INT", "IN", "")));
        check(source.equals(get.source()), "Multiline source changed");
        check(get.itemsPerPage() == 25, "Pagination changed");
        check(get.parameters().size() == 1, "Parameter missing");
        OrdsHandlerInput post = OrdsHandlerInput.parse("POST", "plsql/block", "begin :out := 'x'; end;",
                "", "application/json", "", List.of(OrdsParameterInput.parse("out", "out", "RESPONSE", "STRING", "OUT", "")));
        check(post.itemsPerPage() == null, "NULL page size changed");
        reject(() -> OrdsHandlerInput.parse("GET", "plsql/block", source, "", "", "", List.of()));
        reject(() -> OrdsHandlerInput.parse("POST", "plsql/block", source, "1", "", "", List.of()));
        reject(() -> OrdsHandlerInput.parse("GET", "json/item", source, "", "", "", List.of(
                OrdsParameterInput.parse("a", "same", "HEADER", "STRING", "IN", ""),
                OrdsParameterInput.parse("b", "same", "HEADER", "STRING", "IN", ""))));
        reject(() -> OrdsParameterInput.parse("x", ":bad", "URI", "STRING", "IN", ""));
        System.out.println("ORDS handler input validation passed");
    }

    private static void reject(Runnable operation) {
        try { operation.run(); } catch (IllegalArgumentException expected) { return; }
        throw new AssertionError("Expected validation failure");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
