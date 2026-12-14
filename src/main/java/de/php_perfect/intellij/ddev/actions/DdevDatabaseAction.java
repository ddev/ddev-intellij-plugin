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
import org.jetbrains.annotations.Nullable;

import java.util.function.Consumer;

/**
 * Base class for actions that require the current project's DDEV database container to be running.
 */
abstract class DdevDatabaseAction extends DdevRunAction {
    @Override
    protected boolean isActive(@NotNull Project project) {
        return runningDatabaseInfo(project) != null;
    }

    static @Nullable DatabaseInfo runningDatabaseInfo(@NotNull Project project) {
        final State state = DdevStateManager.getInstance(project).getState();

        if (!state.isAvailable() || !state.isConfigured()) {
            return null;
        }

        final Description description = state.getDescription();
        if (description == null || description.getStatus() != Description.Status.RUNNING) {
            return null;
        }

        final var services = description.getServices();
        final var db = services.get("db");
        if (services.containsKey("db") && (db == null || !db.isTerminalAvailable())) {
            return null;
        }

        final DatabaseInfo databaseInfo = description.getDatabaseInfo();
        return databaseInfo != null && databaseInfo.type() != null ? databaseInfo : null;
    }

    static void resolveCommandPath(@NotNull Project project, @NotNull String filePath,
                                   @NotNull String errorTitle, @NotNull Consumer<String> onResolved) {
        final String basePath = project.getBasePath();
        if (!WslAware.isWslPath(basePath)) {
            onResolved.accept(filePath);
            return;
        }
        WslAware.mapCommandPathAsync(filePath, basePath,
                mappedPath -> deliverCommandPath(project, mappedPath, errorTitle, onResolved));
    }

    static void deliverCommandPath(@NotNull Project project, @Nullable String mappedPath,
                                   @NotNull String errorTitle, @NotNull Consumer<String> onResolved) {
        if (project.isDisposed()) {
            return;
        }
        if (mappedPath == null) {
            Messages.showErrorDialog(project, DdevIntegrationBundle.message("database.unmappedFile"), errorTitle);
            return;
        }
        onResolved.accept(mappedPath);
    }
}
