package io.github.mki98.dbeaver.ords;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Pure SQL/PLSQL statement splitting, :bind extraction, and bind planning for the Handler worksheet. */
final class OrdsWorksheetSql {
    private static final Pattern PATH_PLACEHOLDER = Pattern.compile(":([A-Za-z_][A-Za-z0-9_]*)");

    record StatementSpan(String sql, int startOffset, int endOffset, boolean plsql) { }

    record BindSpec(String name, String direction, String type, String value, boolean isNull) { }

    record RewrittenSql(String sql, List<String> positionalBindNames) { }

    enum TransactionCommand { NONE, COMMIT, ROLLBACK }

    private OrdsWorksheetSql() { }

    static List<StatementSpan> splitStatements(String script) {
        List<StatementSpan> result = new ArrayList<>();
        if (script == null || script.isEmpty()) return result;

        int len = script.length();
        int stmtStart = -1;
        boolean plsql = false;
        boolean headScanned = false;
        List<String> headWords = new ArrayList<>(4);
        int at = 0;

        while (at < len) {
            // Check if current position is at start of a line containing only "/"
            if (isLineStart(script, at)) {
                int slashEnd = matchSlashLine(script, at);
                if (slashEnd >= 0) {
                    if (stmtStart >= 0) {
                        addSpan(result, script, stmtStart, at, plsql);
                    }
                    stmtStart = -1;
                    plsql = false;
                    headScanned = false;
                    headWords.clear();
                    at = slashEnd;
                    continue;
                }
            }

            char ch = script.charAt(at);
            if (Character.isWhitespace(ch)) {
                at++;
                continue;
            }
            if (script.startsWith("--", at)) {
                int nl = script.indexOf('\n', at + 2);
                at = nl < 0 ? len : nl + 1;
                continue;
            }
            if (script.startsWith("/*", at)) {
                int end = script.indexOf("*/", at + 2);
                at = end < 0 ? len : end + 2;
                continue;
            }

            if (stmtStart < 0) {
                stmtStart = at;
                headScanned = false;
                headWords.clear();
                plsql = false;
            }

            // Oracle q-quote string literal: q'[...]' or Q'!...!'
            int qEnd = matchQQuote(script, at);
            if (qEnd > at) {
                at = qEnd;
                headScanned = true;
                continue;
            }
            if (ch == '\'' || ch == '"') {
                at = skipQuoted(script, at, ch);
                headScanned = true;
                continue;
            }

            if (ch == ';') {
                if (!plsql) {
                    addSpan(result, script, stmtStart, at, false);
                    stmtStart = -1;
                    headScanned = false;
                    headWords.clear();
                    at++;
                    continue;
                }
                at++;
                continue;
            }

            if (isIdentStart(ch)) {
                int end = at + 1;
                while (end < len && isIdentPart(script.charAt(end))) end++;
                if (!headScanned) {
                    String word = script.substring(at, end).toUpperCase(Locale.ROOT);
                    headWords.add(word);
                    if (isPlsqlHead(headWords)) {
                        plsql = true;
                        headScanned = true;
                    } else if (headWords.size() >= 5 || !isPotentialPlsqlPrefix(headWords)) {
                        headScanned = true;
                    }
                }
                at = end;
                continue;
            }

            if (!headScanned && ch != '(') {
                headScanned = true;
            }
            at++;
        }

        if (stmtStart >= 0) {
            addSpan(result, script, stmtStart, len, plsql);
        }
        return result;
    }

    static StatementSpan statementAtCaret(String script, int caretOffset) {
        List<StatementSpan> spans = splitStatements(script);
        if (spans.isEmpty()) return null;
        int clamped = Math.max(0, Math.min(caretOffset, script == null ? 0 : script.length()));
        for (StatementSpan span : spans) {
            if (clamped >= span.startOffset() && clamped <= span.endOffset()) {
                return span;
            }
        }
        StatementSpan candidate = spans.get(0);
        for (StatementSpan span : spans) {
            if (span.startOffset() <= clamped) {
                candidate = span;
            } else {
                break;
            }
        }
        return candidate;
    }

    static List<String> extractBinds(String sql) {
        RewrittenSql rewritten = rewriteNamedBinds(sql);
        Map<String, String> unique = new LinkedHashMap<>();
        for (String name : rewritten.positionalBindNames()) {
            unique.putIfAbsent(name.toUpperCase(Locale.ROOT), name);
        }
        return List.copyOf(unique.values());
    }

