package de.php_perfect.intellij.ddev.actions;

import com.intellij.openapi.fileChooser.FileChooserFactory;
import com.intellij.openapi.fileChooser.FileSaverDescriptor;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.Messages;
import com.intellij.openapi.vfs.VirtualFileWrapper;
import de.php_perfect.intellij.ddev.DdevIntegrationBundle;
import de.php_perfect.intellij.ddev.cmd.DatabaseDumpFormat;
import de.php_perfect.intellij.ddev.cmd.DdevRunner;
import de.php_perfect.intellij.ddev.state.DdevStateManager;
import org.jetbrains.annotations.NotNull;

import java.nio.file.Path;

public final class DdevExportDatabaseAction extends DdevDatabaseAction {
    @Override
    protected void run(@NotNull Project project) {
        final FileSaverDescriptor descriptor = new FileSaverDescriptor(
                DdevIntegrationBundle.message("dialog.exportDatabase.title"),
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
        if (DatabaseDumpFormat.exportCompressionFlag(filePath, DdevStateManager.getInstance(project).getState().getDdevVersion()) == null) {
            Messages.showErrorDialog(
                    project,
                    DdevIntegrationBundle.message("database.unsupportedExportFile"),
                    DdevIntegrationBundle.message("dialog.exportDatabase.title")
            );
            return;
        }
        DdevRunner.getInstance().exportDatabase(project, filePath);
    }
}
