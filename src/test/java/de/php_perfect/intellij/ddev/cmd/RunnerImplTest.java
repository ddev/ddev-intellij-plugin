package de.php_perfect.intellij.ddev.cmd;

import com.intellij.execution.ExecutionException;
import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.execution.process.ColoredProcessHandler;
import com.intellij.execution.process.ProcessEvent;
import com.intellij.execution.process.ProcessHandler;
import com.intellij.execution.process.ProcessListener;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.util.SystemInfo;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

final class RunnerImplTest extends BasePlatformTestCase {
    @Override
    @BeforeEach
    protected void setUp() throws Exception {
        super.setUp();
    }

    @Override
    @AfterEach
    protected void tearDown() throws Exception {
        super.tearDown();
    }

    @Test
    void scheduleStandardInputWritesOnlyAfterStartNotified() throws Exception {
        final ProcessHandler handler = Mockito.mock(ProcessHandler.class);
        final CountDownLatch written = new CountDownLatch(1);
        final ByteArrayOutputStream stream = new ByteArrayOutputStream() {
            @Override
            public void close() throws IOException {
                super.close();
                written.countDown();
            }
        };
        Mockito.when(handler.getProcessInput()).thenReturn(stream);
        Mockito.when(handler.isStartNotified()).thenReturn(false);

        RunnerImpl.scheduleStandardInput(handler, null);
        assertThat(stream.size()).isZero();

        final ProcessListener[] captured = new ProcessListener[1];
        Mockito.doAnswer(inv -> {
            captured[0] = inv.getArgument(0);
            return null;
        }).when(handler).addProcessListener(Mockito.any(ProcessListener.class));

        RunnerImpl.scheduleStandardInput(handler, "payload".getBytes(StandardCharsets.UTF_8));
        assertThat(stream.size()).isZero();
        assertThat(captured[0]).isNotNull();

        captured[0].startNotified(new ProcessEvent(handler));
        assertThat(written.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(stream.toString(StandardCharsets.UTF_8)).isEqualTo("payload");
    }

    @Test
    void writeStandardInputStreamDestroysProcessOnIoFailureAndRejectsMissingStream() {
        final ProcessHandler missingInput = Mockito.mock(ProcessHandler.class);
        Mockito.when(missingInput.getProcessInput()).thenReturn(null);
        assertThatThrownBy(() -> RunnerImpl.scheduleStandardInput(missingInput, new byte[]{1}))
                .isInstanceOf(ExecutionException.class)
                .hasMessageContaining("does not accept standard input");

        final ProcessHandler brokenHandler = Mockito.mock(ProcessHandler.class);
        Mockito.when(brokenHandler.isProcessTerminated()).thenReturn(false);
        Mockito.when(brokenHandler.isStartNotified()).thenReturn(true);
        final OutputStream brokenStream = new OutputStream() {
            @Override
            public void write(int b) throws IOException {
                throw new IOException("pipe closed");
            }
        };
        RunnerImpl.writeStandardInputStream(brokenHandler, brokenStream, new byte[]{1});
        Mockito.verify(brokenHandler).destroyProcess();
    }

    @Test
    void runFiresAfterCompletionWhenProcessCannotStart() throws Exception {
        final CountDownLatch completed = new CountDownLatch(1);
        final GeneralCommandLine missing = new GeneralCommandLine("/nonexistent-ddev-binary-" + System.nanoTime());

        Runner.getInstance(getProject()).run(missing, "Failing run", completed::countDown);

        final long deadline = System.currentTimeMillis() + 5_000;
        while (completed.getCount() > 0 && System.currentTimeMillis() < deadline) {
            ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);
            completed.await(50, TimeUnit.MILLISECONDS);
        }
        assertThat(completed.getCount()).isZero();
    }

    @Test
    void buildCompletionCallbackRoutesSuccessFailureAndAlwaysAfterCompletion() {
        final ProcessHandler handler = Mockito.mock(ProcessHandler.class);
        final GeneralCommandLine cmd = new GeneralCommandLine("ddev");
        assertThat(RunnerImpl.buildCompletionCallback(handler, Runner.RunOptions.of(cmd, "t"))).isNull();

        final AtomicBoolean succeeded = new AtomicBoolean();
        final AtomicBoolean failed = new AtomicBoolean();
        final AtomicBoolean completed = new AtomicBoolean();

        final Runner.RunOptions outcomeOptions = Runner.RunOptions.builder(cmd, "t")
                .onSuccess(() -> succeeded.set(true))
                .onFailure(() -> failed.set(true))
                .build();
        final Runnable outcome = RunnerImpl.buildCompletionCallback(handler, outcomeOptions);
        assertThat(outcome).isNotNull();

        Mockito.when(handler.getExitCode()).thenReturn(0);
        outcome.run();
        assertThat(succeeded).isTrue();
        assertThat(failed).isFalse();

        succeeded.set(false);
        Mockito.when(handler.getExitCode()).thenReturn(1);
        outcome.run();
        assertThat(succeeded).isFalse();
        assertThat(failed).isTrue();

        // Setting onFailure alongside afterCompletion keeps afterCompletion unconditional.
        failed.set(false);
        final Runner.RunOptions combinedOptions = Runner.RunOptions.builder(cmd, "t")
                .afterCompletion(() -> completed.set(true))
                .onFailure(() -> failed.set(true))
                .build();
        final Runnable combined = RunnerImpl.buildCompletionCallback(handler, combinedOptions);
        assertThat(combined).isNotNull();

        Mockito.when(handler.getExitCode()).thenReturn(0);
        combined.run();
        assertThat(completed).isTrue();
        assertThat(failed).isFalse();

        completed.set(false);
        Mockito.when(handler.getExitCode()).thenReturn(1);
        combined.run();
        assertThat(completed).isTrue();
        assertThat(failed).isTrue();
    }

