package de.php_perfect.intellij.ddev.state;

import com.intellij.ide.impl.TrustedProjects;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Key;
import de.php_perfect.intellij.ddev.StateInitializedListener;
import de.php_perfect.intellij.ddev.cmd.DdevRunner;
import de.php_perfect.intellij.ddev.cmd.Description;
import de.php_perfect.intellij.ddev.settings.DdevWorkspaceSettings;
import org.jetbrains.annotations.NotNull;

import java.util.function.Predicate;

/**
 * Starts the DDEV project automatically when its IDE window opens, if the user opted in.
 */
public final class AutoStartListener implements StateInitializedListener {
    static final Key<Boolean> CHECKED = Key.create("de.php_perfect.intellij.ddev.autoStartChecked");

    private final @NotNull Project project;
    private final @NotNull Predicate<Project> trustCheck;

    public AutoStartListener(@NotNull Project project) {
        this(project, AutoStartListener::isProjectTrusted);
    }

    AutoStartListener(@NotNull Project project, @NotNull Predicate<Project> trustCheck) {
        this.project = project;
        this.trustCheck = trustCheck;
    }

    @SuppressWarnings("deprecation")
    private static boolean isProjectTrusted(@NotNull Project project) {
        // TrustedProjects.isTrusted works on both 251 and 261.
        return TrustedProjects.isTrusted(project);
    }

    @Override
    public void onStateInitialized(@NotNull State state) {
        if (this.project.isDisposed() || !DdevWorkspaceSettings.getInstance(this.project).autoStart) {
            return;
        }
        if (!state.isAvailable() || !state.isConfigured() || !this.trustCheck.test(this.project)) {
            return;
        }
        synchronized (this.project) {
            if (Boolean.TRUE.equals(this.project.getUserData(CHECKED))) {
                return;
            }
            this.project.putUserData(CHECKED, Boolean.TRUE);
        }
        final Description description = state.getDescription();
        if (description == null) {
            return;
        }
        final Description.Status status = description.getStatus();
        if (status == Description.Status.STOPPED || status == Description.Status.PAUSED) {
            DdevRunner.getInstance().start(this.project);
        }
    }
}
