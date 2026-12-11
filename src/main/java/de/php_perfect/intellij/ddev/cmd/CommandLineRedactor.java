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
    private static final Set<String> SHELL_COMMAND_FLAGS = Set.of("-c", "-lc", "-ic", "-lic");
    private static final Set<String> COMMAND_SEPARATORS = Set.of(";", "&&", "||", "|", "&");
    private static final Set<String> COMMAND_WRAPPERS = Set.of("env", "exec", "sudo", "command", "nohup", "nice", "time");
    private static final Set<String> PASSWORD_SHORT_P_COMMANDS = Set.of(
            "mysql", "mariadb", "mysqldump", "mariadb-dump", "mysqladmin", "mysqlimport",
            "sshpass", "7z", "7za", "unzip", "zip"
    );
    private static final Set<String> SENSITIVE_KEY_SEGMENTS = Set.of(
            "password", "passwd", "pass", "passphrase", "secret", "token", "apikey",
            "credential", "credentials", "authorization", "auth"
    );
    private static final List<String> SENSITIVE_KEY_SUFFIXES = List.of(
            "password", "passwd", "passphrase", "secret", "token", "apikey"
    );

    private CommandLineRedactor() {
    }

    public static @NotNull String describe(@NotNull GeneralCommandLine commandLine) {
        final List<String> parts = new ArrayList<>();
        final String exePath = commandLine.getExePath();
        parts.add(exePath);
        parts.addAll(redactTokens(commandLine.getParametersList().getList(), baseCommandName(exePath), 0));
        return ParametersListUtil.join(parts);
    }

    private static @NotNull List<String> redactTokens(@NotNull List<String> tokens, String initialCommand, int depth) {
        final List<String> result = new ArrayList<>(tokens.size());
        String currentCommand = initialCommand;
        boolean redactNext = false;
        boolean nextIsShellCommand = false;
        boolean afterDoubleDash = false;

        for (int i = 0; i < tokens.size(); i++) {
            final String token = tokens.get(i);
            if (redactNext) {
                result.add(REDACTED);
                redactNext = false;
            } else if (nextIsShellCommand) {
                nextIsShellCommand = false;
                result.add(redactShellCommand(token, depth));
            } else if (COMMAND_SEPARATORS.contains(token)) {
                currentCommand = null;
                afterDoubleDash = false;
                result.add(token);
            } else if ("--".equals(token)) {
                afterDoubleDash = true;
                currentCommand = null;
                result.add(token);
            } else if (!afterDoubleDash && SHELL_COMMAND_FLAGS.contains(token)) {
                nextIsShellCommand = true;
                result.add(token);
            } else if (isTrailingShellCommand(afterDoubleDash, i, tokens.size(), depth, token)) {
                result.add(redactShellCommand(token, depth));
            } else {
                currentCommand = updateCurrentCommand(currentCommand, token);
                final String redacted = redactSingleToken(token, currentCommand);
                if (redacted != null) {
                    result.add(redacted);
                } else if (isSensitiveOption(token, currentCommand)) {
                    result.add(token);
                    redactNext = true;
                } else {
                    result.add(redactUrlCredentials(token));
                }
            }
        }
        return result;
    }

    private static boolean isTrailingShellCommand(boolean afterDoubleDash, int index, int size, int depth,
                                                  @NotNull String token) {
        return afterDoubleDash && index == size - 1 && depth < MAX_SHELL_DEPTH && looksLikeShellCommand(token);
    }

    private static String updateCurrentCommand(String currentCommand, @NotNull String token) {
        if (token.startsWith("-") || token.indexOf('=') > 0) {
            return currentCommand;
        }
        if (currentCommand == null || COMMAND_WRAPPERS.contains(currentCommand) || "ddev".equals(currentCommand)) {
            return baseCommandName(token);
        }
        return currentCommand;
    }

    private static @NotNull String baseCommandName(@NotNull String token) {
        final int slash = Math.max(token.lastIndexOf('/'), token.lastIndexOf('\\'));
        final String name = (slash >= 0 ? token.substring(slash + 1) : token).toLowerCase(Locale.ROOT);
        return name.endsWith(".exe") ? name.substring(0, name.length() - 4) : name;
    }

    private static String redactSingleToken(@NotNull String token, String currentCommand) {
        final String redactedAssignment = redactSensitiveAssignment(token);
        if (redactedAssignment != null) {
            return redactedAssignment;
        }
        if (isShortPasswordCommand(currentCommand) && token.startsWith("-p") && token.length() > 2) {
            return "-p" + REDACTED;
        }
        return null;
    }

    private static boolean isShortPasswordCommand(String currentCommand) {
        return currentCommand != null && PASSWORD_SHORT_P_COMMANDS.contains(currentCommand);
    }

    private static @NotNull String redactShellCommand(@NotNull String command, int depth) {
        if (depth >= MAX_SHELL_DEPTH) {
            return redactUrlCredentials(command);
        }
        final List<String> innerTokens = tokenizePosixShell(command);
        if (innerTokens.isEmpty()) {
            return command;
        }
        return ParametersListUtil.join(redactTokens(innerTokens, null, depth + 1));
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
                inSingle = consumeSingleQuoted(ch, current);
            } else if (inDouble) {
                if (ch == '"') {
                    inDouble = false;
                } else {
                    i = consumeDoubleQuotedChar(command, i, current);
                }
            } else if (Character.isWhitespace(ch)) {
                inToken = flushToken(tokens, current, inToken);
            } else if (isShellOperatorChar(ch)) {
                inToken = flushToken(tokens, current, inToken);
                i = consumeShellOperator(command, i, tokens);
            } else if (ch == '\'') {
                inSingle = true;
                inToken = true;
            } else if (ch == '"') {
                inDouble = true;
                inToken = true;
            } else {
                i = consumeUnquotedChar(command, i, current);
                inToken = true;
            }
        }
        flushToken(tokens, current, inToken);
        return tokens;
    }

    private static boolean consumeSingleQuoted(char ch, @NotNull StringBuilder current) {
        if (ch == '\'') {
            return false;
        }
        current.append(ch);
        return true;
    }

    private static int consumeDoubleQuotedChar(@NotNull String command, int index, @NotNull StringBuilder current) {
        final char ch = command.charAt(index);
        if (ch == '\\' && index + 1 < command.length()) {
            final char next = command.charAt(index + 1);
            if (next == '"' || next == '\\' || next == '$' || next == '`') {
                current.append(next);
                return index + 1;
            }
        }
        current.append(ch);
        return index;
    }

    private static int consumeUnquotedChar(@NotNull String command, int index, @NotNull StringBuilder current) {
        final char ch = command.charAt(index);
        if (ch == '\\' && index + 1 < command.length()) {
            current.append(command.charAt(index + 1));
            return index + 1;
        }
        current.append(ch);
        return index;
    }

    private static boolean isShellOperatorChar(char ch) {
        return ch == ';' || ch == '|' || ch == '&';
    }

    private static int consumeShellOperator(@NotNull String command, int index, @NotNull List<String> tokens) {
        final char ch = command.charAt(index);
        if ((ch == '|' || ch == '&') && index + 1 < command.length() && command.charAt(index + 1) == ch) {
            tokens.add(command.substring(index, index + 2));
            return index + 1;
        }
        tokens.add(String.valueOf(ch));
        return index;
    }

    private static boolean flushToken(@NotNull List<String> tokens, @NotNull StringBuilder current, boolean inToken) {
        if (inToken) {
            tokens.add(current.toString());
            current.setLength(0);
        }
        return false;
    }

    private static String redactSensitiveAssignment(@NotNull String parameter) {
        final int equals = parameter.indexOf('=');
        if (equals <= 0) {
            return null;
        }
        final String key = parameter.substring(0, equals);
        return isSensitiveKey(key) ? key + "=" + REDACTED : null;
    }

    private static boolean isSensitiveOption(@NotNull String parameter, String currentCommand) {
        if ("-p".equals(parameter)) {
            return isShortPasswordCommand(currentCommand);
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
        final List<String> segments = splitKeySegments(normalized);
        if (segments.isEmpty()) {
            return false;
        }
        if (hasSensitiveSegment(segments, rawKey.startsWith("-"))) {
            return true;
        }
        return hasSensitiveSuffix(normalized);
    }

    private static @NotNull List<String> splitKeySegments(@NotNull String normalized) {
        final List<String> segments = new ArrayList<>();
        int start = -1;
        for (int i = 0; i < normalized.length(); i++) {
            final char ch = normalized.charAt(i);
            if (Character.isLetterOrDigit(ch)) {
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
        for (int i = 0; i < segments.size(); i++) {
            final String segment = segments.get(i);
            if (SENSITIVE_KEY_SEGMENTS.contains(segment)) {
                return true;
            }
            if ("pwd".equals(segment) && (isOption || segments.size() > 1)) {
                return true;
            }
            if ("key".equals(segment) && i > 0 && isKeyPrefix(segments.get(i - 1))) {
                return true;
            }
        }
        return false;
    }

    private static boolean isKeyPrefix(@NotNull String prefix) {
        return "api".equals(prefix) || "private".equals(prefix) || "access".equals(prefix) || "secret".equals(prefix);
    }

    private static boolean hasSensitiveSuffix(@NotNull String normalized) {
        for (String suffix : SENSITIVE_KEY_SUFFIXES) {
            if (normalized.endsWith(suffix)) {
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
