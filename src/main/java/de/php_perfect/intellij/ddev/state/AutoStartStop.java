package de.php_perfect.intellij.ddev.state;

import com.intellij.execution.ExecutionException;
import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.progress.EmptyProgressIndicator;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.project.ProjectCloseListener;
import com.intellij.openapi.util.Key;
import de.php_perfect.intellij.ddev.StateInitializedListener;
import de.php_perfect.intellij.ddev.cmd.DdevRunner;
import de.php_perfect.intellij.ddev.cmd.Description;
import de.php_perfect.intellij.ddev.cmd.wsl.WslAware;
import de.php_perfect.intellij.ddev.settings.DdevSettingsState;
import org.jetbrains.annotations.NotNull;

import java.util.concurrent.atomic.AtomicReference;

/**
 * Starts the DDEV project when its IDE window opens and stops it when the last window using it
 * closes, if the user enabled that.
 */
public final class AutoStartStop {
    private static final Logger LOG = Logger.getInstance(AutoStartStop.class);
    static final Key<Boolean> START_CHECKED = Key.create("de.php_perfect.intellij.ddev.autoStartChecked");

    @FunctionalInterface
    interface ProcessLauncher {
        void launch(@NotNull GeneralCommandLine commandLine) throws ExecutionException;
    }

    private AutoStartStop() {
    }

    static void launchDetached(@NotNull GeneralCommandLine commandLine) throws ExecutionException {
        final AtomicReference<GeneralCommandLine> patched = new AtomicReference<>();
        ProgressManager.getInstance().runProcess(
                () -> patched.set(WslAware.patchCommandLine(commandLine)), new EmptyProgressIndicator());
        patched.get().createProcess();
    }

    public static final class StartListener implements StateInitializedListener {
        private final @NotNull Project project;
        private final @NotNull ProjectLocks locks;

        public StartListener(@NotNull Project project) {
            this(project, ProjectLocks.shared());
        }

        StartListener(@NotNull Project project, @NotNull ProjectLocks locks) {
            this.project = project;
            this.locks = locks;
        }

        @Override
        public void onStateInitialized(@NotNull State state) {
            final String projectRoot = this.project.getBasePath();

            if (!DdevSettingsState.getInstance(this.project).automaticallyStartProject
                    || !state.isAvailable() || !state.isConfigured() || projectRoot == null) {
                return;
            }

            this.locks.acquire(projectRoot, this.project);

            // The state is initialized again on every reload; only the first one may start the project.
            if (this.project.getUserData(START_CHECKED) != null) {
                return;
            }
            this.project.putUserData(START_CHECKED, Boolean.TRUE);

            final Description description = state.getDescription();
            if (description == null || description.getStatus() == Description.Status.RUNNING) {
                return;
            }

            DdevRunner.getInstance().start(this.project);
        }
    }

    public static final class StopListener implements ProjectCloseListener {
        private final @NotNull ProjectLocks locks;
        private final @NotNull ProcessLauncher launcher;

        public StopListener() {
            this(ProjectLocks.shared(), AutoStartStop::launchDetached);
        }

        StopListener(@NotNull ProjectLocks locks, @NotNull ProcessLauncher launcher) {
            this.locks = locks;
            this.launcher = launcher;
        }

        @Override
        public void projectClosing(@NotNull Project project) {
            final String projectRoot = project.getBasePath();

            if (!DdevSettingsState.getInstance(project).automaticallyStartProject || projectRoot == null) {
                return;
            }

            final boolean inUse = this.locks.releaseAndCheckInUse(projectRoot, project);
            final State state = DdevStateManager.getInstance(project).getState();
            final Description description = state.getDescription();

            if (inUse || state.getDdevBinary() == null || description == null || description.getName() == null
                    || description.getStatus() != Description.Status.RUNNING) {
                return;
            }

            final GeneralCommandLine commandLine = new GeneralCommandLine(state.getDdevBinary(), "stop", description.getName())
                    .withWorkDirectory(projectRoot)
                    .withEnvironment("DDEV_NONINTERACTIVE", "true");

            // The stop outlives the IDE window, so it runs without a console or process handler.
            try {
                this.launcher.launch(commandLine);
            } catch (ExecutionException exception) {
                LOG.info("Could not stop the DDEV project " + description.getName(), exception);
            }
        }
    }
}
