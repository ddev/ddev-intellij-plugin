package de.php_perfect.intellij.ddev.actions;

import com.intellij.openapi.project.Project;
import de.php_perfect.intellij.ddev.cmd.Description;
import de.php_perfect.intellij.ddev.state.DdevStateManager;
import de.php_perfect.intellij.ddev.state.State;
import org.jetbrains.annotations.NotNull;

/**
 * Base class for actions that require the current project's DDEV database container to be running.
 */
abstract class DdevDatabaseAction extends DdevRunAction {
    @Override
    protected boolean isActive(@NotNull Project project) {
        final State state = DdevStateManager.getInstance(project).getState();

        if (!state.isAvailable() || !state.isConfigured()) {
            return false;
        }

        final Description description = state.getDescription();
        return description != null
                && description.getStatus() == Description.Status.RUNNING
                && description.getDatabaseInfo() != null;
    }
}
