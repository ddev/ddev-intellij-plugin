package de.php_perfect.intellij.ddev.cmd;

import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.util.execution.ParametersListUtil;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Produces diagnostic command lines without exposing credentials. */
public final class CommandLineRedactor {
    private static final String REDACTED = "<redacted>";
    private static final int MAX_SHELL_DEPTH = 4;
    private static final Set<String> SENSITIVE_SHORT_OPTIONS = Set.of("-p");
    private static final Set<String> SHELL_COMMAND_FLAGS = Set.of("-c", "-lc", "-ic", "-lic");
    private static final List<String> SENSITIVE_KEY_MARKERS = List.of(
            "password", "passwd", "pass", "pwd", "secret", "token", "api_key", "api-key", "apikey", "auth"
    );

    private CommandLineRedactor() {
    }

    public static @NotNull String describe(@NotNull GeneralCommandLine commandLine) {
        final List<String> parts = new ArrayList<>();
        parts.add(commandLine.getExePath());
        parts.addAll(redactTokens(commandLine.getParametersList().getList(), 0));
        return ParametersListUtil.join(parts);
    }

    private static @NotNull List<String> redactTokens(@NotNull List<String> tokens, int depth) {
        final List<String> result = new ArrayList<>(tokens.size());
        boolean redactNext = false;
        boolean nextIsShellCommand = false;
        boolean afterDoubleDash = false;

        for (int i = 0; i < tokens.size(); i++) {
            final String token = tokens.get(i);
            if (redactNext) {
                result.add(REDACTED);
                redactNext = false;
                continue;
            }
            if (nextIsShellCommand) {
                nextIsShellCommand = false;
                result.add(redactShellCommand(token, depth));
                continue;
            }
            if ("--".equals(token)) {
                afterDoubleDash = true;
                result.add(token);
                continue;
            }
            if (!afterDoubleDash && SHELL_COMMAND_FLAGS.contains(token)) {
                nextIsShellCommand = true;
                result.add(token);
                continue;
            }
            // ddev exec ... -- "<posixCommand>" passes the entire container command as one shell string.
            if (afterDoubleDash && i == tokens.size() - 1 && depth < MAX_SHELL_DEPTH && looksLikeShellCommand(token)) {
                result.add(redactShellCommand(token, depth));
                continue;
            }

            final String redactedAssignment = redactSensitiveAssignment(token);
            if (redactedAssignment != null) {
                result.add(redactedAssignment);
            } else if (isSensitiveOption(token)) {
                result.add(token);
                redactNext = true;
            } else {
                result.add(redactUrlCredentials(token));
            }
        }
        return result;
    }

    private static @NotNull String redactShellCommand(@NotNull String command, int depth) {
        if (depth >= MAX_SHELL_DEPTH) {
            return redactUrlCredentials(command);
        }
        final List<String> innerTokens = tokenizePosixShell(command);
        if (innerTokens.isEmpty()) {
            return command;
        }
        return ParametersListUtil.join(redactTokens(innerTokens, depth + 1));
    }

    private static boolean looksLikeShellCommand(@NotNull String token) {
        for (int i = 0; i < token.length(); i++) {
            final char ch = token.charAt(i);
            if (Character.isWhitespace(ch) || ch == '\'' || ch == '"' || ch == ';') {
                return true;
            }
        }
        return false;
    }

    /**
     * Tokenizes a POSIX shell command string (handling single quotes, double quotes, and backslash
     * escapes) so nested assignments, flags, and URLs inside {@code ddev exec -- <cmd>} and
     * {@code bash -c <cmd>} can be redacted token-by-token.
     */
    static @NotNull List<String> tokenizePosixShell(@NotNull String command) {
        final List<String> tokens = new ArrayList<>();
        final StringBuilder current = new StringBuilder();
        boolean inToken = false;
        boolean inSingle = false;
        boolean inDouble = false;

        for (int i = 0; i < command.length(); i++) {
            final char ch = command.charAt(i);
            if (inSingle) {
                if (ch == '\'') {
                    inSingle = false;
                } else {
                    current.append(ch);
                }
            } else if (inDouble) {
                if (ch == '"') {
                    inDouble = false;
                } else if (ch == '\\' && i + 1 < command.length()) {
                    final char next = command.charAt(i + 1);
                    if (next == '"' || next == '\\' || next == '$' || next == '`') {
                        current.append(next);
                        i++;
                    } else {
                        current.append(ch);
                    }
                } else {
                    current.append(ch);
                }
            } else {
                if (Character.isWhitespace(ch)) {
                    if (inToken) {
                        tokens.add(current.toString());
                        current.setLength(0);
                        inToken = false;
                    }
                } else if (ch == '\'') {
                    inSingle = true;
                    inToken = true;
                } else if (ch == '"') {
                    inDouble = true;
                    inToken = true;
                } else if (ch == '\\' && i + 1 < command.length()) {
                    current.append(command.charAt(++i));
                    inToken = true;
                } else {
                    current.append(ch);
                    inToken = true;
                }
            }
        }
        if (inToken) {
            tokens.add(current.toString());
        }
        return tokens;
    }

    private static String redactSensitiveAssignment(@NotNull String parameter) {
        final int equals = parameter.indexOf('=');
        if (equals <= 0) {
            return null;
        }
        final String key = parameter.substring(0, equals);
        return isSensitiveKey(key) ? key + "=" + REDACTED : null;
    }

    private static boolean isSensitiveOption(@NotNull String parameter) {
        if (SENSITIVE_SHORT_OPTIONS.contains(parameter)) {
            return true;
        }
        return parameter.indexOf('=') < 0 && parameter.startsWith("--") && isSensitiveKey(parameter);
    }

    private static boolean isSensitiveKey(@NotNull String rawKey) {
        String normalized = rawKey.toLowerCase(Locale.ROOT);
        while (normalized.startsWith("-")) {
            normalized = normalized.substring(1);
        }
        if (normalized.isEmpty()) {
            return false;
        }
        if ("p".equals(normalized)) {
            return rawKey.startsWith("-");
        }
        for (String marker : SENSITIVE_KEY_MARKERS) {
            if (normalized.contains(marker)) {
                return true;
            }
        }
        return false;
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
                schemeSep = text.indexOf("://", cursor);
                continue;
            }
            final int authorityEnd = findAuthorityEnd(text, authorityStart);
            final int atIndex = lastIndexOfInRange(text, '@', authorityStart, authorityEnd);
            if (atIndex > authorityStart) {
                final int colonIndex = indexOfInRange(text, ':', authorityStart, atIndex);
                if (colonIndex >= 0) {
                    result.append(text, cursor, colonIndex + 1).append(REDACTED);
                } else {
                    result.append(text, cursor, authorityStart).append(REDACTED);
                }
                result.append(text, atIndex, authorityEnd);
            } else {
                result.append(text, cursor, authorityEnd);
            }
            cursor = authorityEnd;
            schemeSep = text.indexOf("://", cursor);
        }
        result.append(text, cursor, text.length());
        return result.toString();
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
                    || ch == ';' || ch == ',' || ch == ')' || ch == ']' || ch == '>'
                    || Character.isWhitespace(ch)) {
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

    private static int indexOfInRange(@NotNull String text, char target, int start, int end) {
        for (int i = start; i < end; i++) {
            if (text.charAt(i) == target) {
                return i;
            }
        }
        return -1;
    }
}
