package de.php_perfect.intellij.ddev.cmd;

import com.google.gson.annotations.SerializedName;
import org.jetbrains.annotations.Nullable;

/** DDEV accepts only the name on the command line. Retain the remaining fields to detect replacements. */
public record Snapshot(@SerializedName("Name") @Nullable String name,
                       @SerializedName("Created") @Nullable String created,
                       @SerializedName("DBVersion") @Nullable String databaseVersion,
                       @SerializedName("Compression") @Nullable String compression,
                       @SerializedName("Size") long size) {
    public Snapshot(@Nullable String name, @Nullable String created) {
        this(name, created, null, null, 0);
    }

    /** DDEV can interpret a name such as --latest as a restore option. */
    public boolean hasUsableName() {
        return name != null && !name.isBlank() && !name.startsWith("-");
    }

    public @Nullable String getName() {
        return this.name;
    }

    public @Nullable String getCreated() {
        return this.created;
    }
}