    @Test
    void runWithOutcomeInvokesFailureCallbackWhenProcessCannotStart() throws Exception {
        final CountDownLatch latch = new CountDownLatch(1);
        final GeneralCommandLine missing = new GeneralCommandLine("/nonexistent-ddev-binary-" + System.nanoTime());

        Runner.getInstance(getProject()).runWithOutcome(missing, "Failing command", () -> {}, latch::countDown);

        final long deadline = System.currentTimeMillis() + 5_000;
        while (latch.getCount() > 0 && System.currentTimeMillis() < deadline) {
            ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);
            latch.await(50, TimeUnit.MILLISECONDS);
        }
        assertThat(latch.getCount()).isZero();
    }

    @Test
    void destroyQuietlyDestroysOnlyRunningProcess() {
        final ProcessHandler running = Mockito.mock(ProcessHandler.class);
        Mockito.when(running.isProcessTerminated()).thenReturn(false);
        Mockito.when(running.isStartNotified()).thenReturn(false);
        RunnerImpl.destroyQuietly(running);
        Mockito.verify(running).startNotify();
        Mockito.verify(running).destroyProcess();

        final ProcessHandler terminated = Mockito.mock(ProcessHandler.class);
        Mockito.when(terminated.isProcessTerminated()).thenReturn(true);
        RunnerImpl.destroyQuietly(terminated);
        Mockito.verify(terminated, Mockito.never()).destroyProcess();
    }

    @Test
    void destroyQuietlyKillsRealProcessBeforeStartNotify() throws Exception {
        final GeneralCommandLine sleep = SystemInfo.isWindows
                ? new GeneralCommandLine("cmd", "/c", "ping", "-n", "30", "127.0.0.1")
                : new GeneralCommandLine("sleep", "30");
        final ColoredProcessHandler handler = new ColoredProcessHandler(sleep);
        try {
            assertThat(handler.isStartNotified()).isFalse();
            assertThat(handler.getProcess().isAlive()).isTrue();

            RunnerImpl.destroyQuietly(handler);

            assertThat(handler.waitFor(5_000)).isTrue();
            assertThat(handler.getProcess().isAlive()).isFalse();
        } finally {
            if (handler.getProcess().isAlive()) {
                handler.getProcess().destroyForcibly();
            }
        }
    }

    @Test
    void runDestroysStartedProcessWhenConsumerThrows() throws Exception {
        final ProcessHandler handler = Mockito.mock(ProcessHandler.class);
        final CountDownLatch destroyed = new CountDownLatch(1);
        Mockito.doAnswer(inv -> {
            destroyed.countDown();
            return null;
        }).when(handler).destroyProcess();

        final RunnerImpl runner = new RunnerImpl(getProject(), cmd -> handler, (h, t, c) -> {});
        runner.run(new GeneralCommandLine("ddev", "start"), "Throwing consumer", null, h -> {
            throw new IllegalStateException("consumer failed");
        });

        assertThat(destroyed.await(5, TimeUnit.SECONDS)).isTrue();
        Mockito.verify(handler).destroyProcess();
    }

    @Test
    void runDestroysStartedProcessWhenStdinWriteFails() throws Exception {
        final ProcessHandler handler = Mockito.mock(ProcessHandler.class);
        Mockito.when(handler.getProcessInput()).thenReturn(null);
        final CountDownLatch failed = new CountDownLatch(1);

        final RunnerImpl runner = new RunnerImpl(getProject(), cmd -> handler, (h, t, c) -> {});
        runner.runWithOutcome(new GeneralCommandLine("ddev", "import-db"), "Import", new byte[]{1, 2}, () -> {}, failed::countDown);

        final long deadline = System.currentTimeMillis() + 5_000;
        while (failed.getCount() > 0 && System.currentTimeMillis() < deadline) {
            ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);
            failed.await(50, TimeUnit.MILLISECONDS);
        }
        assertThat(failed.getCount()).isZero();
        Mockito.verify(handler).destroyProcess();
    }

    @Test
    void runOnSuccessHandsOffProcessAndRunsCompletionCallback() throws Exception {
        final ProcessHandler handler = Mockito.mock(ProcessHandler.class);
        Mockito.when(handler.getExitCode()).thenReturn(0);
        final CountDownLatch completed = new CountDownLatch(1);
        final RunnerImpl runner = new RunnerImpl(getProject(), cmd -> handler, (h, title, callback) -> {
            assertThat(title).isEqualTo("Start");
            if (callback != null) {
                callback.run();
            }
        });

        runner.runOnSuccess(new GeneralCommandLine("ddev", "start"), "Start", completed::countDown);

        final long deadline = System.currentTimeMillis() + 5_000;
        while (completed.getCount() > 0 && System.currentTimeMillis() < deadline) {
            ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);
            completed.await(50, TimeUnit.MILLISECONDS);
        }
        assertThat(completed.getCount()).isZero();
    }

    @Test
    void runOverloadsForwardToLauncher() throws Exception {
        final ProcessHandler handler = Mockito.mock(ProcessHandler.class);
        final CountDownLatch launched = new CountDownLatch(2);
        final RunnerImpl runner = new RunnerImpl(getProject(), cmd -> handler, (h, title, callback) -> launched.countDown());

        runner.run(new GeneralCommandLine("ddev", "start"), "First");
        runner.run(new GeneralCommandLine("ddev", "stop"), "Second", () -> {});

        final long deadline = System.currentTimeMillis() + 5_000;
        while (launched.getCount() > 0 && System.currentTimeMillis() < deadline) {
            ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);
            launched.await(50, TimeUnit.MILLISECONDS);
        }
        assertThat(launched.getCount()).isZero();
    }
}
