package de.php_perfect.intellij.ddev.cmd;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.project.Project;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

public interface DdevRunner {

    void start(@NotNull Project project);

    void restart(@NotNull Project project);

    void stop(@NotNull Project project);

    void powerOff(@NotNull Project project);

    void delete(@NotNull Project project);

    void share(@NotNull Project project);

    void share(@NotNull Project project, @Nullable String provider);

    void stopShare(@NotNull Project project);

    void config(@NotNull Project project);

    void createSnapshot(@NotNull Project project);

    void restoreSnapshot(@NotNull Project project, @NotNull String snapshotName);

    void clearSnapshots(@NotNull Project project);

    void importDatabase(@NotNull Project project, @NotNull String filePath);

    void exportDatabase(@NotNull Project project, @NotNull String filePath);

    static DdevRunner getInstance() {
        return ApplicationManager.getApplication().getService(DdevRunner.class);
    }
}
