package de.php_perfect.intellij.ddev.run;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;

/**
 * Describes a custom DDEV command discovered under {@code .ddev/commands/<container>/}.
 */
public record DdevCustomCommand(
        @NotNull String name,
        @NotNull String container,
        @Nullable String description,
        @Nullable String usage,
        @NotNull Path scriptPath
) {
}
