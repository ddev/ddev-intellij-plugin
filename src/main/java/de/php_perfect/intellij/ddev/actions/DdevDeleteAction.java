package de.php_perfect.intellij.ddev.actions;

import com.intellij.openapi.project.Project;
import de.php_perfect.intellij.ddev.DdevIntegrationBundle;
import de.php_perfect.intellij.ddev.cmd.DatabaseTarget;
import de.php_perfect.intellij.ddev.cmd.DdevRunner;
import de.php_perfect.intellij.ddev.cmd.DdevRunnerImpl;
import de.php_perfect.intellij.ddev.state.DdevStateManager;
import de.php_perfect.intellij.ddev.state.State;
import org.jetbrains.annotations.NotNull;

public final class DdevDeleteAction extends DdevRunAction {
    @Override
    protected void run(@NotNull Project project) {
        confirmAndDelete(project);
    }

    public static void confirmAndDelete(@NotNull Project project) {
        final String title = DdevIntegrationBundle.message("toolWindow.projects.delete.confirm.title");
        final DatabaseTarget target = DatabaseTarget.current(project, title);
        if (target == null) {
            return;
        }
        final DatabaseTarget.DeleteOptions options = DatabaseTarget.DeleteOptions.from(project);
        final String name = target.name() == null ? project.getName() : target.name();
        if (!target.confirm(project, title, DdevRunnerImpl.deleteConfirmationMessage(options, name))) {
            return;
        }
        if (!options.equals(DatabaseTarget.DeleteOptions.from(project))) {
            DatabaseTarget.warn(project, title);
            return;
        }
        DdevRunner.getInstance().delete(project, target, options);
    }

    public static @NotNull String confirmMessage(@NotNull Project project, @NotNull String projectName) {
        return DdevRunnerImpl.deleteConfirmationMessage(project, projectName);
    }

    @Override
    protected boolean isActive(@NotNull Project project) {
        final State state = DdevStateManager.getInstance(project).getState();

        return state.isAvailable() && state.isConfigured();
    }
}
