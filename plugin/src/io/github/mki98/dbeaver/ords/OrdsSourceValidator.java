package io.github.mki98.dbeaver.ords;

import java.io.StringReader;
import java.sql.CallableStatement;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Deque;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jkiss.dbeaver.Log;

/** Validates handler source before ORDS persists it and provides inline editor diagnostics. */
final class OrdsSourceValidator {
    private static final Log log = Log.getLog(OrdsSourceValidator.class);
    private static final Pattern LINE_COL_PATTERN =
            Pattern.compile("(?i)\\bline\\s+(\\d+)\\s*,\\s*column\\s+(\\d+)\\b");

    record ValidationDiagnostic(String message, int offset, int length, int line, int column) { }

    private OrdsSourceValidator() { }

    static void validate(Connection connection, String sourceType, String source,
                         List<OrdsParameterInput> parameters) throws SQLException {
        String keyword = firstKeyword(source);
        boolean plsql = "plsql/block".equals(sourceType);
        if (plsql ? !("BEGIN".equals(keyword) || "DECLARE".equals(keyword))
                : !("SELECT".equals(keyword) || "WITH".equals(keyword))) {
            throw new SQLException(plsql ? "PL/SQL handler source must begin with BEGIN or DECLARE."
                    : "SQL handler source must begin with SELECT or WITH.");
        }
        checkNumericAssignments(source, parameters);
        String parseText = plsql ? source : stripQueryTerminator(source);
        // PARSE + DESCRIBE_COLUMNS3 (for queries) checks syntax and semantic expressions without executing.
        // Restricting the leading verb above prevents a DDL source from executing at parse time.
        String callText = parseCallSql(plsql, false);
        try (CallableStatement call = connection.prepareCall(callText)) {
            call.setCharacterStream(1, new StringReader(parseText), parseText.length());
            call.execute();
        }
    }

    static List<ValidationDiagnostic> diagnose(Connection connection, String sourceType, String source,
                                               List<OrdsParameterInput> parameters) {
        if (source == null || source.isBlank()) {
            return List.of();
        }
        List<ValidationDiagnostic> local = diagnoseLocal(sourceType, source, parameters);
        if (!local.isEmpty() || connection == null) {
            return local;
        }
        boolean plsql = "plsql/block".equals(sourceType);
        String parseText = plsql ? source : stripQueryTerminator(source);
        if (parseText.isBlank()) {
            return List.of();
        }
        String callText = parseCallSql(plsql, true);
        try (CallableStatement call = connection.prepareCall(callText)) {
            call.setCharacterStream(1, new StringReader(parseText), parseText.length());
            call.registerOutParameter(2, Types.INTEGER);
            call.registerOutParameter(3, Types.VARCHAR);
            call.execute();
            int pos = call.getInt(2);
            String msg = call.getString(3);
            if (msg == null || msg.isBlank()) {
                return List.of();
            }
            return List.of(diagnosticFromOracleError(source, pos, msg));
        } catch (SQLException e) {
            log.warn("Live ORDS SQL validation failed: " + e.getMessage(), e);
            return List.of();
        }
    }

    private static String parseCallSql(boolean plsql, boolean diagnostic) {
        String decls = plsql
                ? "declare c integer;"
                : "declare c integer; cnt integer; cols dbms_sql.desc_tab3;";
        String parseAndDescribe = plsql
                ? "dbms_sql.parse(c, ?, dbms_sql.native);"
                : "dbms_sql.parse(c, ?, dbms_sql.native); dbms_sql.describe_columns3(c, cnt, cols);";
        if (!diagnostic) {
            return decls + " begin c := dbms_sql.open_cursor; begin " + parseAndDescribe
                    + " exception when others then if dbms_sql.is_open(c) then dbms_sql.close_cursor(c); end if; raise; end; "
                    + "dbms_sql.close_cursor(c); end;";
        }
        return decls + " pos integer := -1; msg varchar2(4000); begin c := dbms_sql.open_cursor; begin "
                + parseAndDescribe + " dbms_sql.close_cursor(c); pos := 0; msg := null; "
                + "exception when others then pos := dbms_sql.last_error_position; msg := sqlerrm; "
                + "if dbms_sql.is_open(c) then dbms_sql.close_cursor(c); end if; end; "
                + "? := pos; ? := msg; end;";
    }

