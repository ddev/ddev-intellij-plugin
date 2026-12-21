package de.php_perfect.intellij.ddev.cmd;

import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.execution.executors.DefaultRunExecutor;
import com.intellij.execution.process.ProcessHandler;
import com.intellij.execution.ui.RunContentDescriptor;
import com.intellij.execution.ui.RunContentManager;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Disposer;
import com.intellij.testFramework.LoggedErrorProcessor;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.ServiceContainerUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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
        Assertions.assertTrue(descriptor.getValue().isActivateToolWindowWhenAdded());
        Assertions.assertTrue(descriptor.getValue().isAutoFocusContent());
        ApplicationManager.getApplication().invokeAndWait(() -> Disposer.dispose(descriptor.getValue()));
    }

    @Test
    void runsInBackgroundWithoutActivatingOrFocusingToolWindow() throws InterruptedException {
        final GeneralCommandLine commandLine = new GeneralCommandLine(ProcessExecutorImplTest.javaBinary(), "-version")
                .withWorkDirectory(System.getProperty("java.io.tmpdir"));
        final CountDownLatch completed = new CountDownLatch(1);
        final RunContentManager contentManager = Mockito.mock(RunContentManager.class);
        ServiceContainerUtil.replaceService(getProject(), RunContentManager.class, contentManager, getTestRootDisposable());

        this.runner.runInBackground(commandLine, "DDEV Start", completed::countDown);

        Assertions.assertTrue(completed.await(60, TimeUnit.SECONDS));
        ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);

        final ArgumentCaptor<RunContentDescriptor> descriptor = ArgumentCaptor.forClass(RunContentDescriptor.class);
        Mockito.verify(contentManager).showRunContent(Mockito.any(), descriptor.capture());
        Assertions.assertEquals("DDEV Start", descriptor.getValue().getDisplayName());
        Assertions.assertFalse(descriptor.getValue().isActivateToolWindowWhenAdded());
        Assertions.assertFalse(descriptor.getValue().isAutoFocusContent());
        Mockito.verify(contentManager, Mockito.never()).toFrontRunContent(Mockito.any(), Mockito.any(ProcessHandler.class));
        ApplicationManager.getApplication().invokeAndWait(() -> Disposer.dispose(descriptor.getValue()));
    }

    @Test
    void surfacesBackgroundOutputOnNonZeroExit() throws InterruptedException {
        final GeneralCommandLine commandLine = new GeneralCommandLine(ProcessExecutorImplTest.javaBinary(), "--not-a-valid-jvm-flag")
                .withWorkDirectory(System.getProperty("java.io.tmpdir"));
        final CountDownLatch completed = new CountDownLatch(1);
        final RunContentManager contentManager = Mockito.mock(RunContentManager.class);
        ServiceContainerUtil.replaceService(getProject(), RunContentManager.class, contentManager, getTestRootDisposable());

        this.runner.runInBackground(commandLine, "DDEV Start", completed::countDown);

        Assertions.assertTrue(completed.await(60, TimeUnit.SECONDS));
        ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);

        final ArgumentCaptor<RunContentDescriptor> descriptor = ArgumentCaptor.forClass(RunContentDescriptor.class);
        Mockito.verify(contentManager).showRunContent(Mockito.any(), descriptor.capture());
        Assertions.assertFalse(descriptor.getValue().isActivateToolWindowWhenAdded());
        Assertions.assertFalse(descriptor.getValue().isAutoFocusContent());
        Mockito.verify(contentManager).toFrontRunContent(
                DefaultRunExecutor.getRunExecutorInstance(),
                descriptor.getValue().getProcessHandler()
        );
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
        final String missingBinary = Path.of(System.getProperty("java.io.tmpdir"), "missing-ddev-" + System.nanoTime(), "ddev").toString();
        final GeneralCommandLine commandLine = new GeneralCommandLine(missingBinary, "start", "--token=PRIVATE_VALUE")
                .withWorkDirectory(System.getProperty("java.io.tmpdir"));
        final CountDownLatch logged = new CountDownLatch(1);
        final AtomicReference<String> message = new AtomicReference<>();
        final AtomicReference<Throwable> cause = new AtomicReference<>();

        LoggedErrorProcessor.executeWith(new LoggedErrorProcessor() {
            @Override
            public boolean processWarn(@NotNull String category, @NotNull String warning, @Nullable Throwable t) {
                if (warning.startsWith("An error occurred running")) {
                    message.set(warning);
                    cause.set(t);
                    logged.countDown();
                    return false;
                }
                return super.processWarn(category, warning, t);
            }
        }, () -> {
            this.runner.run(commandLine, "Missing");
            Assertions.assertTrue(logged.await(30, TimeUnit.SECONDS));
        });

        Assertions.assertTrue(message.get().contains("ddev start (argCount=2)"));
        Assertions.assertFalse(message.get().contains(missingBinary));
        Assertions.assertFalse(message.get().contains("PRIVATE_VALUE"));
        Assertions.assertNull(cause.get(), "Process creation errors can include the entire unredacted command");
    }

    @Test
    void skipsExecutionWhenProjectIsDisposed() throws InterruptedException {
        final Project disposedProject = Mockito.mock(Project.class);
        final CountDownLatch checked = new CountDownLatch(1);
        Mockito.when(disposedProject.isDisposed()).thenAnswer(invocation -> {
            checked.countDown();
            return true;
        });

        final RunnerImpl disposedRunner = new RunnerImpl(disposedProject);
        try {
            final CountDownLatch completed = new CountDownLatch(1);
            final GeneralCommandLine commandLine = new GeneralCommandLine(ProcessExecutorImplTest.javaBinary(), "-version")
                    .withWorkDirectory(System.getProperty("java.io.tmpdir"));
            disposedRunner.run(commandLine, "Disposed", completed::countDown);

            Assertions.assertTrue(checked.await(10, TimeUnit.SECONDS));
            ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);
            Assertions.assertEquals(1, completed.getCount());
        } finally {
            Disposer.dispose(disposedRunner);
        }

        final Project closingProject = Mockito.mock(Project.class);
        final CountDownLatch secondCheck = new CountDownLatch(1);
        // First check (on pooled thread) returns false, second check (on EDT) returns true.
        Mockito.when(closingProject.isDisposed()).thenReturn(false).thenAnswer(invocation -> {
            secondCheck.countDown();
            return true;
        });

        final RunnerImpl closingRunner = new RunnerImpl(closingProject);
        try {
            final CountDownLatch completed = new CountDownLatch(1);
            final GeneralCommandLine commandLine = new GeneralCommandLine(ProcessExecutorImplTest.javaBinary(), "-version")
                    .withWorkDirectory(System.getProperty("java.io.tmpdir"));
            closingRunner.run(commandLine, "Closing", completed::countDown);

            final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
            while (secondCheck.getCount() > 0 && System.nanoTime() < deadline) {
                ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);
            }
            Assertions.assertEquals(0, secondCheck.getCount());
            Assertions.assertEquals(1, completed.getCount());
        } finally {
            Disposer.dispose(closingRunner);
        }
    }
}
