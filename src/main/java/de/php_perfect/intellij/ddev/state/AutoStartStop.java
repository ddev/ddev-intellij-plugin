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
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Starts the DDEV project when its IDE window opens and stops it when the last window using an
 * IDE-auto-started session closes, if the user enabled that. Projects started manually by the user
 * are left running on close.
 */
public final class AutoStartStop {
    private static final Logger LOG = Logger.getInstance(AutoStartStop.class);
    static final Key<Boolean> START_CHECKED = Key.create("de.php_perfect.intellij.ddev.autoStartChecked");
    static final Key<String> ACQUIRED_LOCK_KEY = Key.create("de.php_perfect.intellij.ddev.autoStartLockKey");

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
            // Do not latch START_CHECKED on a transient describe failure so Reload Plugin can retry.
            if (description == null) {
                return;
            }

            // The state is initialized again on every reload; only the first one may start or join.
            if (this.project.getUserData(START_CHECKED) != null) {
                return;
            }
            this.project.putUserData(START_CHECKED, Boolean.TRUE);

            final Description.Status status = description.getStatus();
            final String key = lockKey(description, projectRoot);
            if (status == Description.Status.STOPPED || status == Description.Status.PAUSED) {
                this.locks.acquire(key, this.project);
                this.project.putUserData(ACQUIRED_LOCK_KEY, key);
                DdevRunner.getInstance().start(this.project);
            } else if ((status == Description.Status.RUNNING || status == Description.Status.STARTING)
                    && this.locks.joinIfActive(key, this.project)) {
                // Only join if another live IDE window auto-started this project; leave manually started projects alone.
                this.project.putUserData(ACQUIRED_LOCK_KEY, key);
            }
        }
    }

    public static final class StopListener implements ProjectCloseListener {
        private static final long SHUTDOWN_WAIT_SECONDS = 5L;
        private static final Set<CompletableFuture<?>> PENDING_STOPS = ConcurrentHashMap.newKeySet();
        private static final AtomicBoolean SHUTDOWN_HOOK_REGISTERED = new AtomicBoolean(false);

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

        private static void ensureShutdownHookRegistered() {
            if (SHUTDOWN_HOOK_REGISTERED.compareAndSet(false, true)) {
                Runtime.getRuntime().addShutdownHook(
                        new Thread(StopListener::awaitPendingStops, "ddev-auto-stop-shutdown"));
            }
        }

        static void awaitPendingStops() {
            final CompletableFuture<?>[] pending = PENDING_STOPS.toArray(new CompletableFuture<?>[0]);
            if (pending.length == 0) {
                return;
            }
            try {
                CompletableFuture.allOf(pending).get(SHUTDOWN_WAIT_SECONDS, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            } catch (Exception ignored) {
                // Best-effort wait so detached `ddev stop` can be spawned before JVM exit.
            }
        }

        @Override
        public void projectClosing(@NotNull Project project) {
            final String lockKey = project.getUserData(ACQUIRED_LOCK_KEY);
            if (lockKey == null) {
                return;
            }
            project.putUserData(ACQUIRED_LOCK_KEY, null);

            final String projectRoot = project.getBasePath();
            final boolean autoStopEnabled = DdevSettingsState.getInstance(project).automaticallyStartProject;
            final State state = DdevStateManager.getInstance(project).getState();
            final Description description = state.getDescription();
            final String ddevBinary = state.getDdevBinary();
            final String projectName = description == null ? null : description.getName();
            final Description.Status status = description == null ? null : description.getStatus();
            final boolean shouldStop = autoStopEnabled
                    && projectRoot != null
                    && ddevBinary != null && !ddevBinary.isBlank()
                    && projectName != null && !projectName.isBlank()
                    && (status == Description.Status.RUNNING || status == Description.Status.STARTING);
            final String window = project.getLocationHash();

            ensureShutdownHookRegistered();
            final CompletableFuture<Void> stopTask = new CompletableFuture<>();
            PENDING_STOPS.add(stopTask);

            this.backgroundExecutor.execute(() -> {
                try {
                    final boolean inUse = this.locks.releaseAndCheckInUse(lockKey, window);
                    if (inUse || !shouldStop) {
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
                } finally {
                    stopTask.complete(null);
                    PENDING_STOPS.remove(stopTask);
                }
            });
        }
    }
}
