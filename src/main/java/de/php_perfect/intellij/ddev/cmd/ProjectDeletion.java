package de.php_perfect.intellij.ddev.cmd;

import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.Messages;
import com.intellij.openapi.util.io.FileUtil;
import de.php_perfect.intellij.ddev.DdevIntegrationBundle;
import de.php_perfect.intellij.ddev.state.DdevStateManager;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.List;

/** A name can be re-registered against a different checkout while a confirmation is open. */
final class ProjectDeletion {
    private ProjectDeletion() {
    }

    static void run(@NotNull Project project, @NotNull String name, @Nullable String root,
                    @NotNull GeneralCommandLine command, @NotNull String title, @NotNull Runnable success) {
        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            if (project.isDisposed()) {
                return;
            }
            final String binary = command.getExePath();
            if (stillRegistered(project, binary, name, root) && !project.isDisposed()
                    && binary.equals(DdevStateManager.getInstance(project).getState().getDdevBinary())) {
                Runner.getInstance(project).runOnSuccess(command, title, success);
                return;
            }
            ApplicationManager.getApplication().invokeLater(() -> Messages.showErrorDialog(project,
                    DdevIntegrationBundle.message("deleteProject.targetChanged", name), title), project.getDisposed());
        });
    }

    static boolean stillRegistered(@NotNull Project project, @NotNull String binary,
                                   @NotNull String name, @Nullable String root) {
        if (name.isBlank() || root == null || root.isBlank()) {
            return false;
        }
        try {
            final List<DdevProject> entries = Ddev.getInstance().listProjects(binary, project).stream()
                    .filter(item -> name.equalsIgnoreCase(item.getName())).toList();
            if (entries.size() != 1 || !name.equals(entries.getFirst().getName())) {
                return false;
            }
            final String actual = entries.getFirst().getAppRoot();
            return actual != null && !actual.isBlank()
                    && (FileUtil.pathsEqual(root, actual) || Files.isSameFile(Path.of(root), Path.of(actual)));
        } catch (CommandFailedException | IOException | InvalidPathException exception) {
            return false;
        }
    }
}
