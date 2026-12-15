package de.php_perfect.intellij.ddev.cmd;

import org.jetbrains.annotations.Nullable;

/**
 * An add-on available in the DDEV registry, as returned by {@code ddev add-on list --all --json-output}.
 */
public record AddOn(
        @Nullable String title,
        @Nullable String description,
        @Nullable String type,
        @Nullable String tagName
) {
}
