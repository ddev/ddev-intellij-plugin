package de.php_perfect.intellij.ddev.actions;

import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.icons.AllIcons;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.project.DumbAwareAction;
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

        if (project == null) {
            return;
        }

        final String brewBinary = findManagingBrew(project);

        if (brewBinary == null) {
            return;
        }

        runUpgrade(project, brewBinary);
    }

    public static void runUpgrade(@NotNull Project project, @NotNull String brewBinary) {
        final GeneralCommandLine commandLine = new GeneralCommandLine(brewBinary, "upgrade", "ddev/ddev/ddev");
        final String title = DdevIntegrationBundle.message("ddev.run.updateDdev");

        Runner.getInstance(project).run(commandLine, title, () ->
                ApplicationManager.getApplication().executeOnPooledThread(() -> {
                    if (!project.isDisposed()) {
                        DdevStateManager.getInstance(project).reinitialize();
                    }
                }));
    }

    public static boolean isAvailable(@NotNull Project project) {
        return findManagingBrew(project) != null;
    }

    public static @Nullable String findManagingBrew(@NotNull Project project) {
        final String activeBinary = DdevStateManager.getInstance(project).getState().getDdevBinary();
        return Homebrew.findManagingDdev(activeBinary);
    }
}
