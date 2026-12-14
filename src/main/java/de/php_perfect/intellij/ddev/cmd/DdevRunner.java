package de.php_perfect.intellij.ddev.cmd;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.project.Project;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

public interface DdevRunner {

    void start(@NotNull Project project);

    void restart(@NotNull Project project);

    void restart(@NotNull Project project, @Nullable Runnable afterSuccess);

    void stop(@NotNull Project project);

    void powerOff(@NotNull Project project);

    void delete(@NotNull Project project);

    void share(@NotNull Project project);

    void config(@NotNull Project project);

    void createSnapshot(@NotNull Project project);

    void restoreSnapshot(@NotNull Project project, @NotNull String snapshotName);

    void deleteSnapshot(@NotNull Project project, @NotNull String snapshotName);

    void clearSnapshots(@NotNull Project project);

    void importDatabase(@NotNull Project project, @NotNull String filePath);

    void exportDatabase(@NotNull Project project, @NotNull String filePath);

    /**
     * Runs one of DDEV's host commands, such as {@code ddev tableplus} or {@code ddev dbeaver}.
     */
    void runHostCommand(@NotNull Project project, @NotNull String command);

    void installAddOn(@NotNull Project project, @NotNull String addOnName, @Nullable Runnable afterSuccess);

    static DdevRunner getInstance() {
        return ApplicationManager.getApplication().getService(DdevRunner.class);
    }
}
