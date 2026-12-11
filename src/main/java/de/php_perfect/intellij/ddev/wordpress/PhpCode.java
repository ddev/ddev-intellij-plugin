package de.php_perfect.intellij.ddev.wordpress;

import org.jetbrains.annotations.NotNull;

import java.util.BitSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Locates candidate statements in PHP code without changing offsets in the original file. */
final class PhpCode {
    private static final Pattern HEREDOC = Pattern.compile("<<<[ \\t]*(['\"]?)([a-zA-Z_][a-zA-Z0-9_]*)\\1[ \\t]*\\R");
    private final BitSet skipped = new BitSet();

    PhpCode(@NotNull String text) {
        for (int i = 0; i < text.length();) {
            final char c = text.charAt(i);
            final int start = i;
            if (text.startsWith("/*", i)) {
                final int close = text.indexOf("*/", i + 2);
                i = close < 0 ? text.length() : close + 2;
            } else if (text.startsWith("//", i) || (c == '#' && !text.startsWith("#[", i))) {
                while (i < text.length() && text.charAt(i) != '\n' && text.charAt(i) != '\r') {
                    i++;
                }
            } else if (c == '\'' || c == '"' || c == '`') {
                i++;
                while (i < text.length()) {
                    final char next = text.charAt(i++);
                    if (next == c) {
                        break;
                    }
                    if (next == '\\' && i < text.length()) {
                        i++;
                    }
                }
            } else if (text.startsWith("<<<", i)) {
                final Matcher label = HEREDOC.matcher(text).region(i, text.length());
                if (!label.lookingAt()) {
                    i++;
                    continue;
                }
                final Matcher close = Pattern.compile("(?m)^[ \\t]*" + Pattern.quote(label.group(2)) + "\\b").matcher(text);
                i = close.find(label.end()) ? close.end() : text.length();
            } else {
                i++;
                continue;
            }
            // The start of a comment can itself be the WordPress "stop editing" anchor.
            this.skipped.set(start + 1, i);
        }
    }

    boolean find(@NotNull Matcher matcher) {
        while (matcher.find()) {
            if (!this.skipped.get(matcher.start())) {
                return true;
            }
        }
        return false;
    }
}
