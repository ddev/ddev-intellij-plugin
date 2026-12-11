package de.php_perfect.intellij.ddev.cmd;

import com.google.gson.annotations.SerializedName;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/** DDEV appends the command origin to descriptions in the JSON help listing. */
public record CommandHelp(@SerializedName("Commands") @Nullable List<Entry> commands) {
    public record Entry(@SerializedName("Name") String name, @SerializedName("Description") String description) {
    }

    public boolean isProjectCommand(@NotNull String name, @NotNull String container) {
        final String suffix = " (shell " + container + " container command)";
        return commands != null && commands.stream().anyMatch(entry -> entry != null && name.equals(entry.name())
                && entry.description() != null && entry.description().endsWith(suffix));
    }
}
