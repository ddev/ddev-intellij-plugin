package de.php_perfect.intellij.ddev.actions;

import com.intellij.openapi.project.Project;
import de.php_perfect.intellij.ddev.cmd.Description;
import de.php_perfect.intellij.ddev.state.DdevStateManager;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/** The IDE may create the terminal process after a chooser or a project reload. */
record DdevTerminalTarget(@NotNull String binary, @NotNull String projectName) {
    static @Nullable DdevTerminalTarget current(@NotNull Project project) {
        if (project.isDisposed()) {
            return null;
        }
        final var state = DdevStateManager.getInstance(project).getState();
        final Description description = state.getDescription();
        final String binary = state.getDdevBinary();
        if (!state.isAvailable() || !state.isConfigured() || binary == null || binary.isBlank()
                || description == null || description.getStatus() != Description.Status.RUNNING
                || description.getName() == null || description.getName().isBlank()) {
            return null;
        }
        return new DdevTerminalTarget(binary, description.getName());
    }
}