    static List<ValidationDiagnostic> diagnoseLocal(String sourceType, String source,
                                                    List<OrdsParameterInput> parameters) {
        if (source == null || source.isBlank()) {
            return List.of();
        }
        List<Token> tokens = new ArrayList<>();
        ValidationDiagnostic lexicalError = scanTokens(source, tokens);
        if (lexicalError != null) {
            return List.of(lexicalError);
        }
        boolean plsql = "plsql/block".equals(sourceType);
        Token first = firstWordToken(tokens);
        String keyword = first == null ? "" : first.text().toUpperCase(Locale.ROOT);
        if (plsql ? !("BEGIN".equals(keyword) || "DECLARE".equals(keyword))
                : !("SELECT".equals(keyword) || "WITH".equals(keyword))) {
            int offset = first != null ? first.offset() : firstNonWhitespace(source);
            int length = first != null ? Math.max(1, first.length()) : 1;
            return List.of(diagnosticAt(
                    plsql ? "PL/SQL handler source must begin with BEGIN or DECLARE."
                            : "SQL handler source must begin with SELECT or WITH.",
                    source, offset, length));
        }
        if (parameters != null) {
            for (OrdsParameterInput parameter : parameters) {
                if (!("INT".equals(parameter.paramType()) || "LONG".equals(parameter.paramType())
                        || "DOUBLE".equals(parameter.paramType()))) continue;
                String bind = parameter.bindName() == null ? parameter.name() : parameter.bindName();
                for (int i = 0; i + 2 < tokens.size(); i++) {
                    if (!tokens.get(i).quoted() && bind.equalsIgnoreCase(tokens.get(i).text())
                            && ":=".equals(tokens.get(i + 1).text()) && tokens.get(i + 2).quoted()) {
                        Token bad = tokens.get(i + 2);
                        return List.of(diagnosticAt(
                                "Numeric parameter " + parameter.name()
                                        + " is assigned a quoted value. Use a numeric expression.",
                                source, bad.offset(), bad.length()));
                    }
                }
            }
        }
        return List.of();
    }

    static ValidationDiagnostic diagnosticFromOracleError(String source, int errorPos, String message) {
        String cleanMsg = message == null ? "SQL syntax error" : message.strip();
        Matcher lineCol = LINE_COL_PATTERN.matcher(cleanMsg);
        int rawOffset;
        if (lineCol.find()) {
            int line = Integer.parseInt(lineCol.group(1));
            int col = Integer.parseInt(lineCol.group(2));
            rawOffset = lineColumnToOffset(source, line, col);
        } else if (errorPos >= 0) {
            rawOffset = Math.min(errorPos, source.length());
        } else {
            rawOffset = firstNonWhitespace(source);
        }
        int[] span = tokenSpanAt(source, rawOffset);
        return diagnosticAt(cleanMsg, source, span[0], span[1]);
    }

    static int lineColumnToOffset(String source, int line, int column) {
        if (source == null || source.isEmpty()) return 0;
        int targetLine = Math.max(1, line);
        int targetCol = Math.max(1, column);
        int currentLine = 1;
        int at = 0;
        int len = source.length();
        while (at < len && currentLine < targetLine) {
            if (source.charAt(at++) == '\n') {
                currentLine++;
            }
        }
        int lineStart = at;
        int lineEnd = source.indexOf('\n', lineStart);
        if (lineEnd < 0) lineEnd = len;
        return Math.min(lineStart + (targetCol - 1), lineEnd);
    }

