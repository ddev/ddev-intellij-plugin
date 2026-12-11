package de.php_perfect.intellij.ddev.actions;

import com.intellij.openapi.project.Project;
import de.php_perfect.intellij.ddev.DdevIntegrationBundle;
import de.php_perfect.intellij.ddev.cmd.DatabaseTarget;
import de.php_perfect.intellij.ddev.cmd.DdevRunner;
import de.php_perfect.intellij.ddev.state.DdevStateManager;
import de.php_perfect.intellij.ddev.state.State;
import org.jetbrains.annotations.NotNull;

public final class DdevClearSnapshotsAction extends DdevRunAction {
    @Override
    protected void run(@NotNull Project project) {
        final String title = DdevIntegrationBundle.message("dialog.clearSnapshots.title");
        final DatabaseTarget target = DatabaseTarget.current(project, title);
        if (target != null && target.confirm(project, title, DdevIntegrationBundle.message("dialog.clearSnapshots.message"))) {
            DdevRunner.getInstance().clearSnapshots(project, target, null);
        }
    }

    @Override
    protected boolean isActive(@NotNull Project project) {
        final State state = DdevStateManager.getInstance(project).getState();

        return state.isAvailable() && state.isConfigured();
    }
}
