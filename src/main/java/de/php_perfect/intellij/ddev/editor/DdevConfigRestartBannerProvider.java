package de.php_perfect.intellij.ddev.editor;

import com.intellij.openapi.fileEditor.FileEditor;
import com.intellij.openapi.project.DumbAware;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.ui.EditorNotificationPanel;
import com.intellij.ui.EditorNotificationProvider;
import de.php_perfect.intellij.ddev.DdevIntegrationBundle;
import de.php_perfect.intellij.ddev.cmd.DdevRunner;
import de.php_perfect.intellij.ddev.util.DdevProjectRoot;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.*;
import java.util.function.Function;

/**
 * Displays an editor notification banner on {@code .ddev/} configuration files after they are saved
 * while DDEV is running, allowing the user to restart DDEV directly.
 */
public final class DdevConfigRestartBannerProvider implements EditorNotificationProvider, DumbAware {
    @Override
    public @Nullable Function<? super @NotNull FileEditor, ? extends @Nullable JComponent> collectNotificationData(
            @NotNull Project project,
            @NotNull VirtualFile file
    ) {
        if (!DdevConfigRestartTracker.isDdevConfigFile(DdevProjectRoot.of(project), file.getPath())) {
            return null;
        }

        final DdevConfigRestartTracker tracker = DdevConfigRestartTracker.getInstance(project);
        if (!tracker.isRestartRequired() || !tracker.isProjectRunning()) {
            return null;
        }

        return fileEditor -> createBanner(project, fileEditor, tracker);
    }

    private static @NotNull EditorNotificationPanel createBanner(
            @NotNull Project project,
            @NotNull FileEditor fileEditor,
            @NotNull DdevConfigRestartTracker tracker
    ) {
        final EditorNotificationPanel panel = new EditorNotificationPanel(fileEditor, EditorNotificationPanel.Status.Info);
        panel.setText(DdevIntegrationBundle.message("banner.ddevConfigRestart.text"));
        panel.createActionLabel(DdevIntegrationBundle.message("banner.ddevConfigRestart.restart"), () -> {
            tracker.clearRestartRequired();
            DdevRunner.getInstance().restart(project);
        });
        panel.createActionLabel(DdevIntegrationBundle.message("banner.ddevConfigRestart.dismiss"), tracker::clearRestartRequired);
        return panel;
    }
}
