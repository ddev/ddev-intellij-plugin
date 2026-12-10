package de.php_perfect.intellij.ddev.cmd;

import org.jetbrains.annotations.Nullable;

/**
 * An add-on available in the DDEV add-on registry, as returned by {@code ddev add-on list --all}.
 */
public record AddOn(
        @Nullable String title,
        @Nullable String description,
        @Nullable String type,
        @Nullable String tagName
) {
    /**
     * The identifier used to install the add-on, e.g. {@code ddev/ddev-redis}.
     */
    public @Nullable String getTitle() {
        return this.title;
    }

    public @Nullable String getDescription() {
        return this.description;
    }

    /**
     * Either {@code official} or {@code contrib}.
     */
    public @Nullable String getType() {
        return this.type;
    }

    public @Nullable String getTagName() {
        return this.tagName;
    }
}
