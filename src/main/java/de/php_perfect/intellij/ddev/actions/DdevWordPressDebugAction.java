package de.php_perfect.intellij.ddev.actions;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.Messages;
import com.intellij.openapi.vfs.LocalFileSystem;
import de.php_perfect.intellij.ddev.DdevIntegrationBundle;
import de.php_perfect.intellij.ddev.notification.DdevNotifier;
import de.php_perfect.intellij.ddev.util.DdevProjectRoot;
import de.php_perfect.intellij.ddev.wordpress.WordPressConfigManager;
import org.jetbrains.annotations.NotNull;

import java.io.IOException;
import java.nio.file.Path;

abstract class DdevWordPressDebugAction extends DdevRunAction {
    private final @NotNull WordPressConfigManager.DebugMode mode;

    DdevWordPressDebugAction(@NotNull WordPressConfigManager.DebugMode mode) {
        this.mode = mode;
    }

    @Override
    protected void run(@NotNull Project project) {
        final String basePath = DdevProjectRoot.of(project);

        if (basePath == null) {
            return;
        }

        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            try {
                final WordPressConfigManager.UpdateResult result = WordPressConfigManager.setDebugMode(
                        project, Path.of(basePath), WordPressConfigManager.docroot(project), this.mode);
                LocalFileSystem.getInstance().refreshAndFindFileByNioFile(result.config());
                if (result.removedDdevGenerated()) {
                    DdevNotifier.getInstance(project).notifyWordPressConfigOwnershipTaken();
                }
            } catch (IOException exception) {
                ApplicationManager.getApplication().invokeLater(() -> Messages.showErrorDialog(
                        project,
                        DdevIntegrationBundle.message("wordpress.debug.failed.message", exception.getMessage()),
                        DdevIntegrationBundle.message("wordpress.debug.failed.title")
                ), project.getDisposed());
            }
        });
    }

    @Override
    protected boolean isActive(@NotNull Project project) {
        final String basePath = DdevProjectRoot.of(project);
        if (basePath == null) {
            return false;
        }

        try {
            final Path root = Path.of(basePath);
            final String docroot = WordPressConfigManager.docroot(project);
            if (WordPressConfigManager.isBedrock(root, docroot)
                    || WordPressConfigManager.findFile(root, docroot, "wp-config.php") == null) {
                return false;
            }
            final WordPressConfigManager.DebugState state = WordPressConfigManager.readDebugState(project, root, docroot);
            return state != null && this.isApplicable(state);
        } catch (IOException exception) {
            return false;
        }
    }

    protected abstract boolean isApplicable(@NotNull WordPressConfigManager.DebugState state);
}
