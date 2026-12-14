package de.php_perfect.intellij.ddev.actions;

import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.progress.Task;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.MessageDialogBuilder;
import com.intellij.openapi.ui.Messages;
import de.php_perfect.intellij.ddev.DdevIntegrationBundle;
import de.php_perfect.intellij.ddev.cmd.CommandFailedException;
import de.php_perfect.intellij.ddev.cmd.Ddev;
import de.php_perfect.intellij.ddev.cmd.DdevRunner;
import de.php_perfect.intellij.ddev.cmd.Description;
import de.php_perfect.intellij.ddev.settings.DdevSettingsState;
import de.php_perfect.intellij.ddev.state.DdevStateManager;
import de.php_perfect.intellij.ddev.state.State;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

public final class DdevDeleteAction extends DdevRunAction {
    @Override
    protected void run(@NotNull Project project) {
        final String binary = DdevStateManager.getInstance(project).getState().getDdevBinary();
        if (binary == null || binary.isBlank()) {
            return;
        }
        new Task.Backgroundable(project, DdevIntegrationBundle.message("dialog.delete.loading"), true) {
            private @Nullable String projectName;

            @Override
            public void run(@NotNull ProgressIndicator indicator) {
                this.projectName = resolveCurrentProjectName(project, binary);
            }

            @Override
            public void onSuccess() {
                if (project.isDisposed()) {
                    return;
                }
                if (this.projectName == null) {
                    Messages.showErrorDialog(
                            project,
                            DdevIntegrationBundle.message("dialog.delete.resolveFailed.message"),
                            DdevIntegrationBundle.message("dialog.delete.confirm.title")
                    );
                    return;
                }
                confirmAndDelete(project, this.projectName);
            }
        }.queue();
    }

    static @Nullable String resolveCurrentProjectName(@NotNull Project project, @NotNull String binary) {
        try {
            final Description description = Ddev.getInstance().describe(binary, project);
            final String name = description.getName();
            if (name == null || name.isBlank() || name.startsWith("-") || name.chars().anyMatch(Character::isWhitespace)) {
                return null;
            }
            return name;
        } catch (CommandFailedException exception) {
            return null;
        }
    }

    static void confirmAndDelete(@NotNull Project project, @NotNull String projectName) {
        final String title = DdevIntegrationBundle.message("dialog.delete.confirm.title");
        if (MessageDialogBuilder.yesNo(title, confirmMessage(project, projectName)).ask(project)) {
            DdevRunner.getInstance().delete(project, projectName);
        }
    }

    static @NotNull String confirmMessage(@NotNull Project project, @NotNull String projectName) {
        if (DdevSettingsState.getInstance(project).omitSnapshotOnDelete) {
            return DdevIntegrationBundle.message("dialog.delete.confirm.message.omitSnapshot", projectName);
        }
        return DdevIntegrationBundle.message("dialog.delete.confirm.message", projectName);
    }

    @Override
    protected boolean isActive(@NotNull Project project) {
        final State state = DdevStateManager.getInstance(project).getState();

        return state.isAvailable() && state.isConfigured();
    }
}
