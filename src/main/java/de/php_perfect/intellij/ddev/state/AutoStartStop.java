package de.php_perfect.intellij.ddev.state;

import com.intellij.execution.ExecutionException;
import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.ide.impl.TrustedProjects;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.progress.EmptyProgressIndicator;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.project.ProjectCloseListener;
import com.intellij.openapi.project.ProjectManager;
import com.intellij.openapi.util.Key;
import de.php_perfect.intellij.ddev.StateInitializedListener;
import de.php_perfect.intellij.ddev.cmd.DdevRunner;
import de.php_perfect.intellij.ddev.cmd.Description;
import de.php_perfect.intellij.ddev.cmd.wsl.WslAware;
import de.php_perfect.intellij.ddev.settings.DdevWorkspaceSettings;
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
import java.util.function.Predicate;

/**
 * Starts the DDEV project when its IDE window opens and stops it when the last window using an
 * IDE-auto-started session closes, if the user enabled that. Projects started manually by the user
 * are left running on close.
 */
public final class AutoStartStop {
    private static final Logger LOG = Logger.getInstance(AutoStartStop.class);
    static final Key<Boolean> START_CHECKED = Key.create("de.php_perfect.intellij.ddev.autoStartChecked");
    static final Key<String> ACQUIRED_LOCK_KEY = Key.create("de.php_perfect.intellij.ddev.autoStartLockKey");
    static final Key<Boolean> AUTO_START_LAUNCHED = Key.create("de.php_perfect.intellij.ddev.autoStartLaunched");

    @FunctionalInterface
    interface ProcessLauncher {
        void launch(@NotNull GeneralCommandLine commandLine) throws ExecutionException;
    }

    private AutoStartStop() {
    }

    @SuppressWarnings("deprecation")
    private static boolean isProjectTrusted(@NotNull Project project) {
        // com.intellij.ide.impl.TrustedProjects.isTrusted works on both 251 and 261.
        return TrustedProjects.isTrusted(project);
    }

    static @NotNull String lockKey(@Nullable Description description, @NotNull String projectRoot) {
        if (description != null && description.getName() != null && !description.getName().isBlank()) {
            // Native Windows and individual WSL distributions have separate registries.
            final String path = projectRoot.replace('\\', '/');
            final int share = path.indexOf('/', 2);
            if (path.startsWith("//") && share > 2
                    && ("wsl$".equalsIgnoreCase(path.substring(2, share))
                    || "wsl.localhost".equalsIgnoreCase(path.substring(2, share)))) {
                final int end = path.indexOf('/', share + 1);
                final String distribution = path.substring(share + 1, end < 0 ? path.length() : end);
                return "wsl:" + distribution.toLowerCase(java.util.Locale.ROOT) + ":" + description.getName();
            }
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
        private final @NotNull Predicate<Project> trustCheck;

        public StartListener(@NotNull Project project) {
            this(project, ProjectLocks.shared(), AutoStartStop::isProjectTrusted);
        }

        StartListener(@NotNull Project project, @NotNull ProjectLocks locks) {
            this(project, locks, AutoStartStop::isProjectTrusted);
        }

        StartListener(@NotNull Project project, @NotNull ProjectLocks locks, @NotNull Predicate<Project> trustCheck) {
            this.project = project;
            this.locks = locks;
            this.trustCheck = trustCheck;
        }

        @Override
        public void onStateInitialized(@NotNull State state) {
            final String projectRoot = this.project.getBasePath();
            if (!state.isAvailable() || !state.isConfigured() || projectRoot == null) {
                return;
            }

            final Description description = state.getDescription();
            // Do not latch START_CHECKED on a transient describe failure so Reload Plugin can retry.
            if (description == null) {
                return;
            }

            final String key = lockKey(description, projectRoot);
            final String acquiredKey = this.project.getUserData(ACQUIRED_LOCK_KEY);
            if (acquiredKey != null && !acquiredKey.equals(key)) {
                // A reload can point the same window at a different DDEV project.
                this.project.putUserData(ACQUIRED_LOCK_KEY, null);
                this.project.putUserData(AUTO_START_LAUNCHED, null);
                this.locks.releaseAndCheckInUse(acquiredKey, ProjectLocks.windowId(this.project));
            }
            if (!this.trustCheck.test(this.project)) {
                return;
            }
            if (this.project.getUserData(ACQUIRED_LOCK_KEY) == null && this.locks.joinIfActive(key, this.project)) {
                this.project.putUserData(ACQUIRED_LOCK_KEY, key);
                this.project.putUserData(START_CHECKED, Boolean.TRUE);
                return;
            }

            if (!DdevWorkspaceSettings.getInstance(this.project).automaticallyStartProject) {
                return;
            }

            // The state is initialized again on every reload; only the first one may start.
            if (this.project.getUserData(START_CHECKED) != null) {
                return;
            }
            this.project.putUserData(START_CHECKED, Boolean.TRUE);

            final Description.Status status = description.getStatus();
            if (status == Description.Status.STOPPED || status == Description.Status.PAUSED) {
                this.locks.acquire(key, this.project);
                this.project.putUserData(ACQUIRED_LOCK_KEY, key);
                this.project.putUserData(AUTO_START_LAUNCHED, Boolean.TRUE);
                DdevRunner.getInstance().start(this.project);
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
            final boolean startInFlight = Boolean.TRUE.equals(project.getUserData(AUTO_START_LAUNCHED));
            if (lockKey == null) {
                return;
            }
            project.putUserData(ACQUIRED_LOCK_KEY, null);
            project.putUserData(AUTO_START_LAUNCHED, null);

            final String projectRoot = project.getBasePath();
            final boolean autoStopEnabled = DdevWorkspaceSettings.getInstance(project).automaticallyStartProject;
            final State state = DdevStateManager.getInstance(project).getState();
            final Description description = state.getDescription();
            final String ddevBinary = state.getDdevBinary();
            final String projectName = description == null ? null : description.getName();
            final Description.Status status = description == null ? null : description.getStatus();
            final boolean shouldStop = autoStopEnabled && isProjectTrusted(project)
                    && projectRoot != null
                    && ddevBinary != null && !ddevBinary.isBlank()
                    && projectName != null && !projectName.isBlank()
                    && lockKey.equals(lockKey(description, projectRoot))
                    && (status == Description.Status.RUNNING || status == Description.Status.STARTING || startInFlight)
                    && !isUsedByAnotherOpenProject(project, lockKey);
            final String window = ProjectLocks.detachWindow(project);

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

                    // A replacement may have opened while this close was queued.
                    if (isUsedByAnotherOpenProject(project, lockKey)) {
                        return;
                    }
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

        private static boolean isUsedByAnotherOpenProject(@NotNull Project closing, @NotNull String lockKey) {
            for (Project open : ProjectManager.getInstance().getOpenProjects()) {
                if (open == closing || open.isDisposed()) {
                    continue;
                }
                final String otherKey = open.getUserData(ACQUIRED_LOCK_KEY);
                if (lockKey.equals(otherKey)) {
                    return true;
                }
                final String otherRoot = open.getBasePath();
                if (otherRoot != null) {
                    final Description otherDescription = DdevStateManager.getInstance(open).getState().getDescription();
                    if (lockKey.equals(lockKey(otherDescription, otherRoot))) {
                        return true;
                    }
                }
            }
            return false;
        }
    }
}
