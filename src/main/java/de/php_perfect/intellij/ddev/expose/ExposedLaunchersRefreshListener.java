package de.php_perfect.intellij.ddev.expose;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.project.Project;
import de.php_perfect.intellij.ddev.StateInitializedListener;
import de.php_perfect.intellij.ddev.state.State;
import org.jetbrains.annotations.NotNull;

/**
 * Rewrites exposed command launchers on disk once DDEV state becomes available so terminals opened
 * during startup pick up the resolved binary and {@code --quiet} support without reopening.
 */
public final class ExposedLaunchersRefreshListener implements StateInitializedListener {
    private final @NotNull Project project;

    public ExposedLaunchersRefreshListener(@NotNull Project project) {
        this.project = project;
    }

    @Override
    public void onStateInitialized(@NotNull State state) {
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
