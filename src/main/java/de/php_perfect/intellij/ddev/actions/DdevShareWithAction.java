package de.php_perfect.intellij.ddev.actions;

import com.intellij.openapi.project.Project;
import de.php_perfect.intellij.ddev.cmd.Description;
import de.php_perfect.intellij.ddev.cmd.ShareManager;
import de.php_perfect.intellij.ddev.state.DdevStateManager;
import de.php_perfect.intellij.ddev.state.State;
import org.jetbrains.annotations.NotNull;

public final class DdevShareWithAction extends DdevRunAction {
    @Override
    protected void run(@NotNull Project project) {
        ShareProviderChooser.share(project);
    }

    @Override
    protected boolean isActive(@NotNull Project project) {
        final State state = DdevStateManager.getInstance(project).getState();
        if (!state.isAvailable()) {
            return false;
        }
        final Description description = state.getDescription();
        return description != null
                && description.getStatus() == Description.Status.RUNNING
                && !ShareManager.getInstance(project).isSharing();
    }
}
