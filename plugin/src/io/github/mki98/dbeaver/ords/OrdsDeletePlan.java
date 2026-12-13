package io.github.mki98.dbeaver.ords;

import java.util.List;

/** Immutable database read-back used for confirmation and the final stale-target check. */
record OrdsDeletePlan(Kind kind, long id, String moduleName, String templatePattern,
                      String method, List<String> rows) {
    enum Kind { MODULE, TEMPLATE, HANDLER }

    OrdsDeletePlan {
        rows = List.copyOf(rows);
    }

    String confirmationText() {
        return "Delete the following ORDS resources?\n\n"
                + rows.stream().filter(row -> kind == Kind.MODULE
                                || kind == Kind.TEMPLATE && !row.startsWith("Module:")
                                || kind == Kind.HANDLER && (row.startsWith("    Handler:")
                                        || row.startsWith("      Parameter:")))
                        .map(row -> row.substring(0, row.indexOf("\t[")))
                        .collect(java.util.stream.Collectors.joining("\n"))
                + "\n\nThis cannot be undone.";
    }
}
