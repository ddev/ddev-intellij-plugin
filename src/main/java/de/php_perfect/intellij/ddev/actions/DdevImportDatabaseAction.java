package de.php_perfect.intellij.ddev.actions;

import com.intellij.openapi.fileChooser.FileChooser;
import com.intellij.openapi.fileChooser.FileChooserDescriptor;
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.MessageDialogBuilder;
import com.intellij.openapi.vfs.VirtualFile;
import de.php_perfect.intellij.ddev.DdevIntegrationBundle;
import de.php_perfect.intellij.ddev.cmd.DdevRunner;
import org.jetbrains.annotations.NotNull;

import java.util.function.BinaryOperator;

public final class DdevImportDatabaseAction extends DdevDatabaseAction {
    @Override
    protected void run(@NotNull Project project) {
        final FileChooserDescriptor descriptor = FileChooserDescriptorFactory.singleFile()
                .withTitle(DdevIntegrationBundle.message("dialog.importDatabase.title"))
                .withDescription(DdevIntegrationBundle.message("dialog.importDatabase.description"));

        final VirtualFile file = FileChooser.chooseFile(descriptor, project, null);

        if (file != null) {
            confirmAndImport(project, file.getPath());
        }
    }

    static void confirmAndImport(@NotNull Project project, @NotNull String filePath) {
        resolveCommandPath(project, filePath, DdevIntegrationBundle.message("dialog.importDatabase.title"),
                commandPath -> showImportConfirmation(project, filePath, commandPath));
    }

    static void confirmAndImport(@NotNull Project project, @NotNull String filePath, boolean wslProject,
                                 @NotNull BinaryOperator<String> pathMapper) {
        resolveCommandPath(project, filePath, project.getBasePath(),
                DdevIntegrationBundle.message("dialog.importDatabase.title"), wslProject, pathMapper,
                commandPath -> showImportConfirmation(project, filePath, commandPath));
    }

    private static void showImportConfirmation(@NotNull Project project, @NotNull String displayPath,
                                               @NotNull String commandPath) {
        final String title = DdevIntegrationBundle.message("dialog.importDatabase.confirm.title");
        final String message = DdevIntegrationBundle.message("dialog.importDatabase.confirm.message", displayPath);
        if (MessageDialogBuilder.yesNo(title, message).ask(project)) {
            DdevRunner.getInstance().importDatabase(project, commandPath);
        }
    }
}