    static int[] tokenSpanAt(String source, int rawOffset) {
        if (source == null || source.isEmpty()) return new int[] {0, 0};
        int len = source.length();
        int offset = Math.max(0, Math.min(rawOffset, len));
        if (offset == len) {
            int back = len - 1;
            while (back > 0 && Character.isWhitespace(source.charAt(back))) back--;
            offset = back;
        }
        while (offset < len && Character.isWhitespace(source.charAt(offset)) && source.charAt(offset) != '\n') {
            offset++;
        }
        if (offset >= len || source.charAt(offset) == '\n') {
            int lineStart = source.lastIndexOf('\n', Math.max(0, offset - 1)) + 1;
            int lineEnd = source.indexOf('\n', offset);
            if (lineEnd < 0) lineEnd = len;
            while (lineStart < lineEnd && Character.isWhitespace(source.charAt(lineStart))) lineStart++;
            while (lineEnd > lineStart && Character.isWhitespace(source.charAt(lineEnd - 1))) lineEnd--;
            if (lineEnd > lineStart) {
                return new int[] {lineStart, lineEnd - lineStart};
            }
            return new int[] {Math.max(0, offset - 1), Math.min(1, len)};
        }
        if (isWordChar(source.charAt(offset))) {
            int start = offset;
            while (start > 0 && isWordChar(source.charAt(start - 1))) start--;
            int end = offset + 1;
            while (end < len && isWordChar(source.charAt(end))) end++;
            return new int[] {start, end - start};
        }
        return new int[] {offset, 1};
    }

    private static ValidationDiagnostic diagnosticAt(String message, String source, int offset, int length) {
        int clampedOffset = Math.max(0, Math.min(offset, source.length()));
        int clampedLength = Math.max(0, Math.min(length, source.length() - clampedOffset));
        int line = 1;
        int lastNewline = -1;
        for (int i = 0; i < clampedOffset; i++) {
            if (source.charAt(i) == '\n') {
                line++;
                lastNewline = i;
            }
        }
        int column = clampedOffset - lastNewline;
        return new ValidationDiagnostic(message, clampedOffset, clampedLength, line, column);
    }

    private static boolean isWordChar(char ch) {
        return Character.isLetterOrDigit(ch) || ch == '_' || ch == '$' || ch == '#' || ch == ':';
    }

    private static int firstNonWhitespace(String source) {
        int at = 0;
        while (at < source.length() && Character.isWhitespace(source.charAt(at))) at++;
        return at;
    }

    private static Token firstWordToken(List<Token> tokens) {
        for (Token token : tokens) {
            if (!token.quoted() && !token.text().isEmpty() && Character.isLetter(token.text().charAt(0))) {
                return token;
            }
        }
        return null;
    }

    private record Token(String text, boolean quoted, int offset, int length) { }

    private static void checkNumericAssignments(String source, List<OrdsParameterInput> parameters)
            throws SQLException {
        List<Token> tokens = tokens(source);
        for (OrdsParameterInput parameter : parameters) {
            if (!("INT".equals(parameter.paramType()) || "LONG".equals(parameter.paramType())
                    || "DOUBLE".equals(parameter.paramType()))) continue;
            String bind = parameter.bindName() == null ? parameter.name() : parameter.bindName();
            for (int i = 0; i + 2 < tokens.size(); i++) {
                if (!tokens.get(i).quoted() && bind.equalsIgnoreCase(tokens.get(i).text())
                        && ":=".equals(tokens.get(i + 1).text()) && tokens.get(i + 2).quoted()) {
                    throw new SQLException("Numeric parameter " + parameter.name()
                            + " is assigned a quoted value. Use a numeric expression.");
                }
            }
        }
    }

    private static List<Token> tokens(String source) throws SQLException {
        List<Token> result = new ArrayList<>();
        ValidationDiagnostic diag = scanTokens(source, result, false);
        if (diag != null) {
            throw new SQLException(diag.message());
        }
        return result;
    }

    private static ValidationDiagnostic scanTokens(String source, List<Token> result) {
        return scanTokens(source, result, true);
    }

