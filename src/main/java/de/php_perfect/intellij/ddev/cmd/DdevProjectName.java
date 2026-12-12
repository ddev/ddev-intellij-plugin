package de.php_perfect.intellij.ddev.cmd;

import org.jetbrains.annotations.Nullable;

import java.util.regex.Pattern;

/** DDEV accepts dotted hostnames, with a letter or digit at both ends of each label. */
public final class DdevProjectName {
    private static final Pattern LABEL = Pattern.compile("[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?");

    private DdevProjectName() {
    }

    public static boolean isValid(@Nullable String name) {
        if (name == null || name.length() > 253) {
            return false;
        }
        for (String label : name.split("\\.", -1)) {
            if (!LABEL.matcher(label).matches()) {
                return false;
            }
        }
        return true;
    }
}
