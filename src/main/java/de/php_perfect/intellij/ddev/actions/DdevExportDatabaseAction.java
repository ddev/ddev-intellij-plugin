package de.php_perfect.intellij.ddev.actions;

import com.intellij.openapi.fileChooser.FileChooserFactory;
import com.intellij.openapi.fileChooser.FileSaverDescriptor;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFileWrapper;
import de.php_perfect.intellij.ddev.DdevIntegrationBundle;
import de.php_perfect.intellij.ddev.cmd.DatabaseTarget;
import de.php_perfect.intellij.ddev.cmd.DdevRunner;
import org.jetbrains.annotations.NotNull;

import java.nio.file.Path;

public final class DdevExportDatabaseAction extends DdevDatabaseAction {
    @Override
    protected void run(@NotNull Project project) {
        final String title = DdevIntegrationBundle.message("dialog.exportDatabase.title");
        final DatabaseTarget target = DatabaseTarget.current(project, title);
        if (target == null) {
            return;
        }
        final FileSaverDescriptor descriptor = new FileSaverDescriptor(
                title,
                DdevIntegrationBundle.message("dialog.exportDatabase.description")
        );

        final VirtualFileWrapper fileWrapper = FileChooserFactory.getInstance()
                .createSaveFileDialog(descriptor, project)
                .save((Path) null, "db.sql.gz");

        if (fileWrapper != null && target.verify(project, title)) {
            DdevRunner.getInstance().exportDatabase(project, target, fileWrapper.getFile().getAbsolutePath());
        }
    }
}
