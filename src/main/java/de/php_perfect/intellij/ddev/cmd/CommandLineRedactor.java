package de.php_perfect.intellij.ddev.cmd;

import com.intellij.execution.configurations.GeneralCommandLine;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Produces credential-safe summaries for command diagnostics and redacts recognizable secrets in error text. */
public final class CommandLineRedactor {
    private static final String REDACTED = "<redacted>";

    private static final Set<String> DDEV_ACTIONS = Set.of(
            "--version", "version", "describe", "exec", "start", "stop", "restart",
            "poweroff", "delete", "share", "config"
    );
    private static final Set<String> SENSITIVE_HEADERS = Set.of(
            "authorization", "proxy-authorization", "x-api-key", "api-key", "cookie", "x-auth-token"
    );
    private static final Set<String> AUTH_SCHEMES = Set.of("bearer", "basic", "token", "digest");
    private static final Set<String> AMBIGUOUS_COLON_KEYS = Set.of("key", "auth", "pass");
    private static final Set<String> SENSITIVE_KEY_SEGMENTS = Set.of(
            "password", "passwd", "pass", "passphrase", "pw", "pat", "secret", "token", "apikey", "key",
            "credential", "credentials", "authorization", "auth"
    );
    private static final List<String> SENSITIVE_KEY_SUFFIXES = List.of(
            "password", "passwd", "passphrase", "secret", "token", "apikey"
    );
    private static final Set<String> NON_SENSITIVE_PASS_SUFFIXES = Set.of(
            "bypass", "compass", "surpass", "trespass"
    );

    private record KeyToken(@NotNull String key, boolean quoted, int afterKey) {
    }

    private CommandLineRedactor() {
    }

    /** Diagnostic logs must not echo arbitrary arguments, executable paths, or nested scripts. */
    public static @NotNull String summary(@NotNull GeneralCommandLine commandLine) {
        final List<String> args = commandLine.getParametersList().getList();
        final boolean isDdev = "ddev".equals(baseCommandName(commandLine.getExePath()));
        final String operation = isDdev && !args.isEmpty() && DDEV_ACTIONS.contains(args.getFirst())
                ? "ddev " + args.getFirst() : "external command";
        return operation + " (argCount=" + args.size() + ")";
    }

    /** Redacts recognizable credentials (URL userinfo, auth headers/Bearer tokens, sensitive assignments/flags) in text. */
    public static @NotNull String redactText(@NotNull String text) {
        if (text.isEmpty()) {
            return text;
        }
        return redactKeyValuesAndFlags(redactUrlCredentials(text));
    }

    private static @NotNull String baseCommandName(@NotNull String path) {
        final int slash = Math.max(path.lastIndexOf('/'), path.lastIndexOf('\\'));
        final String name = (slash >= 0 ? path.substring(slash + 1) : path).toLowerCase(Locale.ROOT);
        return name.endsWith(".exe") ? name.substring(0, name.length() - 4) : name;
    }

    /**
     * Redacts userinfo credentials in any {@code scheme://...} URI (including passwords containing
     * {@code @} and token-only userinfo like {@code https://token@host}) in linear time.
     */
    static @NotNull String redactUrlCredentials(@NotNull String text) {
        final int firstScheme = text.indexOf("://");
        if (firstScheme < 0) {
            return text;
        }
        final StringBuilder result = new StringBuilder(text.length());
        int cursor = 0;
        int schemeSep = firstScheme;
        while (schemeSep >= 0) {
            final int authorityStart = schemeSep + 3;
            if (!hasValidSchemeBefore(text, schemeSep)) {
                result.append(text, cursor, authorityStart);
                cursor = authorityStart;
            } else {
                final int authorityEnd = findAuthorityEnd(text, authorityStart);
                final int atIndex = lastIndexOfInRange(text, '@', authorityStart, authorityEnd);
                if (atIndex > authorityStart) {
                    result.append(text, cursor, authorityStart).append(REDACTED);
                    result.append(text, atIndex, authorityEnd);
                } else {
                    result.append(text, cursor, authorityEnd);
                }
                cursor = authorityEnd;
            }
            schemeSep = text.indexOf("://", cursor);
        }
        result.append(text, cursor, text.length());
        return result.toString();
    }

    private static @NotNull String redactKeyValuesAndFlags(@NotNull String text) {
        final StringBuilder result = new StringBuilder(text.length());
        int i = 0;
        while (i < text.length()) {
            final int next = tryRedactAt(text, i, result);
            if (next > i) {
                i = next;
            } else {
                result.append(text.charAt(i));
                i++;
            }
        }
        return result.toString();
    }

