package de.php_perfect.intellij.ddev.actions;

import com.intellij.openapi.project.Project;
import de.php_perfect.intellij.ddev.state.DdevStateManager;
import de.php_perfect.intellij.ddev.state.State;
import org.jetbrains.annotations.NotNull;

/**
 * Database clients and database transfers need the optional database container.
 */
abstract class DdevDatabaseAction extends DdevRunningAction {
    @Override
    protected boolean isActive(@NotNull Project project) {
        final State state = DdevStateManager.getInstance(project).getState();

        final var description = state.getDescription();
        return state.isConfigured() && description != null && description.getDatabaseInfo() != null
                && super.isActive(project);
    }
}
