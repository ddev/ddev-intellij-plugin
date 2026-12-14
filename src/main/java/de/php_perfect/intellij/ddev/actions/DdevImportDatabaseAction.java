package de.php_perfect.intellij.ddev.actions;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.fileChooser.FileChooser;
import com.intellij.openapi.fileChooser.FileChooserDescriptor;
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory;
import com.intellij.openapi.progress.EmptyProgressIndicator;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.MessageDialogBuilder;
import com.intellij.openapi.ui.Messages;
import com.intellij.openapi.vfs.VirtualFile;
import de.php_perfect.intellij.ddev.DdevIntegrationBundle;
import de.php_perfect.intellij.ddev.cmd.DdevRunner;
import de.php_perfect.intellij.ddev.cmd.wsl.WslAware;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.function.BiFunction;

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
                                 @NotNull BiFunction<String, String, @Nullable String> pathMapper) {
        if (!wslProject) {
            showImportConfirmation(project, filePath);
            return;
        }
        final String basePath = project.getBasePath();
        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            final String[] mappedPath = new String[1];
            ProgressManager.getInstance().runProcess(
                    () -> mappedPath[0] = pathMapper.apply(filePath, basePath),
                    new EmptyProgressIndicator()
            );
            ApplicationManager.getApplication().invokeLater(() -> {
                if (project.isDisposed()) {
                    return;
                }
                if (mappedPath[0] == null) {
                    Messages.showErrorDialog(
                            project,
                            DdevIntegrationBundle.message("database.unmappedFile"),
                            DdevIntegrationBundle.message("ddev.run.importDatabase")
                    );
                    return;
                }
                showImportConfirmation(project, filePath);
            }, ModalityState.nonModal());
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