    private static ValidationDiagnostic scanTokens(String source, List<Token> result, boolean checkParens) {
        Deque<Integer> openParens = new ArrayDeque<>();
        int at = 0;
        while (at < source.length()) {
            char ch = source.charAt(at);
            if (Character.isWhitespace(ch)) { at++; continue; }
            if (source.startsWith("--", at)) {
                int end = source.indexOf('\n', at + 2);
                at = end < 0 ? source.length() : end + 1;
                continue;
            }
            if (source.startsWith("/*", at)) {
                int end = source.indexOf("*/", at + 2);
                if (end < 0) return diagnosticAt("Unclosed SQL comment in handler source.", source, at, 2);
                at = end + 2;
                continue;
            }
            if ((ch == 'q' || ch == 'Q') && at + 2 < source.length() && source.charAt(at + 1) == '\'') {
                char open = source.charAt(at + 2);
                char close = switch (open) {
                    case '[' -> ']';
                    case '(' -> ')';
                    case '{' -> '}';
                    case '<' -> '>';
                    default -> open;
                };
                int start = at;
                int i = at + 3;
                boolean closed = false;
                while (i + 1 < source.length()) {
                    if (source.charAt(i) == close && source.charAt(i + 1) == '\'') {
                        at = i + 2;
                        closed = true;
                        break;
                    }
                    i++;
                }
                if (!closed) return diagnosticAt("Unclosed quoted value in handler source.", source, start, 3);
                result.add(new Token(source.substring(start, at), true, start, at - start));
                continue;
            }
            if (ch == '\'' || ch == '"') {
                char quote = ch;
                int start = at++;
                boolean closed = false;
                while (at < source.length()) {
                    if (source.charAt(at++) == quote) {
                        if (at < source.length() && source.charAt(at) == quote) at++;
                        else { closed = true; break; }
                    }
                }
                if (!closed) return diagnosticAt("Unclosed quoted value in handler source.", source, start, 1);
                result.add(new Token(source.substring(start, at), true, start, at - start));
                continue;
            }
            if (Character.isLetter(ch) || ch == '_') {
                int start = at++;
                while (at < source.length() && (Character.isLetterOrDigit(source.charAt(at))
                        || source.charAt(at) == '_' || source.charAt(at) == '$' || source.charAt(at) == '#')) at++;
                result.add(new Token(source.substring(start, at), false, start, at - start));
                continue;
            }
            if (source.startsWith(":=", at)) {
                result.add(new Token(":=", false, at, 2));
                at += 2;
                continue;
            }
            if (checkParens) {
                if (ch == '(') {
                    openParens.push(at);
                } else if (ch == ')') {
                    if (openParens.isEmpty()) {
                        return diagnosticAt("Unmatched closing parenthesis ')'.", source, at, 1);
                    }
                    openParens.pop();
                }
            }
            result.add(new Token(String.valueOf(ch), false, at, 1));
            at++;
        }
        if (checkParens && !openParens.isEmpty()) {
            int unclosed = openParens.peek();
            return diagnosticAt("Unclosed parenthesis '('.", source, unclosed, 1);
        }
        return null;
    }

    private static String stripQueryTerminator(String source) {
        String trimmed = source.stripTrailing();
        return trimmed.endsWith(";") ? trimmed.substring(0, trimmed.length() - 1) : trimmed;
    }

    private static String firstKeyword(String source) throws SQLException {
        int at = 0;
        while (at < source.length()) {
            while (at < source.length() && Character.isWhitespace(source.charAt(at))) at++;
            if (source.startsWith("--", at)) {
                int end = source.indexOf('\n', at + 2);
                at = end < 0 ? source.length() : end + 1;
            } else if (source.startsWith("/*", at)) {
                int end = source.indexOf("*/", at + 2);
                if (end < 0) throw new SQLException("Unclosed SQL comment in handler source.");
                at = end + 2;
            } else break;
        }
        int end = at;
        while (end < source.length() && Character.isLetter(source.charAt(end))) end++;
        return source.substring(at, end).toUpperCase(Locale.ROOT);
    }
}
