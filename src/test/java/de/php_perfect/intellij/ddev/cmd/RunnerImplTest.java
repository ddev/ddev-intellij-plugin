package de.php_perfect.intellij.ddev.cmd;

import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.execution.ui.RunContentDescriptor;
import com.intellij.execution.ui.RunContentManager;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.util.Disposer;
import com.intellij.testFramework.LoggedErrorProcessor;
import com.intellij.testFramework.ServiceContainerUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

final class RunnerImplTest extends BasePlatformTestCase {
    private RunnerImpl runner;

    @Override
    @BeforeEach
    protected void setUp() throws Exception {
        super.setUp();
        this.runner = new RunnerImpl(getProject());
    }

    @Override
    @AfterEach
    protected void tearDown() throws Exception {
        try {
            Disposer.dispose(this.runner);
        } finally {
            super.tearDown();
        }
    }

    @Test
    void runsCommandAndCallsCompletionHandler() throws InterruptedException {
        final GeneralCommandLine commandLine = new GeneralCommandLine(ProcessExecutorImplTest.javaBinary(), "-version")
                .withWorkDirectory(System.getProperty("java.io.tmpdir"));
        final CountDownLatch completed = new CountDownLatch(1);
        final RunContentManager contentManager = Mockito.mock(RunContentManager.class);
        ServiceContainerUtil.replaceService(getProject(), RunContentManager.class, contentManager, getTestRootDisposable());

        this.runner.run(commandLine, "Java Version", completed::countDown);

        Assertions.assertTrue(completed.await(60, TimeUnit.SECONDS));

        final ArgumentCaptor<RunContentDescriptor> descriptor = ArgumentCaptor.forClass(RunContentDescriptor.class);
        Mockito.verify(contentManager).showRunContent(Mockito.any(), descriptor.capture());
        Assertions.assertEquals("Java Version", descriptor.getValue().getDisplayName());
        ApplicationManager.getApplication().invokeAndWait(() -> Disposer.dispose(descriptor.getValue()));
    }

    @Test
    void runWithoutCompletionHandlerDelegates() {
        final GeneralCommandLine commandLine = new GeneralCommandLine("ddev", "start");
        final RunnerImpl spy = Mockito.spy(this.runner);
        Mockito.doNothing().when(spy).run(Mockito.any(), Mockito.anyString(), Mockito.isNull());

        spy.run(commandLine, "DDEV Start");

        Mockito.verify(spy).run(commandLine, "DDEV Start", null);
    }

    @Test
    void unstartableCommandIsLogged() throws InterruptedException {
        final String missingBinary = Path.of(System.getProperty("java.io.tmpdir"), "missing-ddev-" + System.nanoTime()).toString();
        final GeneralCommandLine commandLine = new GeneralCommandLine(missingBinary, "start")
                .withWorkDirectory(System.getProperty("java.io.tmpdir"));
        final CountDownLatch logged = new CountDownLatch(1);
        final AtomicReference<String> message = new AtomicReference<>();

        LoggedErrorProcessor.executeWith(new LoggedErrorProcessor() {
            @Override
            public boolean processWarn(@NotNull String category, @NotNull String warning, @Nullable Throwable t) {
                if (warning.startsWith("An error occurred running")) {
                    message.set(warning);
                    logged.countDown();
                    return false;
                }
                return super.processWarn(category, warning, t);
            }
        }, () -> {
            this.runner.run(commandLine, "Missing");
            Assertions.assertTrue(logged.await(30, TimeUnit.SECONDS));
        });

        Assertions.assertTrue(message.get().contains(missingBinary));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void successCallbackFollowsTheProcessExitCode(boolean success) throws InterruptedException {
        final var command = new GeneralCommandLine(ProcessExecutorImplTest.javaBinary(),
                success ? "-version" : "--invalid-test-option");
        final var completed = new CountDownLatch(1);
        final var contents = Mockito.mock(RunContentManager.class);
        ServiceContainerUtil.replaceService(getProject(), RunContentManager.class, contents, getTestRootDisposable());
        this.runner.runOnSuccess(command, "Exit code", completed::countDown);
        final var captured = ArgumentCaptor.forClass(RunContentDescriptor.class);
        Mockito.verify(contents, Mockito.timeout(30000)).showRunContent(Mockito.any(), captured.capture());
        final var descriptor = captured.getValue();
        try {
            final var handler = java.util.Objects.requireNonNull(descriptor.getProcessHandler());
            Assertions.assertTrue(handler.waitFor(30000));
            ApplicationManager.getApplication().invokeAndWait(
                    com.intellij.testFramework.PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);
            Assertions.assertEquals(success, Integer.valueOf(0).equals(handler.getExitCode()));
            Assertions.assertEquals(success, completed.await(success ? 10000 : 100, TimeUnit.MILLISECONDS));
        } finally {
            ApplicationManager.getApplication().invokeAndWait(() -> Disposer.dispose(descriptor));
        }
    }
}
