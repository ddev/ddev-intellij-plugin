package de.php_perfect.intellij.ddev.install;

import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.ide.BrowserUtil;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.progress.Task;
import com.intellij.openapi.project.Project;
import de.php_perfect.intellij.ddev.DdevIntegrationBundle;
import de.php_perfect.intellij.ddev.cmd.BinaryLocator;
import de.php_perfect.intellij.ddev.cmd.Runner;
import de.php_perfect.intellij.ddev.settings.DdevSettingsState;
import de.php_perfect.intellij.ddev.state.DdevStateManager;
import de.php_perfect.intellij.ddev.util.Homebrew;
import org.jetbrains.annotations.NotNull;

import java.util.function.Consumer;

/**
 * Installs DDEV using Homebrew where available, and opens the official installation documentation
 * on other platforms.
 */
public final class Installers {
    public static final @NotNull String DDEV_INSTALL_DOCS = "https://ddev.readthedocs.io/en/stable/users/install/ddev-installation/";

    private Installers() {
    }

    public static void installDdev(@NotNull Project project) {
        installDdev(project, BrowserUtil::browse);
    }

    static void installDdev(@NotNull Project project, @NotNull Consumer<String> openDocumentation) {
        if (!canInstall(project)) {
            return;
        }
        final String title = DdevIntegrationBundle.message("ddev.run.installDdev");
        new Task.Backgroundable(project, title, true) {
            private String brew;

            @Override
            public void run(@NotNull ProgressIndicator indicator) {
                this.brew = Homebrew.find();
            }

            @Override
            public void onSuccess() {
                if (!canInstall(project)) {
                    return;
                }
                if (this.brew == null) {
                    openDocumentation.accept(DDEV_INSTALL_DOCS);
                } else {
                    installWithHomebrew(project, title, this.brew);
                }
            }
        }.queue();
    }

    private static boolean canInstall(Project project) {
        return !project.isDisposed() && !DdevStateManager.getInstance(project).getState().isAvailable();
    }

    private static void installWithHomebrew(Project project, String title, String brew) {
        Runner.getInstance(project).runOnSuccess(new GeneralCommandLine(brew, "install", "ddev/ddev/ddev"),
                title, () -> ApplicationManager.getApplication().executeOnPooledThread(() -> {
                    if (!project.isDisposed()) {
                        activateInstalledDdev(project, brew);
                    }
                }));
    }

    private static void activateInstalledDdev(@NotNull Project project, @NotNull String brewBinary) {
        final String installedDdev = Homebrew.findInstalledDdev(brewBinary);
        final String detected = installedDdev == null ? null : BinaryLocator.getInstance().findInPath(project);
        if (project.isDisposed()) {
            return;
        }
        if (installedDdev != null && (detected == null || detected.isBlank())
                && DdevSettingsState.getConfiguredBinary(project).isEmpty()) {
            DdevSettingsState.setConfiguredBinary(project, installedDdev);
            DdevStateManager.getInstance(project).reinitialize();
            return;
        }
        // Call initialize() so PATH autodetection runs after install.
        DdevStateManager.getInstance(project).initialize();
    }
}
