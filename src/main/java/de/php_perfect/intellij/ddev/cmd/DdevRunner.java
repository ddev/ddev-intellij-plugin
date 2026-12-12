package de.php_perfect.intellij.ddev.cmd;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.project.Project;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;

public interface DdevRunner {

    void start(@NotNull Project project);

    void restart(@NotNull Project project);

    void stop(@NotNull Project project);

    void powerOff(@NotNull Project project);

    void delete(@NotNull Project project);

    void share(@NotNull Project project);

    void config(@NotNull Project project);

    void startProject(@NotNull Project project, @NotNull String projectName, @Nullable Runnable afterCompletion);

    void stopProject(@NotNull Project project, @NotNull String projectName, @Nullable Runnable afterCompletion);

    void restartProject(@NotNull Project project, @NotNull String projectName, @Nullable Runnable afterCompletion);

    void stopProjects(@NotNull Project project, @NotNull List<String> projectNames, @Nullable Runnable afterCompletion);

    void deleteProject(@NotNull Project project, @NotNull String projectName, @Nullable String workingDirectory,
                       @Nullable Runnable afterCompletion);

    static DdevRunner getInstance() {
        return ApplicationManager.getApplication().getService(DdevRunner.class);
    }
}
