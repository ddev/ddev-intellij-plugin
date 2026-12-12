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

    void config(@NotNull Project project);

    void enableXdebug(@NotNull Project project);

    void enableXdebug(@NotNull Project project, @Nullable String workingDirectory, @Nullable Runnable afterCompletion);

    void disableXdebug(@NotNull Project project);

    void disableXdebug(@NotNull Project project, @Nullable String workingDirectory, @Nullable Runnable afterCompletion);

    void mutagenReset(@NotNull Project project);

    void mutagenReset(@NotNull Project project, @Nullable String workingDirectory, @Nullable Runnable afterCompletion);

    void deleteImages(@NotNull Project project);

    /**
     * Deletes the Docker images of previous DDEV versions. DDEV is powered off first, because
     * containers of running projects still use those images, and the running projects are started
     * again afterwards.
     */
    void freeUpDiskSpace(@NotNull Project project);

    void installAddOn(@NotNull Project project, @NotNull String addOnName);

    void installAddOn(@NotNull Project project, @Nullable String workingDirectory, @NotNull String addOnName,
                      @Nullable Runnable afterCompletion);

    void removeAddOn(@NotNull Project project, @NotNull String addOnName);

    void removeAddOn(@NotNull Project project, @Nullable String workingDirectory, @NotNull String addOnName,
                     @Nullable Runnable afterCompletion);

    void renameProject(@NotNull Project project, @Nullable String workingDirectory, @NotNull String currentName,
                       @NotNull String newName, @Nullable Runnable afterCompletion);

    void updateConfig(@NotNull Project project, @NotNull String... configArguments);

    void updateConfig(@NotNull Project project, @Nullable String workingDirectory, @Nullable Runnable afterCompletion,
                      @NotNull String... configArguments);

    static DdevRunner getInstance() {
        return ApplicationManager.getApplication().getService(DdevRunner.class);
    }
}
