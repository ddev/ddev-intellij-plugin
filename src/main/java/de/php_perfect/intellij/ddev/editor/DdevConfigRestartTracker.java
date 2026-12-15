package de.php_perfect.intellij.ddev.editor;

import com.intellij.openapi.Disposable;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.fileEditor.FileDocumentManagerListener;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.io.FileUtil;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.ui.EditorNotifications;
import de.php_perfect.intellij.ddev.DescriptionChangedListener;
import de.php_perfect.intellij.ddev.cmd.Description;
import de.php_perfect.intellij.ddev.state.DdevStateManager;
import de.php_perfect.intellij.ddev.state.State;
import de.php_perfect.intellij.ddev.util.DdevProjectRoot;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Tracks whether a {@code .ddev/} configuration file has been saved while the project is running
 * so open {@code .ddev/} editors can offer a one-click DDEV restart banner.
 */
@Service(Service.Level.PROJECT)
public final class DdevConfigRestartTracker implements Disposable {
    private final @NotNull Project project;
    private final @NotNull AtomicBoolean restartRequired = new AtomicBoolean(false);

    public DdevConfigRestartTracker(@NotNull Project project) {
        this.project = project;

        ApplicationManager.getApplication().getMessageBus().connect(this).subscribe(
                FileDocumentManagerListener.TOPIC,
                new FileDocumentManagerListener() {
                    @Override
                    public void beforeDocumentSaving(@NotNull Document document) {
                        onFileSaved(FileDocumentManager.getInstance().getFile(document));
                    }
                }
        );

        project.getMessageBus().connect(this).subscribe(
                DescriptionChangedListener.DESCRIPTION_CHANGED,
                this::onDescriptionChanged
        );
    }

    public static @NotNull DdevConfigRestartTracker getInstance(@NotNull Project project) {
        return project.getService(DdevConfigRestartTracker.class);
    }

    public boolean isRestartRequired() {
        return this.restartRequired.get();
    }

    public boolean isProjectRunning() {
        if (this.project.isDisposed()) {
            return false;
        }
        final State state = DdevStateManager.getInstance(this.project).getState();
        final Description description = state.getDescription();
        return state.isAvailable() && state.isConfigured()
                && description != null && description.getStatus() == Description.Status.RUNNING;
    }

    public void clearRestartRequired() {
        if (this.restartRequired.compareAndSet(true, false)) {
            this.updateNotifications();
        }
    }

    void onFileSaved(@Nullable VirtualFile file) {
        if (file == null || this.project.isDisposed()) {
            return;
        }
        if (isDdevConfigFile(DdevProjectRoot.of(this.project), file.getPath()) && this.isProjectRunning()) {
            if (this.restartRequired.compareAndSet(false, true)) {
                this.updateNotifications();
            }
        }
    }

    void onDescriptionChanged(@Nullable Description description) {
        if (description == null || description.getStatus() != Description.Status.RUNNING) {
            this.clearRestartRequired();
        }
    }

    private void updateNotifications() {
        if (!this.project.isDisposed()) {
            EditorNotifications.getInstance(this.project).updateAllNotifications();
        }
    }

    static boolean isDdevConfigFile(@Nullable String projectRoot, @Nullable String filePath) {
        if (projectRoot == null || projectRoot.isBlank() || filePath == null || filePath.isBlank()) {
            return false;
        }
        String normalizedRoot = FileUtil.toSystemIndependentName(projectRoot);
        while (normalizedRoot.endsWith("/")) {
            normalizedRoot = normalizedRoot.substring(0, normalizedRoot.length() - 1);
        }
        final String ddevPrefix = normalizedRoot + "/.ddev/";
        final String normalizedFile = FileUtil.toSystemIndependentName(filePath);
        if (!normalizedFile.startsWith(ddevPrefix)) {
            return false;
        }
        final String relative = normalizedFile.substring(ddevPrefix.length());
        if (relative.isEmpty() || relative.startsWith("db_snapshots/")) {
            return false;
        }
        final int lastSlash = relative.lastIndexOf('/');
        final String fileName = lastSlash >= 0 ? relative.substring(lastSlash + 1) : relative;
        return !".gitignore".equals(fileName) && !fileName.startsWith(".ddev-");
    }

    @Override
    public void dispose() {
        this.restartRequired.set(false);
    }
}
