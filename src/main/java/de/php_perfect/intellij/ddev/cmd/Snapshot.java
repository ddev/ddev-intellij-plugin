package de.php_perfect.intellij.ddev.cmd;

import com.google.gson.annotations.SerializedName;
import org.jetbrains.annotations.Nullable;

/**
 * A database snapshot as returned by {@code ddev snapshot --list}.
 * DDEV serializes these with capitalized JSON keys.
 */
public record Snapshot(
        @SerializedName("Name") @Nullable String name,
        @SerializedName("Created") @Nullable String created
) {
    /**
     * DDEV interprets names starting with {@code -} (such as {@code --latest}) as CLI flags.
     */
    public boolean hasUsableName() {
        return this.name != null && !this.name.isBlank() && !this.name.startsWith("-");
    }
}