    static RewrittenSql rewriteNamedBinds(String sql) {
        if (sql == null || sql.isEmpty()) return new RewrittenSql("", List.of());
        StringBuilder out = new StringBuilder(sql.length());
        List<String> binds = new ArrayList<>();
        int len = sql.length();
        int at = 0;

        while (at < len) {
            char ch = sql.charAt(at);
            if (sql.startsWith("--", at)) {
                int nl = sql.indexOf('\n', at + 2);
                int end = nl < 0 ? len : nl + 1;
                out.append(sql, at, end);
                at = end;
                continue;
            }
            if (sql.startsWith("/*", at)) {
                int end = sql.indexOf("*/", at + 2);
                int stop = end < 0 ? len : end + 2;
                out.append(sql, at, stop);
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
            if (sql.startsWith(":=", at) || sql.startsWith("::", at)) {
                out.append(sql, at, at + 2);
                at += 2;
                continue;
            }
            if (ch == ':' && at + 1 < len && isBindStart(sql.charAt(at + 1))
                    && (at == 0 || !isIdentPart(sql.charAt(at - 1)))) {
                int end = at + 2;
                while (end < len && isIdentPart(sql.charAt(end))) end++;
                String bindName = sql.substring(at + 1, end);
                binds.add(bindName);
                out.append('?');
                at = end;
                continue;
            }
            out.append(ch);
            at++;
        }
        return new RewrittenSql(out.toString(), List.copyOf(binds));
    }

    static List<BindSpec> buildBindPlan(List<String> detectedBinds, List<OrdsParameterInput> handlerParams,
                                        Map<String, BindSpec> previousValues) {
        Map<String, OrdsParameterInput> byBind = new LinkedHashMap<>();
        if (handlerParams != null) {
            for (OrdsParameterInput p : handlerParams) {
                String effective = p.bindName() != null && !p.bindName().isBlank() ? p.bindName() : p.name();
                if (effective != null && !effective.isBlank()) {
                    byBind.putIfAbsent(effective.toUpperCase(Locale.ROOT), p);
                }
            }
        }
        List<BindSpec> plan = new ArrayList<>(detectedBinds.size());
        for (String name : detectedBinds) {
            String key = name.toUpperCase(Locale.ROOT);
            OrdsParameterInput defined = byBind.get(key);
            BindSpec prev = previousValues == null ? null : previousValues.get(key);
            String direction = defined != null ? defined.accessMethod()
                    : (prev != null ? prev.direction() : "IN");
            String type = defined != null ? defined.paramType()
                    : (prev != null ? prev.type() : "STRING");
            String value = prev != null ? prev.value() : "";
            boolean isNull = prev != null && prev.isNull();
            plan.add(new BindSpec(name, direction, type, value, isNull));
        }
        return plan;
    }

    static TransactionCommand transactionCommand(String sql) {
        List<String> words = firstWords(sql, 3);
        if (words.isEmpty()) return TransactionCommand.NONE;
        if ("COMMIT".equals(words.get(0)) && (words.size() == 1 || (words.size() == 2 && "WORK".equals(words.get(1))))) {
            return TransactionCommand.COMMIT;
        }
        if ("ROLLBACK".equals(words.get(0)) && (words.size() == 1 || (words.size() == 2 && "WORK".equals(words.get(1))))) {
            return TransactionCommand.ROLLBACK;
        }
        return TransactionCommand.NONE;
    }

    static boolean isImplicitCommitDdl(String sql) {
        List<String> words = firstWords(sql, 1);
        if (words.isEmpty()) return false;
        return switch (words.get(0)) {
            case "CREATE", "ALTER", "DROP", "TRUNCATE", "GRANT", "REVOKE", "RENAME", "COMMENT", "ANALYZE",
                    "AUDIT", "NOAUDIT" -> true;
            default -> false;
        };
    }

    static boolean isDmlOrPlsql(String sql) {
        List<String> words = firstWords(sql, 1);
        if (words.isEmpty()) return false;
        return switch (words.get(0)) {
            case "INSERT", "UPDATE", "DELETE", "MERGE", "BEGIN", "DECLARE", "CALL" -> true;
            default -> false;
        };
    }

    static List<String> extractPathPlaceholders(String templatePath) {
        if (templatePath == null || templatePath.isEmpty()) return List.of();
        Set<String> names = new LinkedHashSet<>();
        Matcher matcher = PATH_PLACEHOLDER.matcher(templatePath);
        while (matcher.find()) {
            names.add(matcher.group(1));
        }
        return List.copyOf(names);
    }

    private static void addSpan(List<StatementSpan> result, String script, int start, int end, boolean plsql) {
        int s = trimLeading(script, start, end);
        int e = trimTrailing(script, s, end);
        if (e <= s) return;
        String text = script.substring(s, e);
        if (!hasCodeContent(text)) return;
        result.add(new StatementSpan(text, s, e, plsql));
    }

    private static boolean hasCodeContent(String text) {
        int at = 0;
        int len = text.length();
        while (at < len) {
            char ch = text.charAt(at);
            if (Character.isWhitespace(ch)) { at++; continue; }
            if (text.startsWith("--", at)) {
                int nl = text.indexOf('\n', at + 2);
                at = nl < 0 ? len : nl + 1;
                continue;
            }
            if (text.startsWith("/*", at)) {
                int end = text.indexOf("*/", at + 2);
                at = end < 0 ? len : end + 2;
                continue;
            }
            return true;
        }
        return false;
    }

    private static int trimLeading(String s, int start, int end) {
        while (start < end && Character.isWhitespace(s.charAt(start))) start++;
        return start;
    }

    private static int trimTrailing(String s, int start, int end) {
        while (end > start && Character.isWhitespace(s.charAt(end - 1))) end--;
        return end;
    }

    private static boolean isLineStart(String s, int at) {
        return at == 0 || s.charAt(at - 1) == '\n';
    }

    private static int matchSlashLine(String s, int lineStart) {
        int len = s.length();
        int i = lineStart;
        while (i < len && (s.charAt(i) == ' ' || s.charAt(i) == '\t')) i++;
        if (i >= len || s.charAt(i) != '/') return -1;
        i++;
        while (i < len && (s.charAt(i) == ' ' || s.charAt(i) == '\t' || s.charAt(i) == '\r')) i++;
        if (i == len) return len;
        if (s.charAt(i) == '\n') return i + 1;
        return -1;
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

    private static boolean isPlsqlHead(List<String> words) {
        if (words.isEmpty()) return false;
        String first = words.get(0);
        if ("BEGIN".equals(first) || "DECLARE".equals(first)) return true;
        if ("CREATE".equals(first)) {
            int idx = 1;
            if (idx + 1 < words.size() && "OR".equals(words.get(idx)) && "REPLACE".equals(words.get(idx + 1))) {
                idx += 2;
            }
            if (idx < words.size() && ("EDITIONABLE".equals(words.get(idx)) || "NONEDITIONABLE".equals(words.get(idx)))) {
                idx++;
            }
            if (idx < words.size()) {
                return switch (words.get(idx)) {
                    case "PROCEDURE", "FUNCTION", "PACKAGE", "TRIGGER", "TYPE" -> true;
                    default -> false;
                };
            }
        }
        return false;
    }

    private static boolean isPotentialPlsqlPrefix(List<String> words) {
        if (words.isEmpty()) return false;
        if (!"CREATE".equals(words.get(0))) return false;
        if (words.size() == 1) return true;
        String second = words.get(1);
        if ("OR".equals(second) || "EDITIONABLE".equals(second) || "NONEDITIONABLE".equals(second)) return true;
        if (words.size() >= 3 && "OR".equals(words.get(1)) && "REPLACE".equals(words.get(2))) return true;
        return false;
    }

    private static List<String> firstWords(String sql, int limit) {
        List<String> words = new ArrayList<>(limit);
        if (sql == null) return words;
        int len = sql.length();
        int at = 0;
        while (at < len && words.size() < limit) {
            char ch = sql.charAt(at);
            if (Character.isWhitespace(ch)) { at++; continue; }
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
            if (!isIdentStart(ch)) break;
            int end = at + 1;
            while (end < len && isIdentPart(sql.charAt(end))) end++;
            words.add(sql.substring(at, end).toUpperCase(Locale.ROOT));
            at = end;
        }
        return words;
    }

    private static boolean isIdentStart(char ch) {
        return Character.isLetter(ch) || ch == '_';
    }

    private static boolean isBindStart(char ch) {
        return Character.isLetter(ch) || ch == '_';
    }

    private static boolean isIdentPart(char ch) {
        return Character.isLetterOrDigit(ch) || ch == '_' || ch == '$' || ch == '#';
    }
}
