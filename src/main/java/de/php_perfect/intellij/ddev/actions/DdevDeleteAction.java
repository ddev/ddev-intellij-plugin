package de.php_perfect.intellij.ddev.actions;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.MessageDialogBuilder;
import de.php_perfect.intellij.ddev.DdevIntegrationBundle;
import de.php_perfect.intellij.ddev.cmd.DdevRunner;
import de.php_perfect.intellij.ddev.cmd.Description;
import de.php_perfect.intellij.ddev.settings.DdevSettingsState;
import de.php_perfect.intellij.ddev.state.DdevStateManager;
import de.php_perfect.intellij.ddev.state.State;
import org.jetbrains.annotations.NotNull;

public final class DdevDeleteAction extends DdevRunAction {
    @Override
    protected void run(@NotNull Project project) {
        confirmAndDelete(project);
    }

    public static void confirmAndDelete(@NotNull Project project) {
        final Description description = DdevStateManager.getInstance(project).getState().getDescription();
        final String projectName = description != null && description.getName() != null
                ? description.getName()
                : project.getName();
        final boolean confirmed = MessageDialogBuilder.yesNo(
                DdevIntegrationBundle.message("toolWindow.projects.delete.confirm.title"),
                confirmMessage(project, projectName)
        ).ask(project);

        if (confirmed) {
            DdevRunner.getInstance().delete(project);
        }
    }

    public static @NotNull String confirmMessage(@NotNull Project project, @NotNull String projectName) {
        final DdevSettingsState settings = DdevSettingsState.getInstance(project);
        if (settings.deleteDdevFolderOnDelete) {
            return DdevIntegrationBundle.message("toolWindow.projects.delete.confirm.message.deleteDdev", projectName);
        }
        if (settings.omitSnapshotOnDelete) {
            return DdevIntegrationBundle.message("toolWindow.projects.delete.confirm.message.omitSnapshot", projectName);
        }
        return DdevIntegrationBundle.message("toolWindow.projects.delete.confirm.message", projectName);
    }

    @Override
    protected boolean isActive(@NotNull Project project) {
        final State state = DdevStateManager.getInstance(project).getState();

        return state.isAvailable() && state.isConfigured();
    }
}
