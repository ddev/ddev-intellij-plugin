package de.php_perfect.intellij.ddev.state;

import com.intellij.execution.ExecutionException;
import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.execution.wsl.WslPath;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.testFramework.ServiceContainerUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import de.php_perfect.intellij.ddev.actions.DdevStateStub;
import de.php_perfect.intellij.ddev.cmd.DdevRunner;
import de.php_perfect.intellij.ddev.cmd.Description;
import de.php_perfect.intellij.ddev.settings.DdevWorkspaceSettings;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mockito;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

final class AutoStartStopTest extends BasePlatformTestCase {
    @TempDir
    private Path locksDir;
    private DdevRunner runner;

    @Override
    @BeforeEach
    protected void setUp() throws Exception {
        super.setUp();
        DdevWorkspaceSettings.getInstance(getProject()).automaticallyStartProject = false;
        this.runner = Mockito.mock(DdevRunner.class);
        ServiceContainerUtil.replaceService(ApplicationManager.getApplication(), DdevRunner.class, this.runner, getTestRootDisposable());
    }

    @Override
    @AfterEach
    protected void tearDown() throws Exception {
        getProject().putUserData(AutoStartStop.START_CHECKED, null);
        getProject().putUserData(AutoStartStop.ACQUIRED_LOCK_KEY, null);
        getProject().putUserData(AutoStartStop.AUTO_START_LAUNCHED, null);
        DdevWorkspaceSettings.getInstance(getProject()).automaticallyStartProject = false;
        super.tearDown();
    }

    @Test
    void untrustedWindowCannotInheritPermissionToStop() {
        final ProjectLocks locks = new ProjectLocks(this.locksDir);
        DdevWorkspaceSettings.getInstance(getProject()).automaticallyStartProject = true;
        final State running = DdevStateStub.install(getProject(), getTestRootDisposable(),
                true, true, Description.Status.RUNNING).getState();
        Mockito.when(running.getDdevBinary()).thenReturn("ddev");
        Mockito.when(running.getDescription()).thenReturn(
                Description.builder().name("my-site").status(Description.Status.RUNNING).build());
        final long pid = ProcessHandle.current().pid();
        locks.claim("ddev:my-site", "trusted", pid, "ddev", true);
        new AutoStartStop.StartListener(getProject(), locks, p -> false).onStateInitialized(running);
        locks.releaseAndCheckInUse("ddev:my-site", "trusted", pid, null);
        final List<GeneralCommandLine> launched = new ArrayList<>();
        new AutoStartStop.StopListener(locks, launched::add).projectClosing(getProject());
        assertThat(launched).isEmpty();
    }

    @Test
    void startListenerStartsStoppedProjectOnceWhenEnabled() {
        final ProjectLocks locks = new ProjectLocks(this.locksDir);
        final AutoStartStop.StartListener listener = new AutoStartStop.StartListener(getProject(), locks);
        final State stoppedState = stateWith(true, true, Description.Status.STOPPED);

        // Disabled setting does nothing.
        listener.onStateInitialized(stoppedState);
        Mockito.verifyNoInteractions(this.runner);

        DdevWorkspaceSettings.getInstance(getProject()).automaticallyStartProject = true;

        // Unavailable or unconfigured state does nothing.
        listener.onStateInitialized(stateWith(false, true, Description.Status.STOPPED));
        listener.onStateInitialized(stateWith(true, false, Description.Status.STOPPED));
        Mockito.verifyNoInteractions(this.runner);

        // First initialization starts stopped project; subsequent reload does not start again.
        listener.onStateInitialized(stoppedState);
        listener.onStateInitialized(stoppedState);
        Mockito.verify(this.runner, Mockito.times(1)).start(getProject());
    }

