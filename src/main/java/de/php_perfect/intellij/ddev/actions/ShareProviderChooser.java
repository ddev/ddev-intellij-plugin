package de.php_perfect.intellij.ddev.actions;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.popup.JBPopupFactory;
import de.php_perfect.intellij.ddev.DdevIntegrationBundle;
import de.php_perfect.intellij.ddev.cmd.DdevRunner;
import de.php_perfect.intellij.ddev.cmd.ShareManager;
import de.php_perfect.intellij.ddev.cmd.ShareProviders;
import de.php_perfect.intellij.ddev.util.DdevProjectRoot;
import org.jetbrains.annotations.NotNull;

import java.util.List;

/**
 * Lets the user pick a DDEV share provider for a single share session.
 */
public final class ShareProviderChooser {
    private ShareProviderChooser() {
    }

    public static void share(@NotNull Project project) {
        final String basePath = project.getBasePath();

        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            final String projectRoot = basePath == null ? null : DdevProjectRoot.find(basePath);
            final List<String> providers = ShareProviders.list(projectRoot);
            ApplicationManager.getApplication().invokeLater(() -> {
                if (project.isDisposed() || ShareManager.getInstance(project).isSharing()) {
                    return;
                }
                JBPopupFactory.getInstance()
                        .createPopupChooserBuilder(providers)
                        .setTitle(DdevIntegrationBundle.message("share.provider.popupTitle"))
                        .setItemChosenCallback(provider -> {
                            if (!project.isDisposed() && !ShareManager.getInstance(project).isSharing()) {
                                DdevRunner.getInstance().share(project, provider);
                            }
                        })
                        .createPopup()
                        .showCenteredInCurrentWindow(project);
            }, ModalityState.nonModal());
        });
    }
}
