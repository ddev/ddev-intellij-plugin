package de.php_perfect.intellij.ddev.actions;

import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.icons.AllIcons;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.project.DumbAwareAction;
import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.progress.Task;
import com.intellij.openapi.project.Project;
import de.php_perfect.intellij.ddev.DdevIntegrationBundle;
import de.php_perfect.intellij.ddev.cmd.Runner;
import de.php_perfect.intellij.ddev.state.DdevStateManager;
import de.php_perfect.intellij.ddev.util.Homebrew;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Updates DDEV through Homebrew when the active DDEV binary is managed by Homebrew
 * (https://github.com/ddev/ddev-intellij-plugin/issues/40). Other installation methods keep the
 * "Installation Instructions" link as their update path.
 */
public final class UpdateDdevAction extends DumbAwareAction {
    public UpdateDdevAction() {
        super(DdevIntegrationBundle.messagePointer("action.DdevIntegration.UpdateDdev.text"), DdevIntegrationBundle.messagePointer("action.DdevIntegration.UpdateDdev.description"), AllIcons.Actions.Download);
    }

    @Override
    public void actionPerformed(@NotNull AnActionEvent e) {
        final Project project = e.getProject();

        if (project == null || project.isDisposed()) {
            return;
        }
        final String requested = DdevStateManager.getInstance(project).getState().getDdevBinary();
        new Task.Backgroundable(project, DdevIntegrationBundle.message("ddev.run.updateDdev"), true) {
            private UpgradeTarget target;

            @Override
            public void run(@NotNull ProgressIndicator indicator) {
                this.target = findUpgradeTarget(project);
            }

            @Override
            public void onSuccess() {
                if (this.target != null && this.target.ddevBinary().equals(requested)) {
                    this.target.dispatchIfCurrent(project);
                }
            }
        }.queue();
    }

    public record UpgradeTarget(@NotNull String ddevBinary, @NotNull String brewBinary) {
        public void upgradeIfCurrent(@NotNull Project project) {
            ApplicationManager.getApplication().executeOnPooledThread(() -> this.recheckOnWorker(project));
        }

        void recheckOnWorker(@NotNull Project project) {
            if (project.isDisposed() || !this.equals(findUpgradeTarget(project))) {
                return;
            }
            ApplicationManager.getApplication().invokeLater(() -> this.dispatchIfCurrent(project), project.getDisposed());
        }

        private void dispatchIfCurrent(Project project) {
            if (project.isDisposed()) {
                return;
            }
            final var state = DdevStateManager.getInstance(project).getState();
            if (state.isAvailable() && this.ddevBinary.equals(state.getDdevBinary())) {
                runUpgrade(project, this.brewBinary);
            }
        }
    }

    private static void runUpgrade(@NotNull Project project, @NotNull String brewBinary) {
        final GeneralCommandLine commandLine = new GeneralCommandLine(brewBinary, "upgrade", "ddev/ddev/ddev");
        final String title = DdevIntegrationBundle.message("ddev.run.updateDdev");

        Runner.getInstance(project).runOnSuccess(commandLine, title, () ->
                ApplicationManager.getApplication().executeOnPooledThread(() -> {
                    if (!project.isDisposed()) {
                        DdevStateManager.getInstance(project).reinitialize();
                    }
                }));
    }

    public static boolean isAvailable(@NotNull Project project) {
        return findUpgradeTarget(project) != null;
    }

    public static @Nullable UpgradeTarget findUpgradeTarget(@NotNull Project project) {
        if (project.isDisposed()) {
            return null;
        }
        final var state = DdevStateManager.getInstance(project).getState();
        final String activeBinary = state.getDdevBinary();
        if (!state.isAvailable() || activeBinary == null || activeBinary.isBlank()) {
            return null;
        }
        final String brew = Homebrew.findManagingDdev(activeBinary);
        return brew == null ? null : new UpgradeTarget(activeBinary, brew);
    }
}