    @Test
    void startListenerDoesNotStartOrStopManuallyStartedProject() {
        DdevWorkspaceSettings.getInstance(getProject()).automaticallyStartProject = true;
        final ProjectLocks locks = new ProjectLocks(this.locksDir);
        final AutoStartStop.StartListener startListener = new AutoStartStop.StartListener(getProject(), locks);

        // Transient null description does not latch START_CHECKED.
        startListener.onStateInitialized(stateWith(true, true, null));
        assertThat(getProject().getUserData(AutoStartStop.START_CHECKED)).isNull();

        // Already running (started manually by user) -> no start and no acquired lock.
        startListener.onStateInitialized(stateWith(true, true, Description.Status.RUNNING));
        Mockito.verifyNoInteractions(this.runner);
        assertThat(getProject().getUserData(AutoStartStop.ACQUIRED_LOCK_KEY)).isNull();

        final State running = DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.RUNNING).getState();
        Mockito.when(running.getDdevBinary()).thenReturn("/usr/local/bin/ddev");
        Mockito.when(running.getDescription()).thenReturn(Description.builder().name("my-site").status(Description.Status.RUNNING).build());

        final List<GeneralCommandLine> launched = new ArrayList<>();
        new AutoStartStop.StopListener(locks, launched::add).projectClosing(getProject());
        assertThat(launched).isEmpty();
    }

    @Test
    void startListenerDoesNotStartUnhealthyOrMissingConfigStatuses() {
        DdevWorkspaceSettings.getInstance(getProject()).automaticallyStartProject = true;
        final ProjectLocks locks = new ProjectLocks(this.locksDir);
        final AutoStartStop.StartListener startListener = new AutoStartStop.StartListener(getProject(), locks);

        for (Description.Status status : List.of(Description.Status.STARTING, Description.Status.UNHEALTHY,
                Description.Status.DIR_MISSING, Description.Status.CONFIG_MISSING)) {
            getProject().putUserData(AutoStartStop.START_CHECKED, null);
            startListener.onStateInitialized(stateWith(true, true, status));
        }

        Mockito.verifyNoInteractions(this.runner);
        assertThat(getProject().getUserData(AutoStartStop.ACQUIRED_LOCK_KEY)).isNull();
    }

    @Test
    void neverStopsANewlyDescribedProjectUsingTheOriginalLock() {
        final ProjectLocks locks = new ProjectLocks(this.locksDir);
        DdevWorkspaceSettings.getInstance(getProject()).automaticallyStartProject = true;
        final State state = DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.STOPPED).getState();
        Mockito.when(state.getDdevBinary()).thenReturn("/usr/local/bin/ddev");
        final AutoStartStop.StartListener listener = new AutoStartStop.StartListener(getProject(), locks, p -> true);
        final List<GeneralCommandLine> launched = new ArrayList<>();
        for (boolean reload : List.of(false, true)) {
            getProject().putUserData(AutoStartStop.START_CHECKED, null);
            Mockito.when(state.getDescription()).thenReturn(Description.builder().name("first").status(Description.Status.STOPPED).build());
            listener.onStateInitialized(state);
            assertThat(getProject().getUserData(AutoStartStop.ACQUIRED_LOCK_KEY)).isEqualTo("ddev:first");
            Mockito.when(state.getDescription()).thenReturn(Description.builder().name("second").status(Description.Status.RUNNING).build());
            if (reload) {
                listener.onStateInitialized(state);
                assertThat(getProject().getUserData(AutoStartStop.ACQUIRED_LOCK_KEY)).isNull();
            }
            new AutoStartStop.StopListener(locks, launched::add).projectClosing(getProject());
            assertThat(launched).isEmpty();
            assertThat(locks.claim("ddev:first", ProjectLocks.windowId(getProject()), ProcessHandle.current().pid(), "ddev", false)).isEqualTo(ProjectLocks.Claim.NONE);
        }
    }

    @Test
    void stopListenerStopsOnlyWhenLastWindowCloses() {
        final ProjectLocks locks = new ProjectLocks(this.locksDir);
        final List<GeneralCommandLine> launched = new ArrayList<>();
        final AutoStartStop.StopListener stopListener = new AutoStartStop.StopListener(locks, launched::add);
        final String basePath = Objects.requireNonNull(getProject().getBasePath());

        // Disabled setting does nothing.
        assertThatCode(() -> stopListener.projectClosing(getProject())).doesNotThrowAnyException();
        assertThat(launched).isEmpty();

        DdevWorkspaceSettings.getInstance(getProject()).automaticallyStartProject = true;
        final State running = DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.RUNNING).getState();
        Mockito.when(running.getDdevBinary()).thenReturn("/usr/local/bin/ddev");
        Mockito.when(running.getDescription()).thenReturn(Description.builder().name("my-site").status(Description.Status.RUNNING).build());

        // Another window still holds a lock -> do not stop.
        final String key = AutoStartStop.lockKey(running.getDescription(), basePath);
        locks.claim(key, ProjectLocks.windowId(getProject()), ProcessHandle.current().pid(), "/usr/local/bin/ddev", true);
        getProject().putUserData(AutoStartStop.ACQUIRED_LOCK_KEY, key);
        locks.claim(key, "other-window", ProcessHandle.current().pid(), "ddev", true);
        assertThatCode(() -> stopListener.projectClosing(getProject())).doesNotThrowAnyException();
        assertThat(launched).isEmpty();

        // Release the other window -> now closing stops the project.
        locks.claim(key, ProjectLocks.windowId(getProject()), ProcessHandle.current().pid(), "/usr/local/bin/ddev", true);
        getProject().putUserData(AutoStartStop.ACQUIRED_LOCK_KEY, key);
        locks.releaseAndCheckInUse(key, "other-window", ProcessHandle.current().pid(), null);
        assertThatCode(() -> stopListener.projectClosing(getProject())).doesNotThrowAnyException();

        assertThat(launched).hasSize(1);
        assertThat(launched.getFirst().getExePath()).isEqualTo("/usr/local/bin/ddev");
        assertThat(launched.getFirst().getParametersList().getList()).containsExactly("stop", "my-site");
        assertThat(launched.getFirst().getWorkDirectory().toPath()).isEqualTo(Path.of(basePath));
    }

    @Test
    void stopListenerReleasesLockEvenIfSettingWasDisabledBeforeClose() {
        final ProjectLocks locks = new ProjectLocks(this.locksDir);
        final List<GeneralCommandLine> launched = new ArrayList<>();
        final AutoStartStop.StopListener stopListener = new AutoStartStop.StopListener(locks, launched::add);
        final String key = "ddev:my-site";

        locks.claim(key, ProjectLocks.windowId(getProject()), ProcessHandle.current().pid(), "/usr/local/bin/ddev", true);
        getProject().putUserData(AutoStartStop.ACQUIRED_LOCK_KEY, key);
        DdevWorkspaceSettings.getInstance(getProject()).automaticallyStartProject = false;
        DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.RUNNING);

        stopListener.projectClosing(getProject());

        assertThat(launched).isEmpty();
        assertThat(locks.claim(key, "other-window", ProcessHandle.current().pid(), "ddev", false)).isEqualTo(ProjectLocks.Claim.NONE);
    }

    @Test
    void stopListenerHandlesExecutionFailureGracefully() {
        DdevWorkspaceSettings.getInstance(getProject()).automaticallyStartProject = true;
        final State running = DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.RUNNING).getState();
        Mockito.when(running.getDdevBinary()).thenReturn("/usr/local/bin/ddev");
        Mockito.when(running.getDescription()).thenReturn(Description.builder().name("my-site").status(Description.Status.RUNNING).build());
        final ProjectLocks locks = new ProjectLocks(this.locksDir);
        locks.claim("ddev:my-site", ProjectLocks.windowId(getProject()), ProcessHandle.current().pid(), "/usr/local/bin/ddev", true);
        getProject().putUserData(AutoStartStop.ACQUIRED_LOCK_KEY, "ddev:my-site");

        final AutoStartStop.StopListener stopListener = new AutoStartStop.StopListener(
                locks,
                cmd -> {
                    throw new ExecutionException("cannot stop");
                }
        );

        assertThatCode(() -> stopListener.projectClosing(getProject())).doesNotThrowAnyException();
    }

    @Test
    void lockKeyFallsBackToProjectRootAndSkipsStopWhenNotRunning() {
        assertThat(AutoStartStop.lockKey(null, "/work/sub")).isEqualTo("/work/sub");
        assertThat(AutoStartStop.lockKey(Description.builder().name("  ").build(), "/work/sub")).isEqualTo("/work/sub");
        assertThat(AutoStartStop.lockKey(Description.builder().name("site").build(), "/work/sub")).isEqualTo("ddev:site");

        DdevWorkspaceSettings.getInstance(getProject()).automaticallyStartProject = true;
        final List<GeneralCommandLine> launched = new ArrayList<>();
        final AutoStartStop.StopListener stopListener = new AutoStartStop.StopListener(new ProjectLocks(this.locksDir), launched::add);

        DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.STOPPED);
        getProject().putUserData(AutoStartStop.ACQUIRED_LOCK_KEY, "ddev:site");
        stopListener.projectClosing(getProject());
        assertThat(launched).isEmpty();

        final State noBinary = DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.RUNNING).getState();
        Mockito.when(noBinary.getDdevBinary()).thenReturn(null);
        getProject().putUserData(AutoStartStop.ACQUIRED_LOCK_KEY, "ddev:site");
        stopListener.projectClosing(getProject());
        assertThat(launched).isEmpty();
    }

    @Test
    void launchDetachedRunsCommandAndWrapsMissingExecutable() {
        final Path workDir = Path.of(System.getProperty("java.io.tmpdir"));
        final String javaBin = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        assertThatCode(() -> AutoStartStop.launchDetached(
                new GeneralCommandLine(javaBin, "-version").withWorkDirectory(workDir.toFile())))
                .doesNotThrowAnyException();

        assertThatThrownBy(() -> AutoStartStop.launchDetached(
                new GeneralCommandLine("/nonexistent-ddev-binary-for-test-12345").withWorkDirectory(workDir.toFile())))
                .isInstanceOf(ExecutionException.class);
    }

    @Test
    void missingDistributionPreventsDetachedStopOnTheHost() {
        final var command = new GeneralCommandLine("unavailable-test-binary", "stop", "site")
                .withWorkDirectory("//wsl.localhost/Ubuntu/work/app");
        final WslPath parsed = Mockito.mock(WslPath.class);
        try (var paths = Mockito.mockStatic(WslPath.class)) {
            paths.when(() -> WslPath.parseWindowsUncPath(Mockito.anyString())).thenReturn(parsed);
            assertThatThrownBy(() -> AutoStartStop.launchDetached(command))
                    .isInstanceOf(ExecutionException.class)
                    .hasMessageContaining("WSL distribution is unavailable");
        }
    }

    @Test
    void rejectedShutdownTaskReleasesTheLockAndStopsOnce() {
        final var locks = new ProjectLocks(locksDir);
        DdevWorkspaceSettings.getInstance(getProject()).automaticallyStartProject = true;
        final var state = DdevStateStub.install(getProject(), getTestRootDisposable(),
                true, true, Description.Status.PAUSED).getState();
        Mockito.when(state.getDescription()).thenReturn(
                Description.builder().name("site").status(Description.Status.PAUSED).build());
        new AutoStartStop.StartListener(getProject(), locks, p -> true).onStateInitialized(state);
        final List<GeneralCommandLine> launched = new ArrayList<>();
        final var stop = new AutoStartStop.StopListener(locks, launched::add, task -> {
            throw new java.util.concurrent.RejectedExecutionException();
        });
        stop.projectClosing(getProject());
        stop.projectClosing(getProject());
        assertThat(launched).singleElement().satisfies(command ->
                assertThat(command.getParametersList().getList()).containsExactly("stop", "site"));
        assertThat(locks.claim("ddev:site", "new", ProcessHandle.current().pid(), "ddev", false))
                .isEqualTo(ProjectLocks.Claim.NONE);
    }

    @Test
    void defaultConstructorsInstantiateListeners() {
        assertThat(new AutoStartStop.StartListener(getProject())).isNotNull();
        assertThat(new AutoStartStop.StopListener()).isNotNull();
    }

    @Test
    void startListenerSkipsUntrustedProjectAndJoinsActiveLockWhenDisabled() {
        final ProjectLocks locks = new ProjectLocks(this.locksDir);
        DdevWorkspaceSettings.getInstance(getProject()).automaticallyStartProject = true;

        final AutoStartStop.StartListener untrustedListener = new AutoStartStop.StartListener(getProject(), locks, p -> false);
        untrustedListener.onStateInitialized(stateWith(true, true, Description.Status.STOPPED));
        Mockito.verifyNoInteractions(this.runner);
        assertThat(getProject().getUserData(AutoStartStop.ACQUIRED_LOCK_KEY)).isNull();

        // Another window already auto-started the project -> second window joins the lock even with auto-start off.
        DdevWorkspaceSettings.getInstance(getProject()).automaticallyStartProject = false;
        locks.claim("ddev:my-site", "other-window", ProcessHandle.current().pid(), "ddev", true);
        new AutoStartStop.StartListener(getProject(), locks, p -> true)
                .onStateInitialized(stateWith(true, true, Description.Status.RUNNING));
        assertThat(getProject().getUserData(AutoStartStop.ACQUIRED_LOCK_KEY)).isEqualTo("ddev:my-site");
    }

    @Test
    void stopListenerStopsProjectWhenAutoStartIsStillInFlight() {
        final ProjectLocks locks = new ProjectLocks(this.locksDir);
        DdevWorkspaceSettings.getInstance(getProject()).automaticallyStartProject = true;
        final State stopped = DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.STOPPED).getState();
        Mockito.when(stopped.getDdevBinary()).thenReturn("/usr/local/bin/ddev");
        Mockito.when(stopped.getDescription()).thenReturn(Description.builder().name("my-site").status(Description.Status.STOPPED).build());

        new AutoStartStop.StartListener(getProject(), locks, p -> true).onStateInitialized(stopped);
        Mockito.verify(this.runner).start(getProject());

        final List<GeneralCommandLine> launched = new ArrayList<>();
        new AutoStartStop.StopListener(locks, launched::add).projectClosing(getProject());
        assertThat(launched).hasSize(1);
        assertThat(launched.getFirst().getParametersList().getList()).containsExactly("stop", "my-site");
    }

    @Test
    void workspaceSettingsStoresAutoStartLocally() {
        final DdevWorkspaceSettings stored = new DdevWorkspaceSettings();
        stored.automaticallyStartProject = true;
        final DdevWorkspaceSettings loaded = new DdevWorkspaceSettings();
        loaded.loadState(stored);
        assertThat(loaded.getState()).isSameAs(loaded);
        assertThat(loaded.automaticallyStartProject).isTrue();
    }

    private State stateWith(boolean available, boolean configured, Description.Status status) {
        final State state = Mockito.mock(State.class);
        Mockito.when(state.getDdevBinary()).thenReturn("ddev");
        Mockito.when(state.isAvailable()).thenReturn(available);
        Mockito.when(state.isConfigured()).thenReturn(configured);
        Mockito.when(state.getDescription()).thenReturn(
                status == null ? null : Description.builder().name("my-site").status(status).build());
        return state;
    }

    @Test
    void reopenedProjectKeepsItsLock() {
        var locks = new ProjectLocks(this.locksDir);
        DdevWorkspaceSettings.getInstance(getProject()).automaticallyStartProject = true;
        State running =
                DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.RUNNING)
                        .getState();
        Mockito.when(running.getDdevBinary()).thenReturn("/usr/local/bin/ddev");
        Mockito.when(running.getDescription())
                .thenReturn(Description.builder().name("my-site").status(Description.Status.RUNNING).build());
        var key = "ddev:my-site";
        locks.claim(key, ProjectLocks.windowId(getProject()), ProcessHandle.current().pid(), "/usr/local/bin/ddev", true);
        getProject().putUserData(AutoStartStop.ACQUIRED_LOCK_KEY, key);
        List<GeneralCommandLine> launched = new ArrayList<>();
        List<Runnable> pending = new ArrayList<>();
        new AutoStartStop.StopListener(locks, launched::add, pending::add).projectClosing(getProject());
        // Even a reused Project instance needs its own lock on reopening.
        assertThat(locks.claim(key, ProjectLocks.windowId(getProject()), ProcessHandle.current().pid(), "ddev", false)).isEqualTo(ProjectLocks.Claim.JOINED);
        pending.getFirst().run();
        assertThat(launched).isEmpty();
        assertThat(locks.claim(key, "other", ProcessHandle.current().pid(), "ddev", false)).isEqualTo(ProjectLocks.Claim.JOINED);
    }

    @Test
    void distinguishesDdevRegistriesWhileSharingLocksBetweenSubfolders() {
        final Description site = Description.builder().name("site").build();
        final String ubuntu = AutoStartStop.lockKey(site, "//wsl.localhost/Ubuntu/work/app");
        assertThat(ubuntu)
                .isEqualTo(AutoStartStop.lockKey(site, "//wsl$/ubuntu/work/app/web"))
                .isNotEqualTo(AutoStartStop.lockKey(site, "//wsl.localhost/Debian/work/app"))
                .isNotEqualTo(AutoStartStop.lockKey(site, "C:/work/app"));
    }

    @Test
    void neverStopsViaAReplacementBinary() {
        final ProjectLocks locks = new ProjectLocks(this.locksDir);
        DdevWorkspaceSettings.getInstance(getProject()).automaticallyStartProject = true;
        final State state = DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.STOPPED).getState();
        Mockito.when(state.getDdevBinary()).thenReturn("/first/ddev");
        final AutoStartStop.StartListener listener = new AutoStartStop.StartListener(getProject(), locks, p -> true);
        Mockito.when(state.getDescription()).thenReturn(Description.builder().name("first").status(Description.Status.STOPPED).build());
        listener.onStateInitialized(state);
        Mockito.when(state.getDdevBinary()).thenReturn("/second/ddev");
        Mockito.when(state.getDescription()).thenReturn(Description.builder().name("first").status(Description.Status.RUNNING).build());
        listener.onStateInitialized(state);
        final List<GeneralCommandLine> launched = new ArrayList<>();
        new AutoStartStop.StopListener(locks, launched::add).projectClosing(getProject());
        assertThat(launched).isEmpty();
    }

    @Test
    void unavailableLockStoragePreventsStartingAndAllowsRetry() throws Exception {
        DdevWorkspaceSettings.getInstance(getProject()).automaticallyStartProject = true;
        final var blocked = java.nio.file.Files.createFile(this.locksDir.resolve("unavailable"));
        final var listener = new AutoStartStop.StartListener(getProject(), new ProjectLocks(blocked), p -> true);
        final State stopped = stateWith(true, true, Description.Status.STOPPED);
        listener.onStateInitialized(stopped);
        Mockito.verifyNoInteractions(this.runner);
        assertThat(getProject().getUserData(AutoStartStop.ACQUIRED_LOCK_KEY)).isNull();
        java.nio.file.Files.delete(blocked);
        listener.onStateInitialized(stopped);
        Mockito.verify(this.runner).start(getProject());
    }

    @Test
    void failedStartDoesNotLeaveAClaimOrStopAManualStart() {
        DdevWorkspaceSettings.getInstance(getProject()).automaticallyStartProject = true;
        final var locks = new ProjectLocks(this.locksDir);
        final var listener = new AutoStartStop.StartListener(getProject(), locks, p -> true);
        Mockito.doThrow(new IllegalStateException("runner unavailable")).when(this.runner).start(getProject());
        final State stopped = stateWith(true, true, Description.Status.STOPPED);
        assertThatThrownBy(() -> listener.onStateInitialized(stopped)).isInstanceOf(IllegalStateException.class);
        listener.onStateInitialized(stateWith(true, true, Description.Status.RUNNING));
        assertThat(getProject().getUserData(AutoStartStop.ACQUIRED_LOCK_KEY)).isNull();
        assertThat(locks.claim("ddev:my-site", "other", ProcessHandle.current().pid(), "ddev", false)).isEqualTo(ProjectLocks.Claim.NONE);
    }
}
