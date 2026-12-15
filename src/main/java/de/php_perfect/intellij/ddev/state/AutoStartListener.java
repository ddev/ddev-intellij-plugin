package de.php_perfect.intellij.ddev.state;

import com.intellij.ide.impl.TrustedProjects;
import com.intellij.openapi.project.Project;
import de.php_perfect.intellij.ddev.StateInitializedListener;
import de.php_perfect.intellij.ddev.cmd.DdevRunner;
import de.php_perfect.intellij.ddev.cmd.Description;
import de.php_perfect.intellij.ddev.settings.DdevWorkspaceSettings;
import org.jetbrains.annotations.NotNull;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Starts the DDEV project automatically when its IDE window opens, if the user opted in.
 */
public final class AutoStartListener implements StateInitializedListener {
    private final @NotNull Project project;
    private final AtomicBoolean checked = new AtomicBoolean(false);

    public AutoStartListener(@NotNull Project project) {
        this.project = project;
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onStateInitialized(@NotNull State state) {
        if (this.project.isDisposed() || !this.checked.compareAndSet(false, true)) {
            return;
        }
        // TrustedProjects.isTrusted works on both 251 and 261.
        if (!DdevWorkspaceSettings.getInstance(this.project).autoStart
                || !state.isAvailable()
                || !state.isConfigured()
                || !TrustedProjects.isTrusted(this.project)) {
            return;
        }
        final Description description = state.getDescription();
        if (description == null) {
            return;
        }
        final Description.Status status = description.getStatus();
        if (status == Description.Status.STOPPED || status == Description.Status.PAUSED) {
            DdevRunner.getInstance().startInBackground(this.project);
        }
    }
}
