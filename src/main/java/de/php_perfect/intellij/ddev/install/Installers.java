package de.php_perfect.intellij.ddev.install;

import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.ide.BrowserUtil;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.project.Project;
import de.php_perfect.intellij.ddev.DdevIntegrationBundle;
import de.php_perfect.intellij.ddev.cmd.BinaryLocator;
import de.php_perfect.intellij.ddev.cmd.Runner;
import de.php_perfect.intellij.ddev.settings.DdevSettingsState;
import de.php_perfect.intellij.ddev.state.DdevStateManager;
import de.php_perfect.intellij.ddev.util.Homebrew;
import org.jetbrains.annotations.NotNull;

/**
 * Installs DDEV using Homebrew where available, and opens the official installation documentation
 * on other platforms.
 */
public final class Installers {
    public static final @NotNull String DDEV_INSTALL_DOCS = "https://ddev.readthedocs.io/en/stable/users/install/ddev-installation/";

    private Installers() {
    }

    public static void installDdev(@NotNull Project project) {
        final String brew = Homebrew.find();

        if (brew != null) {
            Runner.getInstance(project).runOnSuccess(new GeneralCommandLine(brew, "install", "ddev/ddev/ddev"),
                    DdevIntegrationBundle.message("ddev.run.installDdev"),
                    () -> ApplicationManager.getApplication().executeOnPooledThread(() -> {
                        if (!project.isDisposed()) {
                            activateInstalledDdev(project, brew);
                        }
                    }));
            return;
        }

        BrowserUtil.browse(DDEV_INSTALL_DOCS);
    }

    private static void activateInstalledDdev(@NotNull Project project, @NotNull String brewBinary) {
        final String installedDdev = Homebrew.findInstalledDdev(brewBinary);
        if (installedDdev != null && BinaryLocator.getInstance().findInPath(project) == null
                && DdevSettingsState.getConfiguredBinary(project).isEmpty()) {
            DdevSettingsState.setConfiguredBinary(project, installedDdev);
            DdevStateManager.getInstance(project).reinitialize();
            return;
        }
        // Call initialize() so PATH autodetection runs after install.
        DdevStateManager.getInstance(project).initialize();
    }
}
