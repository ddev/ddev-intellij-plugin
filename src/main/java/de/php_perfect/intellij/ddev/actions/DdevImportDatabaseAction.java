package de.php_perfect.intellij.ddev.actions;

import com.intellij.openapi.fileChooser.FileChooser;
import com.intellij.openapi.fileChooser.FileChooserDescriptor;
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.MessageDialogBuilder;
import com.intellij.openapi.ui.Messages;
import com.intellij.openapi.vfs.VirtualFile;
import de.php_perfect.intellij.ddev.DdevIntegrationBundle;
import de.php_perfect.intellij.ddev.cmd.DatabaseDumpFormat;
import de.php_perfect.intellij.ddev.cmd.DdevRunner;
import de.php_perfect.intellij.ddev.cmd.wsl.WslAware;
import de.php_perfect.intellij.ddev.state.DdevStateManager;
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
        confirmAndImport(project, filePath, WslAware.isWslPath(project.getBasePath()), WslAware::toCommandPath);
    }

    static void confirmAndImport(@NotNull Project project, @NotNull String filePath, boolean wslProject,
                                 @NotNull BinaryOperator<String> pathMapper) {
        if (!DatabaseDumpFormat.isSupportedImportFile(filePath, DdevStateManager.getInstance(project).getState().getDdevVersion())) {
            Messages.showErrorDialog(
                    project,
                    DdevIntegrationBundle.message("database.unsupportedImportFile"),
                    DdevIntegrationBundle.message("dialog.importDatabase.title")
            );
            return;
        }
        if (!wslProject) {
            showImportConfirmation(project, filePath);
            return;
        }
        WslAware.mapCommandPathAsync(filePath, project.getBasePath(), pathMapper, mappedPath -> {
            if (project.isDisposed()) {
                return;
            }
            if (mappedPath == null) {
                Messages.showErrorDialog(
                        project,
                        DdevIntegrationBundle.message("database.unmappedFile"),
                        DdevIntegrationBundle.message("ddev.run.importDatabase")
                );
                return;
            }
            showImportConfirmation(project, filePath);
        });
    }

    private static void showImportConfirmation(@NotNull Project project, @NotNull String filePath) {
        final String title = DdevIntegrationBundle.message("dialog.importDatabase.confirm.title");
        final String message = DdevIntegrationBundle.message("dialog.importDatabase.confirm.message", filePath);
        if (MessageDialogBuilder.yesNo(title, message).ask(project)) {
            DdevRunner.getInstance().importDatabase(project, filePath);
        }
    }
}
