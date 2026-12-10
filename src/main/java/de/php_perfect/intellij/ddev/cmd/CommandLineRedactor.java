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
    private static final Set<String> SENSITIVE_SHORT_OPTIONS = Set.of("-p");
    private static final List<String> SENSITIVE_KEY_MARKERS = List.of(
            "password", "passwd", "pass", "pwd", "secret", "token", "api_key", "api-key", "apikey", "auth"
    );

    private CommandLineRedactor() {
    }

    public static @NotNull String describe(@NotNull GeneralCommandLine commandLine) {
        final List<String> parts = new ArrayList<>();
        parts.add(commandLine.getExePath());
        final List<String> parameters = commandLine.getParametersList().getList();
        boolean redactNext = false;
        for (String parameter : parameters) {
            if (redactNext) {
                parts.add(REDACTED);
                redactNext = false;
            } else {
                final String redactedAssignment = redactSensitiveAssignment(parameter);
                if (redactedAssignment != null) {
                    parts.add(redactedAssignment);
                } else if (isSensitiveOption(parameter)) {
                    parts.add(parameter);
                    redactNext = true;
                } else {
                    parts.add(redactUrlCredentials(parameter));
                }
            }
        }
        return ParametersListUtil.join(parts);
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
            if (ch == '/' || ch == '?' || ch == '#' || Character.isWhitespace(ch)) {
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
