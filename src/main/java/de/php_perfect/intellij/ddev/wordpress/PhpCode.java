package de.php_perfect.intellij.ddev.wordpress;

import org.jetbrains.annotations.NotNull;

import java.util.BitSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Locates candidate statements in PHP code without changing offsets in the original file. */
final class PhpCode {
    private static final Pattern HEREDOC = Pattern.compile("<<<[ \\t]*(['\"]?)([a-zA-Z_]\\w*)\\1[ \\t]*\\R");
    private final BitSet skipped = new BitSet();

    PhpCode(@NotNull String text) {
        int position = 0;
        while (position < text.length()) {
            final int end = regionEnd(text, position);
            // The start of a comment can itself be the WordPress "stop editing" anchor.
            this.skipped.set(position + 1, end);
            position = end;
        }
    }

    private static int regionEnd(String text, int start) {
        final char c = text.charAt(start);
        if (text.startsWith("/*", start)) {
            final int close = text.indexOf("*/", start + 2);
            return close < 0 ? text.length() : close + 2;
        }
        if (text.startsWith("//", start) || (c == '#' && !text.startsWith("#[", start))) {
            return lineCommentEnd(text, start);
        }
        if (c == '\'' || c == '"' || c == '`') {
            return quotedEnd(text, start, c);
        }
        if (text.startsWith("<<<", start)) {
            return heredocEnd(text, start);
        }
        return start + 1;
    }

    private static int lineCommentEnd(String text, int start) {
        int end = start + 1;
        while (end < text.length() && text.charAt(end) != '\n' && text.charAt(end) != '\r'
                && !text.startsWith("?>", end)) {
            end++;
        }
        return end;
    }

    private static int quotedEnd(String text, int start, char quote) {
        int end = start + 1;
        while (end < text.length()) {
            final char next = text.charAt(end++);
            if (next == quote) {
                return end;
            }
            if (next == '\\' && end < text.length()) {
                end++;
            }
        }
        return end;
    }

    private static int heredocEnd(String text, int start) {
        final Matcher label = HEREDOC.matcher(text).region(start, text.length());
        if (!label.lookingAt()) {
            return start + 1;
        }
        final Matcher close = Pattern.compile("(?m)^[ \\t]*" + Pattern.quote(label.group(2)) + "\\b").matcher(text);
        return close.find(label.end()) ? close.end() : text.length();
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