    private static int tryRedactAt(@NotNull String text, int start, @NotNull StringBuilder out) {
        final KeyToken token = readKeyToken(text, start);
        if (token == null || token.afterKey() >= text.length()) {
            return start;
        }
        final char sep = text.charAt(token.afterKey());
        if (!token.quoted() && "bearer".equalsIgnoreCase(token.key()) && isHorizontalSpace(sep)) {
            return redactUnquotedSpan(text, start, skipHorizontalSpaces(text, token.afterKey()), out);
        }
        if (sep == ':' && !text.startsWith("://", token.afterKey())) {
            return redactColonValue(text, start, token, out);
        }
        if (sep == '=' && !token.quoted() && isSensitiveKey(token.key())) {
            return redactAssignedValue(text, start, token.afterKey() + 1, out);
        }
        if (!token.quoted() && token.key().startsWith("--") && isHorizontalSpace(sep) && isSensitiveKey(token.key())) {
            return redactFlagValue(text, start, token.afterKey(), out);
        }
        return start;
    }

    private static @Nullable KeyToken readKeyToken(@NotNull String text, int start) {
        if (!isTokenStart(text, start)) {
            return null;
        }
        final char first = text.charAt(start);
        final boolean quoted = first == '"' || first == '\'';
        final int keyStart = quoted ? start + 1 : start;
        final int keyEnd = scanKeyEnd(text, keyStart);
        if (keyEnd == keyStart) {
            return null;
        }
        if (quoted && (keyEnd >= text.length() || text.charAt(keyEnd) != first)) {
            return null;
        }
        return new KeyToken(text.substring(keyStart, keyEnd), quoted, quoted ? keyEnd + 1 : keyEnd);
    }

    private static int redactColonValue(@NotNull String text, int start, @NotNull KeyToken token, @NotNull StringBuilder out) {
        final String lowerKey = token.key().toLowerCase(Locale.ROOT);
        final int valueStart = skipHorizontalSpaces(text, token.afterKey() + 1);
        if (valueStart >= text.length()) {
            return start;
        }
        if ("cookie".equals(lowerKey)) {
            return redactSpan(text, start, valueStart, scanLineOrQuoteEnd(text, valueStart), out);
        }
        if (SENSITIVE_HEADERS.contains(lowerKey)) {
            final int tokenStart = skipAuthSchemePrefix(text, valueStart);
            return redactSpan(text, start, valueStart, scanValueEnd(text, tokenStart), out);
        }
        if (!isColonSensitiveKey(token, lowerKey)) {
            return start;
        }
        return redactAssignedValue(text, start, valueStart, out);
    }

    private static boolean isColonSensitiveKey(@NotNull KeyToken token, @NotNull String lowerKey) {
        if (!token.quoted() && AMBIGUOUS_COLON_KEYS.contains(lowerKey)) {
            return false;
        }
        return isSensitiveKey(token.key());
    }

    private static int redactUnquotedSpan(@NotNull String text, int start, int valueStart, @NotNull StringBuilder out) {
        return redactSpan(text, start, valueStart, scanUnquotedValueEnd(text, valueStart), out);
    }

    private static int redactSpan(@NotNull String text, int start, int valueStart, int valueEnd, @NotNull StringBuilder out) {
        if (valueEnd <= valueStart) {
            return start;
        }
        out.append(text, start, valueStart).append(REDACTED);
        return valueEnd;
    }

    private static int redactAssignedValue(@NotNull String text, int start, int valueStart, @NotNull StringBuilder out) {
        if (valueStart >= text.length()) {
            return start;
        }
        final char first = text.charAt(valueStart);
        if (first == '"' || first == '\'') {
            final int close = findClosingQuote(text, valueStart + 1, first);
            out.append(text, start, valueStart + 1).append(REDACTED);
            if (close < text.length()) {
                out.append(first);
                return close + 1;
            }
            return close;
        }
        return redactUnquotedSpan(text, start, valueStart, out);
    }

    private static int redactFlagValue(@NotNull String text, int start, int spacePos, @NotNull StringBuilder out) {
        final int valueStart = skipHorizontalSpaces(text, spacePos);
        if (valueStart >= text.length() || text.charAt(valueStart) == '-') {
            return start;
        }
        return redactAssignedValue(text, start, valueStart, out);
    }

    private static int skipAuthSchemePrefix(@NotNull String text, int start) {
        int end = start;
        while (end < text.length() && Character.isLetter(text.charAt(end))) {
            end++;
        }
        if (end > start && end < text.length() && isHorizontalSpace(text.charAt(end))
                && AUTH_SCHEMES.contains(text.substring(start, end).toLowerCase(Locale.ROOT))) {
            return skipHorizontalSpaces(text, end);
        }
        return start;
    }

    private static boolean isTokenStart(@NotNull String text, int index) {
        if (index == 0) {
            return true;
        }
        final char prev = text.charAt(index - 1);
        return !Character.isLetterOrDigit(prev) && prev != '_' && prev != '-';
    }

