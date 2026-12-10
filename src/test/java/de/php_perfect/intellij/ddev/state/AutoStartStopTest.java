package de.php_perfect.intellij.ddev.state;

import com.intellij.execution.ExecutionException;
import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.testFramework.ServiceContainerUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import de.php_perfect.intellij.ddev.actions.DdevStateStub;
import de.php_perfect.intellij.ddev.cmd.DdevRunner;
import de.php_perfect.intellij.ddev.cmd.Description;
import de.php_perfect.intellij.ddev.settings.DdevSettingsState;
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
        DdevSettingsState.getInstance(getProject()).automaticallyStartProject = false;
        this.runner = Mockito.mock(DdevRunner.class);
        ServiceContainerUtil.replaceService(ApplicationManager.getApplication(), DdevRunner.class, this.runner, getTestRootDisposable());
    }

    @Override
    @AfterEach
    protected void tearDown() throws Exception {
        getProject().putUserData(AutoStartStop.START_CHECKED, null);
        DdevSettingsState.getInstance(getProject()).automaticallyStartProject = false;
        super.tearDown();
    }

    @Test
    void startListenerStartsStoppedProjectOnceWhenEnabled() {
        final ProjectLocks locks = new ProjectLocks(this.locksDir);
        final AutoStartStop.StartListener listener = new AutoStartStop.StartListener(getProject(), locks);
        final State stoppedState = stateWith(true, true, Description.Status.STOPPED);

        // Disabled setting does nothing.
        listener.onStateInitialized(stoppedState);
        Mockito.verifyNoInteractions(this.runner);

        DdevSettingsState.getInstance(getProject()).automaticallyStartProject = true;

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
    void startListenerDoesNotStartWhenAlreadyRunningOrUnknown() {
        DdevSettingsState.getInstance(getProject()).automaticallyStartProject = true;
        final ProjectLocks locks = new ProjectLocks(this.locksDir);
        final AutoStartStop.StartListener listener = new AutoStartStop.StartListener(getProject(), locks);

        listener.onStateInitialized(stateWith(true, true, Description.Status.RUNNING));
        Mockito.verifyNoInteractions(this.runner);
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

        DdevSettingsState.getInstance(getProject()).automaticallyStartProject = true;
        final State running = DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.RUNNING).getState();
        Mockito.when(running.getDdevBinary()).thenReturn("/usr/local/bin/ddev");
        Mockito.when(running.getDescription()).thenReturn(Description.builder().name("my-site").status(Description.Status.RUNNING).build());

        // Another window still holds a lock -> do not stop.
        final String key = AutoStartStop.lockKey(running.getDescription(), basePath);
        locks.acquire(key, getProject());
        locks.acquire(key, "other-window", ProcessHandle.current().pid());
        assertThatCode(() -> stopListener.projectClosing(getProject())).doesNotThrowAnyException();
        assertThat(launched).isEmpty();

        // Release the other window -> now closing stops the project.
        locks.acquire(key, getProject());
        locks.releaseAndCheckInUse(key, "other-window", ProcessHandle.current().pid());
        assertThatCode(() -> stopListener.projectClosing(getProject())).doesNotThrowAnyException();

        assertThat(launched).hasSize(1);
        assertThat(launched.getFirst().getExePath()).isEqualTo("/usr/local/bin/ddev");
        assertThat(launched.getFirst().getParametersList().getList()).containsExactly("stop", "my-site");
        assertThat(launched.getFirst().getWorkDirectory().toPath()).isEqualTo(Path.of(basePath));
    }

    @Test
    void stopListenerHandlesExecutionFailureGracefully() {
        DdevSettingsState.getInstance(getProject()).automaticallyStartProject = true;
        final State running = DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.RUNNING).getState();
        Mockito.when(running.getDdevBinary()).thenReturn("/usr/local/bin/ddev");
        Mockito.when(running.getDescription()).thenReturn(Description.builder().name("my-site").status(Description.Status.RUNNING).build());

        final AutoStartStop.StopListener stopListener = new AutoStartStop.StopListener(
                new ProjectLocks(this.locksDir),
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

        DdevSettingsState.getInstance(getProject()).automaticallyStartProject = true;
        final List<GeneralCommandLine> launched = new ArrayList<>();
        final AutoStartStop.StopListener stopListener = new AutoStartStop.StopListener(new ProjectLocks(this.locksDir), launched::add);

        DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.STOPPED);
        stopListener.projectClosing(getProject());
        assertThat(launched).isEmpty();

        final State noBinary = DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.RUNNING).getState();
        Mockito.when(noBinary.getDdevBinary()).thenReturn(null);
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
    void defaultConstructorsInstantiateListeners() {
        assertThat(new AutoStartStop.StartListener(getProject())).isNotNull();
        assertThat(new AutoStartStop.StopListener()).isNotNull();
    }

    private State stateWith(boolean available, boolean configured, Description.Status status) {
        final State state = Mockito.mock(State.class);
        Mockito.when(state.isAvailable()).thenReturn(available);
        Mockito.when(state.isConfigured()).thenReturn(configured);
        Mockito.when(state.getDescription()).thenReturn(
                status == null ? null : Description.builder().name("my-site").status(status).build());
        return state;
    }
}
