package de.php_perfect.intellij.ddev.cmd;

import com.google.gson.annotations.SerializedName;
import org.jetbrains.annotations.Nullable;

/**
 * An add-on installed in the current project, as returned by {@code ddev add-on list --installed --json-output}.
 */
public record InstalledAddOn(
        @SerializedName("Name") @Nullable String name,
        @SerializedName("Repository") @Nullable String repository,
        @SerializedName("Version") @Nullable String version
) {
}
