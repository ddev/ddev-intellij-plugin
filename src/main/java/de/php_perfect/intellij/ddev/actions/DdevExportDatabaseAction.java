package de.php_perfect.intellij.ddev.actions;

import com.intellij.openapi.fileChooser.FileChooserFactory;
import com.intellij.openapi.fileChooser.FileSaverDescriptor;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFileWrapper;
import de.php_perfect.intellij.ddev.DdevIntegrationBundle;
import de.php_perfect.intellij.ddev.cmd.DdevRunner;
import org.jetbrains.annotations.NotNull;

import java.nio.file.Path;
import java.util.function.BinaryOperator;

public final class DdevExportDatabaseAction extends DdevDatabaseAction {
    @Override
    protected void run(@NotNull Project project) {
        final FileSaverDescriptor descriptor = new FileSaverDescriptor(
                dialogTitle(),
                DdevIntegrationBundle.message("dialog.exportDatabase.description")
        );

        final VirtualFileWrapper fileWrapper = FileChooserFactory.getInstance()
                .createSaveFileDialog(descriptor, project)
                .save((Path) null, "db.sql.gz");

        if (fileWrapper != null) {
            exportSelectedFile(project, fileWrapper.getFile().getAbsolutePath());
        }
    }

    static void exportSelectedFile(@NotNull Project project, @NotNull String filePath) {
        resolveCommandPath(project, filePath, dialogTitle(),
                commandPath -> DdevRunner.getInstance().exportDatabase(project, commandPath));
    }

    static void exportSelectedFile(@NotNull Project project, @NotNull String filePath, boolean wslProject,
                                   @NotNull BinaryOperator<String> pathMapper) {
        resolveCommandPath(project, filePath, project.getBasePath(),
                dialogTitle(), wslProject, pathMapper,
                commandPath -> DdevRunner.getInstance().exportDatabase(project, commandPath));
    }

    private static @NotNull String dialogTitle() {
        return DdevIntegrationBundle.message("dialog.exportDatabase.title");
    }
}
