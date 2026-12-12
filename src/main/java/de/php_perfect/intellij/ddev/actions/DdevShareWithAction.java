package de.php_perfect.intellij.ddev.actions;

import com.intellij.openapi.project.Project;
import de.php_perfect.intellij.ddev.cmd.DdevRunnerImpl;
import de.php_perfect.intellij.ddev.cmd.ShareManager;
import org.jetbrains.annotations.NotNull;

public final class DdevShareWithAction extends DdevRunningAction {
    @Override
    protected void run(@NotNull Project project) {
        if (!this.isActive(project)) {
            return;
        }
        ShareProviderChooser.share(project, null);
    }

    @Override
    protected boolean isActive(@NotNull Project project) {
        return super.isActive(project)
                && !ShareManager.getInstance(project).isSharing()
                && DdevRunnerImpl.supportsShareProvider(project);
    }
}
