package de.php_perfect.intellij.ddev.remote;

import com.intellij.openapi.project.Project;
import de.php_perfect.intellij.ddev.DescriptionChangedListener;
import de.php_perfect.intellij.ddev.cmd.Description;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

public final class DdevUploadCacheResetListener implements DescriptionChangedListener {
    private final @NotNull Project project;

    public DdevUploadCacheResetListener(@NotNull Project project) {
        this.project = project;
    }

    @Override
    public void onDescriptionChanged(@Nullable Description description) {
        if (this.project.isDisposed()) {
            return;
        }
        if (description == null || description.getStatus() != Description.Status.RUNNING) {
            DdevContainerExecutor.getInstance(this.project).clearUploadCache();
        }
    }
}
