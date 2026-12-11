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

    void delete(@NotNull Project project, @NotNull DatabaseTarget target, @NotNull DatabaseTarget.DeleteOptions options);

    void share(@NotNull Project project);

    void config(@NotNull Project project);

    void createSnapshot(@NotNull Project project);

    void createSnapshot(@NotNull Project project, @Nullable String workingDirectory);

    void restoreSnapshot(@NotNull Project project, @NotNull DatabaseTarget target, @NotNull Snapshot snapshot);

    void deleteSnapshot(@NotNull Project project, @NotNull DatabaseTarget target, @NotNull Snapshot snapshot);

    void clearSnapshots(@NotNull Project project);

    void clearSnapshots(@NotNull Project project, @NotNull DatabaseTarget target, @Nullable Runnable afterCompletion);

    void importDatabase(@NotNull Project project, @NotNull String filePath);

    void importDatabase(@NotNull Project project, @NotNull DatabaseTarget target, @NotNull String filePath);

    void exportDatabase(@NotNull Project project, @NotNull DatabaseTarget target, @NotNull String filePath);

    /**
     * Runs one of DDEV's host commands, such as {@code ddev tableplus}, for the project in {@code workingDirectory}.
     */
    void runHostCommand(@NotNull Project project, @Nullable String workingDirectory, @NotNull String command);

    void installAddOn(@NotNull Project project, @NotNull DatabaseTarget target, @NotNull String addOnName,
                      @Nullable Runnable afterCompletion);

    void restartDatabaseProject(@NotNull Project project, @NotNull DatabaseTarget target, @Nullable Runnable afterCompletion);

    void deleteProject(@NotNull Project project, @NotNull String projectName, @Nullable String workingDirectory,
                       @Nullable Runnable afterCompletion);

    static DdevRunner getInstance() {
        return ApplicationManager.getApplication().getService(DdevRunner.class);
    }
}
