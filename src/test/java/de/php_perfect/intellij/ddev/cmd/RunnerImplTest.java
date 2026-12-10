package de.php_perfect.intellij.ddev.cmd;

import com.intellij.execution.ExecutionException;
import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.execution.process.OSProcessHandler;
import com.intellij.execution.process.ProcessHandler;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mockito;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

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
    void writeStandardInputWritesAndClosesStream() throws Exception {
        final ProcessHandler handler = Mockito.mock(ProcessHandler.class);
        final ByteArrayOutputStream stream = new ByteArrayOutputStream();
        Mockito.when(handler.getProcessInput()).thenReturn(stream);

        RunnerImpl.writeStandardInput(handler, null);
        assertThat(stream.size()).isZero();

        RunnerImpl.writeStandardInput(handler, "hello".getBytes(StandardCharsets.UTF_8));
        assertThat(stream.toString(StandardCharsets.UTF_8)).isEqualTo("hello");
    }

    @Test
    void writeStandardInputFailsWhenStreamMissingOrBroken() {
        final ProcessHandler missingInput = Mockito.mock(ProcessHandler.class);
        Mockito.when(missingInput.getProcessInput()).thenReturn(null);
        assertThatThrownBy(() -> RunnerImpl.writeStandardInput(missingInput, new byte[]{1}))
                .isInstanceOf(ExecutionException.class)
                .hasMessageContaining("does not accept standard input");

        final ProcessHandler brokenInput = Mockito.mock(ProcessHandler.class);
        Mockito.when(brokenInput.getProcessInput()).thenReturn(new OutputStream() {
            @Override
            public void write(int b) throws IOException {
                throw new IOException("pipe closed");
            }
        });
        assertThatThrownBy(() -> RunnerImpl.writeStandardInput(brokenInput, new byte[]{1}))
                .isInstanceOf(ExecutionException.class)
                .hasMessageContaining("Could not write process standard input");
    }

    @Test
    void buildCompletionCallbackRoutesSuccessAndFailure() {
        final ProcessHandler handler = Mockito.mock(ProcessHandler.class);
        assertThat(RunnerImpl.buildCompletionCallback(handler, null, true, null)).isNull();

        final AtomicBoolean succeeded = new AtomicBoolean();
        final AtomicBoolean failed = new AtomicBoolean();

        Mockito.when(handler.getExitCode()).thenReturn(0);
        final Runnable onZero = RunnerImpl.buildCompletionCallback(handler, () -> succeeded.set(true), true, () -> failed.set(true));
        assertThat(onZero).isNotNull();
        onZero.run();
        assertThat(succeeded).isTrue();
        assertThat(failed).isFalse();

        succeeded.set(false);
        Mockito.when(handler.getExitCode()).thenReturn(1);
        onZero.run();
        assertThat(succeeded).isFalse();
        assertThat(failed).isTrue();

        // When onlyAfterSuccessfulCompletion is false, always runs afterCompletion even on non-zero exit.
        failed.set(false);
        final Runnable always = RunnerImpl.buildCompletionCallback(handler, () -> succeeded.set(true), false, () -> failed.set(true));
        assertThat(always).isNotNull();
        always.run();
        assertThat(succeeded).isTrue();
        assertThat(failed).isFalse();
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
        RunnerImpl.destroyQuietly(running);
        Mockito.verify(running).destroyProcess();

        final ProcessHandler terminated = Mockito.mock(ProcessHandler.class);
        Mockito.when(terminated.isProcessTerminated()).thenReturn(true);
        RunnerImpl.destroyQuietly(terminated);
        Mockito.verify(terminated, Mockito.never()).destroyProcess();
    }

    @Test
    void runDestroysStartedProcessWhenConsumerThrows(@TempDir Path workDir) throws Exception {
        final String javaBin = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        final GeneralCommandLine cmd = new GeneralCommandLine(javaBin, "-version")
                .withWorkDirectory(workDir.toFile());
        final AtomicReference<ProcessHandler> captured = new AtomicReference<>();
        final CountDownLatch consumerCalled = new CountDownLatch(1);

        Runner.getInstance(getProject()).run(cmd, "Throwing consumer", null, handler -> {
            captured.set(handler);
            consumerCalled.countDown();
            throw new IllegalStateException("consumer failed");
        });

        assertThat(consumerCalled.await(10, TimeUnit.SECONDS)).isTrue();
        final ProcessHandler handler = captured.get();
        assertThat(handler).isInstanceOf(OSProcessHandler.class);
        assertThat(((OSProcessHandler) handler).getProcess().waitFor(10, TimeUnit.SECONDS)).isTrue();
    }

    @Test
    void runOnSuccessHandsOffProcessAndRunsCompletionCallback(@TempDir Path workDir) throws Exception {
        final String javaBin = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        final GeneralCommandLine cmd = new GeneralCommandLine(javaBin, "-version")
                .withWorkDirectory(workDir.toFile());
        final CountDownLatch completed = new CountDownLatch(1);
        final RunnerImpl runner = new RunnerImpl(getProject(), (handler, title, callback) -> {
            assertThat(title).isEqualTo("Java version");
            handler.startNotify();
            handler.waitFor(10_000);
            if (callback != null) {
                callback.run();
            }
        });

        runner.runOnSuccess(cmd, "Java version", completed::countDown);

        final long deadline = System.currentTimeMillis() + 10_000;
        while (completed.getCount() > 0 && System.currentTimeMillis() < deadline) {
            ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);
            completed.await(50, TimeUnit.MILLISECONDS);
        }
        assertThat(completed.getCount()).isZero();
    }

    @Test
    void runOverloadsForwardToLauncher(@TempDir Path workDir) throws Exception {
        final String javaBin = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        final GeneralCommandLine cmd = new GeneralCommandLine(javaBin, "-version")
                .withWorkDirectory(workDir.toFile());
        final CountDownLatch launched = new CountDownLatch(2);
        final RunnerImpl runner = new RunnerImpl(getProject(), (handler, title, callback) -> {
            handler.startNotify();
            handler.waitFor(10_000);
            launched.countDown();
        });

        runner.run(cmd, "First");
        runner.run(cmd, "Second", () -> {});

        final long deadline = System.currentTimeMillis() + 10_000;
        while (launched.getCount() > 0 && System.currentTimeMillis() < deadline) {
            ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);
            launched.await(50, TimeUnit.MILLISECONDS);
        }
        assertThat(launched.getCount()).isZero();
    }
}
