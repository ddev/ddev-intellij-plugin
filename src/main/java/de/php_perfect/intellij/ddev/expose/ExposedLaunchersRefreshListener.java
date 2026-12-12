package de.php_perfect.intellij.ddev.expose;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.project.Project;
import de.php_perfect.intellij.ddev.DescriptionChangedListener;
import de.php_perfect.intellij.ddev.StateInitializedListener;
import de.php_perfect.intellij.ddev.cmd.Description;
import de.php_perfect.intellij.ddev.state.State;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Rewrites exposed command launchers on disk once DDEV state or description becomes available so
 * terminals opened during startup pick up the resolved binary, project name, and {@code --quiet}
 * support without reopening.
 */
public final class ExposedLaunchersRefreshListener implements StateInitializedListener, DescriptionChangedListener {
    private final @NotNull Project project;

    public ExposedLaunchersRefreshListener(@NotNull Project project) {
        this.project = project;
    }

    @Override
    public void onStateInitialized(@NotNull State state) {
        refreshInBackground();
    }

    @Override
    public void onDescriptionChanged(@Nullable Description description) {
        refreshInBackground();
    }

    private void refreshInBackground() {
        if (this.project.isDisposed()) {
            return;
        }
        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            if (!this.project.isDisposed()) {
                ExposedLaunchers.prepare(this.project);
            }
        });
    }
}
