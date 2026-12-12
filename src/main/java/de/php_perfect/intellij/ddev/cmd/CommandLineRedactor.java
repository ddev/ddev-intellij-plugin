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
    private static final Set<String> WRAPPER_VALUE_OPTIONS = Set.of(
            "-s", "-d", "-u", "-g", "-C", "-h", "-p", "--service", "--dir", "--user", "--group", "--chdir"
    );
    private static final Set<String> PASSWORD_SHORT_P_COMMANDS = Set.of(
            "mysql", "mariadb", "mysqldump", "mariadb-dump", "mysqladmin", "mariadb-admin",
            "mysqlimport", "mariadb-import", "sshpass", "7z", "7za"
    );
    private static final Set<String> PASSWORD_UPPER_P_COMMANDS = Set.of("unzip", "zip");
    private static final Set<String> CURL_USER_FLAGS = Set.of("-u", "-U", "--user", "--proxy-user");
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
    private static final Set<String> SENSITIVE_HEADERS = Set.of(
            "authorization", "proxy-authorization", "x-api-key", "api-key", "cookie", "x-auth-token"
    );

    private static final Set<String> DDEV_ACTIONS = Set.of(
            "--version", "version", "describe", "list", "exec", "share", "start", "stop", "restart",
            "delete", "config", "snapshot", "import-db", "export-db", "add-on", "wp", "mysql", "ssh"
    );

    private CommandLineRedactor() {
    }

    /** Diagnostic logs must not echo arbitrary arguments, including unknown tools and nested scripts. */
    public static @NotNull String summary(@NotNull GeneralCommandLine commandLine) {
        final List<String> args = commandLine.getParametersList().getList();
        final String operation = !args.isEmpty() && DDEV_ACTIONS.contains(args.getFirst())
                ? "ddev " + args.getFirst() : "external command";
        return operation + " (argCount=" + args.size() + ")";
    }

    /** Best-effort formatting for previews. Use summary for logs and exceptions. */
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
        boolean skipNextCommandArg = false;

        for (int i = 0; i < tokens.size(); i++) {
            final String token = tokens.get(i);
            if (redactNext) {
                result.add(REDACTED);
                redactNext = false;
            } else if (nextIsShellCommand) {
                nextIsShellCommand = false;
                result.add(redactShellCommand(token, depth));
            } else if ("--".equals(token) || COMMAND_SEPARATORS.contains(token)) {
                currentCommand = null;
                afterDoubleDash = "--".equals(token);
                skipNextCommandArg = false;
                result.add(token);
            } else if (!afterDoubleDash && SHELL_COMMAND_FLAGS.contains(token)) {
                nextIsShellCommand = true;
                result.add(token);
            } else if (isTrailingShellCommand(afterDoubleDash, currentCommand,
                    i, tokens.size(), token)) {
                result.add(redactShellCommand(token, depth));
            } else {
                final boolean wasOptionArg = skipNextCommandArg;
                skipNextCommandArg = !wasOptionArg && isWrapperOptionWithValue(currentCommand, token);
                if (!wasOptionArg) {
                    currentCommand = updateCurrentCommand(currentCommand, token);
                }
                redactNext = appendRedactedToken(result, token, currentCommand, depth);
            }
        }
        return result;
    }

    private static boolean appendRedactedToken(@NotNull List<String> result, @NotNull String token,
                                               String currentCommand, int depth) {
        final String redacted = redactSingleToken(token, currentCommand);
        if (redacted != null) {
            result.add(redacted);
            return false;
        }
        if (isSensitiveOption(token, currentCommand)) {
            result.add(token);
            return true;
        }
        final String urls = redactUrlCredentials(token);
        result.add(redactInlineKeyValues(redactCommandSubstitutions(redactQueryValues(urls), depth)));
        return false;
    }

    private static boolean isWrapperOptionWithValue(String currentCommand, @NotNull String token) {
        return currentCommand != null
                && (COMMAND_WRAPPERS.contains(currentCommand) || "ddev".equals(currentCommand))
                && WRAPPER_VALUE_OPTIONS.contains(token);
    }

    private static boolean isTrailingShellCommand(boolean afterDoubleDash, String command,
                                                   int index, int size, @NotNull String token) {
        final boolean acceptsShell = afterDoubleDash || ("exec".equals(command) && containsWhitespace(token));
        return acceptsShell && index == size - 1 && !token.startsWith("-") && looksLikeShellCommand(token)
                && redactSensitiveHeader(token) == null && redactSensitiveAssignment(token) == null;
    }

    private static String updateCurrentCommand(String currentCommand, @NotNull String token) {
        if (token.startsWith("-") || token.contains("=")) {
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
        // Header values and attached passwords may contain '=' (including Base64 padding).
        final String header = redactSensitiveHeader(token);
        if (header != null) {
            return header;
        }
        if (isShortPasswordCommand(currentCommand) && token.startsWith("-p") && token.length() > 2) {
            return "-p" + REDACTED;
        }
        if (isUpperPasswordCommand(currentCommand) && token.startsWith("-P") && token.length() > 2) {
            return "-P" + REDACTED;
        }
        if ("curl".equals(currentCommand) && (token.startsWith("-u") || token.startsWith("-U")) && token.length() > 2) {
            return token.substring(0, 2) + REDACTED;
        }
        final int equals = token.indexOf('=');
        if ("curl".equals(currentCommand) && equals > 0 && CURL_USER_FLAGS.contains(token.substring(0, equals))) {
            return token.substring(0, equals + 1) + REDACTED;
        }
        return redactSensitiveAssignment(token);
    }

    private static String redactSensitiveHeader(@NotNull String token) {
        final int colon = token.indexOf(':');
        if (colon <= 0) {
            return null;
        }
        final String lower = token.toLowerCase(Locale.ROOT);
        int offset = 0;
        if (token.startsWith("-H")) {
            offset = 2;
        } else if (lower.startsWith("--header=")) {
            offset = "--header=".length();
        }
        if (offset >= colon) {
            return null;
        }
        final String headerName = lower.substring(offset, colon).trim();
        if (SENSITIVE_HEADERS.contains(headerName)) {
            return token.substring(0, colon) + ": " + REDACTED;
        }
        return null;
    }

    private static @NotNull String redactInlineKeyValues(@NotNull String token) {
        if (token.indexOf('=') < 0 || !containsWhitespace(token)) {
            return token;
        }
        final StringBuilder result = new StringBuilder(token.length());
        int i = 0;
        while (i < token.length()) {
            if (Character.isWhitespace(token.charAt(i))) {
                result.append(token.charAt(i++));
                continue;
            }
            int end = i;
            while (end < token.length() && !Character.isWhitespace(token.charAt(end))) {
                end++;
            }
            final String part = token.substring(i, end);
            final String redacted = redactSensitiveAssignment(part);
            result.append(redacted != null ? redacted : part);
            i = end;
        }
        return result.toString();
    }

    private static boolean containsWhitespace(@NotNull String text) {
        for (int i = 0; i < text.length(); i++) {
            if (Character.isWhitespace(text.charAt(i))) {
                return true;
            }
        }
        return false;
    }

    private static boolean isShortPasswordCommand(String currentCommand) {
        return currentCommand != null && PASSWORD_SHORT_P_COMMANDS.contains(currentCommand);
    }

    private static boolean isUpperPasswordCommand(String currentCommand) {
        return currentCommand != null && PASSWORD_UPPER_P_COMMANDS.contains(currentCommand);
    }

    private static @NotNull String redactShellCommand(@NotNull String command, int depth) {
        if (depth >= MAX_SHELL_DEPTH) {
            return REDACTED;
        }
        final List<String> innerTokens = tokenizePosixShell(command);
        if (innerTokens.isEmpty()) {
            return command;
        }
        return joinShellTokens(redactTokens(innerTokens, null, depth + 1));
    }

    private static @NotNull String joinShellTokens(@NotNull List<String> tokens) {
        final StringBuilder joined = new StringBuilder();
        for (int i = 0; i < tokens.size(); i++) {
            if (i > 0) {
                joined.append(' ');
            }
            final String token = tokens.get(i);
            joined.append(COMMAND_SEPARATORS.contains(token) ? token : ParametersListUtil.join(List.of(token)));
        }
        return joined.toString();
    }

    private static @NotNull String redactCommandSubstitutions(@NotNull String token, int depth) {
        int start = token.indexOf("$(");
        if (start < 0) {
            return token;
        }
        final StringBuilder result = new StringBuilder(token.length());
        int cursor = 0;
        while (start >= 0) {
            final int end = findClosingParen(token, start + 2);
            if (end < 0) {
                break;
            }
            result.append(token, cursor, start + 2);
            result.append(redactShellCommand(token.substring(start + 2, end), depth));
            result.append(')');
            cursor = end + 1;
            start = token.indexOf("$(", cursor);
        }
        result.append(token, cursor, token.length());
        return result.toString();
    }

    private static int findClosingParen(@NotNull String text, int start) {
        int depth = 1;
        boolean inSingle = false;
        boolean inDouble = false;
        int i = start;
        while (i < text.length()) {
            final char ch = text.charAt(i++);
            if (inSingle) {
                inSingle = ch != '\'';
            } else if (inDouble) {
                if (ch == '\\' && i < text.length()) {
                    i++;
                } else if (ch == '"') {
                    inDouble = false;
                }
            } else if (ch == '\'') {
                inSingle = true;
            } else if (ch == '"') {
                inDouble = true;
            } else if (ch == '(') {
                depth++;
            } else if (ch == ')' && --depth == 0) {
                return i - 1;
            }
        }
        return -1;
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

        int i = 0;
        while (i < command.length()) {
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
            } else if (isShellOperatorAt(command, i, current)) {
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
            i++;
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
        if (ch == '$' && index + 1 < command.length() && command.charAt(index + 1) == '(') {
            final int end = findClosingParen(command, index + 2);
            if (end >= 0) {
                current.append(command, index, end + 1);
                return end;
            }
        }
        if (ch == '\\' && index + 1 < command.length()) {
            current.append(command.charAt(index + 1));
            return index + 1;
        }
        current.append(ch);
        return index;
    }

    private static boolean isShellOperatorAt(@NotNull String command, int index, @NotNull StringBuilder current) {
        final char ch = command.charAt(index);
        if (ch == ';' || ch == '|') {
            return true;
        }
        if (ch != '&') {
            return false;
        }
        if (!current.isEmpty()) {
            final char prev = current.charAt(current.length() - 1);
            if (prev == '>' || prev == '<') {
                return false;
            }
        }
        return index + 1 >= command.length() || command.charAt(index + 1) != '>';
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
        for (int i = 0; i < equals; i++) {
            final char ch = parameter.charAt(i);
            if (!Character.isLetterOrDigit(ch) && ch != '-' && ch != '_' && ch != '.') {
                return null;
            }
        }
        final String key = parameter.substring(0, equals);
        return isSensitiveKey(key) ? key + "=" + REDACTED : null;
    }

    private static boolean isSensitiveOption(@NotNull String parameter, String currentCommand) {
        if ("-p".equals(parameter)) {
            return isShortPasswordCommand(currentCommand);
        }
        if ("-P".equals(parameter)) {
            return isUpperPasswordCommand(currentCommand);
        }
        if ("curl".equals(currentCommand) && CURL_USER_FLAGS.contains(parameter)) {
            return true;
        }
        return parameter.indexOf('=') < 0 && parameter.startsWith("--") && isSensitiveKey(parameter);
    }

    private static boolean isSensitiveKey(@NotNull String rawKey) {
        String normalized = rawKey.toLowerCase(Locale.ROOT);
        while (normalized.startsWith("-")) {
            normalized = normalized.substring(1);
        }
        // Provider-specific options are opaque and can contain nested credentials.
        if ("provider-args".equals(normalized)) {
            return true;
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
        for (String segment : segments) {
            if (SENSITIVE_KEY_SEGMENTS.contains(segment)) {
                return true;
            }
            if ("pwd".equals(segment) && (isOption || segments.size() > 1)) {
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
                // Git credentials can put the token on either side of the colon.
                result.append(text, cursor, authorityStart).append(REDACTED);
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

    private static @NotNull String redactQueryValues(@NotNull String text) {
        if (!text.contains("?") || !text.contains("=")) {
            return text;
        }
        final StringBuilder result = new StringBuilder(text.length());
        int cursor = 0;
        int i = 0;
        while (i < text.length()) {
            final char ch = text.charAt(i++);
            if (ch != '?' && ch != '&') {
                continue;
            }
            final int start = i;
            int end = start;
            while (end < text.length() && text.charAt(end) != '&' && !Character.isWhitespace(text.charAt(end))) {
                end++;
            }
            final String redacted = redactSensitiveAssignment(text.substring(start, end));
            if (redacted != null) {
                result.append(text, cursor, start).append(redacted);
                cursor = end;
            }
            i = end;
        }
        return result.append(text, cursor, text.length()).toString();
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
