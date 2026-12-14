package de.php_perfect.intellij.ddev.actions;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.Messages;
import de.php_perfect.intellij.ddev.DdevIntegrationBundle;
import de.php_perfect.intellij.ddev.cmd.DatabaseInfo;
import de.php_perfect.intellij.ddev.cmd.Description;
import de.php_perfect.intellij.ddev.cmd.wsl.WslAware;
import de.php_perfect.intellij.ddev.state.DdevStateManager;
import de.php_perfect.intellij.ddev.state.State;
import org.jetbrains.annotations.NotNull;

import java.util.function.BinaryOperator;
import java.util.function.Consumer;

/**
 * Base class for actions that require the current project's DDEV database container to be running.
 */
abstract class DdevDatabaseAction extends DdevRunAction {
    @Override
    protected boolean isActive(@NotNull Project project) {
        final State state = DdevStateManager.getInstance(project).getState();

        if (!state.isAvailable() || !state.isConfigured()) {
            return false;
        }

        final Description description = state.getDescription();
        if (description == null || description.getStatus() != Description.Status.RUNNING) {
            return false;
        }

        final var services = description.getServices();
        final var db = services.get("db");
        if (services.containsKey("db") && (db == null || !db.isTerminalAvailable())) {
            return false;
        }

        final DatabaseInfo databaseInfo = description.getDatabaseInfo();
        return databaseInfo != null && databaseInfo.type() != null;
    }

    static void resolveCommandPath(@NotNull Project project, @NotNull String filePath,
                                   @NotNull String errorTitle, @NotNull Consumer<String> onResolved) {
        final String basePath = project.getBasePath();
        resolveCommandPath(project, filePath, basePath, errorTitle, WslAware.isWslPath(basePath),
                WslAware::toCommandPath, onResolved);
    }

    static void resolveCommandPath(@NotNull Project project, @NotNull String filePath, String projectRoot,
                                   @NotNull String errorTitle, boolean wslProject,
                                   @NotNull BinaryOperator<String> pathMapper,
                                   @NotNull Consumer<String> onResolved) {
        if (!wslProject) {
            onResolved.accept(filePath);
            return;
        }
        WslAware.mapCommandPathAsync(filePath, projectRoot, pathMapper, mappedPath -> {
            if (project.isDisposed()) {
                return;
            }
            if (mappedPath == null) {
                Messages.showErrorDialog(project, DdevIntegrationBundle.message("database.unmappedFile"), errorTitle);
                return;
            }
            onResolved.accept(mappedPath);
        });
    }
}
