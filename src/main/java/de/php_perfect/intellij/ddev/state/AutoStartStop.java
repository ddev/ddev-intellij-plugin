package de.php_perfect.intellij.ddev.state;

import com.intellij.execution.ExecutionException;
import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.openapi.application.ApplicationManager;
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
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.util.concurrent.Executor;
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

    static @NotNull String lockKey(@Nullable Description description, @NotNull String projectRoot) {
        if (description != null && description.getName() != null && !description.getName().isBlank()) {
            return "ddev:" + description.getName();
        }
        return projectRoot;
    }

    static void launchDetached(@NotNull GeneralCommandLine commandLine) throws ExecutionException {
        final AtomicReference<GeneralCommandLine> patched = new AtomicReference<>();
        ProgressManager.getInstance().runProcess(
                () -> patched.set(WslAware.patchCommandLine(commandLine)), new EmptyProgressIndicator());
        try {
            // Discard stdout/stderr so unread pipes never block or kill the detached `ddev stop` on IDE exit.
            patched.get().toProcessBuilder()
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start();
        } catch (IOException exception) {
            throw new ExecutionException(exception);
        }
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

            final Description description = state.getDescription();
            this.locks.acquire(lockKey(description, projectRoot), this.project);

            // The state is initialized again on every reload; only the first one may start the project.
            if (this.project.getUserData(START_CHECKED) != null) {
                return;
            }
            this.project.putUserData(START_CHECKED, Boolean.TRUE);

            if (description == null || description.getStatus() == Description.Status.RUNNING) {
                return;
            }

            DdevRunner.getInstance().start(this.project);
        }
    }

    public static final class StopListener implements ProjectCloseListener {
        private final @NotNull ProjectLocks locks;
        private final @NotNull ProcessLauncher launcher;
        private final @NotNull Executor backgroundExecutor;

        public StopListener() {
            this(ProjectLocks.shared(), AutoStartStop::launchDetached,
                    task -> ApplicationManager.getApplication().executeOnPooledThread(task));
        }

        StopListener(@NotNull ProjectLocks locks, @NotNull ProcessLauncher launcher) {
            this(locks, launcher, Runnable::run);
        }

        StopListener(@NotNull ProjectLocks locks, @NotNull ProcessLauncher launcher, @NotNull Executor backgroundExecutor) {
            this.locks = locks;
            this.launcher = launcher;
            this.backgroundExecutor = backgroundExecutor;
        }

        @Override
        public void projectClosing(@NotNull Project project) {
            final String projectRoot = project.getBasePath();

            if (!DdevSettingsState.getInstance(project).automaticallyStartProject || projectRoot == null) {
                return;
            }

            final State state = DdevStateManager.getInstance(project).getState();
            final Description description = state.getDescription();
            final String ddevBinary = state.getDdevBinary();
            final String projectName = description == null ? null : description.getName();
            final boolean isRunning = description != null && description.getStatus() == Description.Status.RUNNING;
            final String lockKey = lockKey(description, projectRoot);
            final String window = project.getLocationHash();

            this.backgroundExecutor.execute(() -> {
                final boolean inUse = this.locks.releaseAndCheckInUse(lockKey, window);
                if (inUse || ddevBinary == null || projectName == null || !isRunning) {
                    return;
                }

                final GeneralCommandLine commandLine = new GeneralCommandLine(ddevBinary, "stop", projectName)
                        .withWorkDirectory(projectRoot)
                        .withEnvironment("DDEV_NONINTERACTIVE", "true");

                // The stop outlives the IDE window, so it runs without a console or process handler.
                try {
                    this.launcher.launch(commandLine);
                } catch (ExecutionException exception) {
                    LOG.info("Could not stop the DDEV project " + projectName, exception);
                }
            });
        }
    }
}
