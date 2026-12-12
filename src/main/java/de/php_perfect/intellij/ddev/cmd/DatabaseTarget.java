package de.php_perfect.intellij.ddev.cmd;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.MessageDialogBuilder;
import com.intellij.openapi.ui.Messages;
import de.php_perfect.intellij.ddev.DdevIntegrationBundle;
import de.php_perfect.intellij.ddev.settings.DdevSettingsState;
import de.php_perfect.intellij.ddev.state.DdevStateManager;
import de.php_perfect.intellij.ddev.state.State;
import de.php_perfect.intellij.ddev.util.DdevProjectRoot;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;

/** Bind a database operation to the checkout presented to the user, including across modal dialogs. */
public record DatabaseTarget(@NotNull String root, @NotNull String binary, boolean currentProject,
                             @Nullable String name, @NotNull DdevProjectFiles.ConfigIdentity config) {
    public static @Nullable DatabaseTarget capture(@NotNull Project project, @Nullable String directory) {
        final String root = directory == null ? DdevProjectRoot.of(project) : directory;
        final State state = DdevStateManager.getInstance(project).getState();
        final String binary = state.getDdevBinary();
        if (root == null || root.isBlank() || binary == null || binary.isBlank()) {
            return null;
        }
        try {
            final DdevProjectFiles.ConfigIdentity config = DdevProjectFiles.identity(Path.of(root));
            if (config == null) {
                return null;
            }
            final Description description = directory == null ? state.getDescription() : null;
            return new DatabaseTarget(root, binary, directory == null,
                    description == null ? null : description.getName(), config);
        } catch (IOException | InvalidPathException | DirectoryIteratorException ignored) {
            // DDEV walks up to a parent project when the local configuration disappears.
            return null;
        }
    }

    public boolean unchanged(@NotNull Project project) {
        if (project.isDisposed()) {
            return false;
        }
        // Do not redirect the cache to a parent when canceling a stale operation.
        final String base = project.getBasePath();
        if (this.currentProject && (base == null || !this.root.equals(DdevProjectRoot.find(base)))) {
            return false;
        }
        return this.equals(capture(project, this.currentProject ? null : this.root));
    }

    public static @Nullable DatabaseTarget current(@NotNull Project project, @NotNull String title) {
        final DatabaseTarget target = capture(project, null);
        if (target == null) {
            warn(project, title);
        }
        return target;
    }

    public boolean confirm(@NotNull Project project, @NotNull String title, @NotNull String message) {
        final String location = this.name == null ? this.root : this.name + "\n" + this.root;
        if (!MessageDialogBuilder.yesNo(title, message + "\n\n" + location).ask(project)) {
            return false;
        }
        return this.verify(project, title);
    }

    public boolean verify(@NotNull Project project, @NotNull String title) {
        if (this.unchanged(project)) {
            return true;
        }
        warn(project, title);
        return false;
    }

    public static void warn(@NotNull Project project, @NotNull String title) {
        if (!project.isDisposed()) {
            Messages.showErrorDialog(project, DdevIntegrationBundle.message("database.targetChanged"), title);
        }
    }

    public record DeleteOptions(boolean omitSnapshot, boolean deleteFolder) {
        public static @NotNull DeleteOptions from(@NotNull Project project) {
            final DdevSettingsState settings = DdevSettingsState.getInstance(project);
            return new DeleteOptions(settings.omitSnapshotOnDelete, settings.deleteDdevFolderOnDelete);
        }
    }
}