    private static int scanKeyEnd(@NotNull String text, int start) {
        int i = start;
        while (i < text.length()) {
            final char ch = text.charAt(i);
            if (!Character.isLetterOrDigit(ch) && ch != '-' && ch != '_' && ch != '.') {
                break;
            }
            i++;
        }
        return i;
    }

    private static int skipHorizontalSpaces(@NotNull String text, int start) {
        int i = start;
        while (i < text.length() && isHorizontalSpace(text.charAt(i))) {
            i++;
        }
        return i;
    }

    private static boolean isHorizontalSpace(char ch) {
        return ch == ' ' || ch == '\t';
    }

    private static int scanValueEnd(@NotNull String text, int start) {
        if (start < text.length() && (text.charAt(start) == '"' || text.charAt(start) == '\'')) {
            final int close = findClosingQuote(text, start + 1, text.charAt(start));
            return close < text.length() ? close + 1 : close;
        }
        return scanUnquotedValueEnd(text, start);
    }

    private static int scanUnquotedValueEnd(@NotNull String text, int start) {
        int i = start;
        while (i < text.length()) {
            final char ch = text.charAt(i);
            if (Character.isWhitespace(ch) || ch == '&' || ch == ',' || ch == ';'
                    || ch == ')' || ch == ']' || ch == '}' || ch == '"' || ch == '\'') {
                break;
            }
            i++;
        }
        return i;
    }

    private static int scanLineOrQuoteEnd(@NotNull String text, int start) {
        int i = start;
        while (i < text.length()) {
            final char ch = text.charAt(i);
            if (ch == '\r' || ch == '\n' || ch == '"' || ch == '\'') {
                break;
            }
            i++;
        }
        return i;
    }

    private static int findClosingQuote(@NotNull String text, int start, char quote) {
        int i = start;
        while (i < text.length()) {
            final char ch = text.charAt(i);
            if (ch == '\\' && i + 1 < text.length()) {
                i += 2;
            } else if (ch == quote || ch == '\r' || ch == '\n') {
                return i;
            } else {
                i++;
            }
        }
        return text.length();
    }

    private static boolean isSensitiveKey(@NotNull String rawKey) {
        String normalized = rawKey.toLowerCase(Locale.ROOT);
        while (normalized.startsWith("-")) {
            normalized = normalized.substring(1);
        }
        if ("provider-args".equals(normalized) || normalized.isEmpty()) {
            return "provider-args".equals(normalized);
        }
        final List<String> segments = splitKeySegments(normalized);
        if (segments.isEmpty()) {
            return false;
        }
        return hasSensitiveSegment(segments, rawKey.startsWith("-")) || hasSensitiveSuffix(normalized);
    }

    private static @NotNull List<String> splitKeySegments(@NotNull String normalized) {
        final List<String> segments = new ArrayList<>();
        int start = -1;
        for (int i = 0; i < normalized.length(); i++) {
            if (Character.isLetterOrDigit(normalized.charAt(i))) {
                if (start < 0) {
                    start = i;
                }
            } else if (start >= 0) {
                segments.add(normalized.substring(start, i));
                start = -1;
            }
        }
        if (start >= 0) {
            segments.add(normalized.substring(start));
        }
        return segments;
    }

    private static boolean hasSensitiveSegment(@NotNull List<String> segments, boolean isOption) {
        for (String segment : segments) {
            if (SENSITIVE_KEY_SEGMENTS.contains(segment)
                    || ("pwd".equals(segment) && (isOption || segments.size() > 1))) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasSensitiveSuffix(@NotNull String normalized) {
        for (String suffix : SENSITIVE_KEY_SUFFIXES) {
            if (normalized.endsWith(suffix)) {
                return true;
            }
        }
        return normalized.endsWith("pass") && !NON_SENSITIVE_PASS_SUFFIXES.contains(normalized);
    }

    private static boolean hasValidSchemeBefore(@NotNull String text, int schemeEnd) {
        int start = schemeEnd;
        while (start > 0 && isSchemeChar(text.charAt(start - 1))) {
            start--;
        }
        return start < schemeEnd && Character.isLetter(text.charAt(start));
    }

    private static boolean isSchemeChar(char ch) {
        return Character.isLetterOrDigit(ch) || ch == '+' || ch == '-' || ch == '.';
    }

    private static int findAuthorityEnd(@NotNull String text, int start) {
        for (int i = start; i < text.length(); i++) {
            final char ch = text.charAt(i);
            if (ch == '/' || ch == '?' || ch == '#' || ch == '\'' || ch == '"'
                    || ch == ']' || ch == '>' || Character.isWhitespace(ch)) {
                return i;
            }
        }
        return text.length();
    }

    private static int lastIndexOfInRange(@NotNull String text, char target, int start, int end) {
        for (int i = end - 1; i >= start; i--) {
            if (text.charAt(i) == target) {
                return i;
            }
        }
        return -1;
    }
}
