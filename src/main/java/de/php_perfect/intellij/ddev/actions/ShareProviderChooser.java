package de.php_perfect.intellij.ddev.actions;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.popup.JBPopupFactory;
import de.php_perfect.intellij.ddev.DdevIntegrationBundle;
import de.php_perfect.intellij.ddev.cmd.DdevRunner;
import de.php_perfect.intellij.ddev.cmd.ShareManager;
import de.php_perfect.intellij.ddev.cmd.ShareProviders;
import de.php_perfect.intellij.ddev.util.DdevProjectRoot;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * Starts a share with a provider picked for this share only. A {@code null} working directory
 * targets the IDE project.
 */
public final class ShareProviderChooser {
    private ShareProviderChooser() {
    }

    public static void share(@NotNull Project project, @Nullable String workingDirectory) {
        final String projectRoot = workingDirectory != null ? workingDirectory : DdevProjectRoot.of(project);

        // Discover custom .ddev/share-providers scripts off the EDT.
        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            final List<String> providers = ShareProviders.list(projectRoot);
            ApplicationManager.getApplication().invokeLater(() -> {
                if (project.isDisposed()) {
                    return;
                }
                JBPopupFactory.getInstance()
                        .createPopupChooserBuilder(providers)
                        .setTitle(DdevIntegrationBundle.message("share.provider.popupTitle"))
                        .setItemChosenCallback(provider -> {
                            if (!project.isDisposed() && !ShareManager.getInstance(project).isSharing()
                                    && (workingDirectory != null || java.util.Objects.equals(projectRoot, DdevProjectRoot.of(project)))) {
                                DdevRunner.getInstance().share(project, projectRoot, provider);
                            }
                        })
                        .createPopup()
                        .showCenteredInCurrentWindow(project);
            });
        });
    }
}
