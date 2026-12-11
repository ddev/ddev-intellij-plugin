package de.php_perfect.intellij.ddev.cmd;

import com.intellij.execution.ExecutionException;
import com.intellij.execution.RunContentExecutor;
import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.execution.process.ColoredProcessHandler;
import com.intellij.execution.process.ProcessEvent;
import com.intellij.execution.process.ProcessHandler;
import com.intellij.execution.process.ProcessListener;
import com.intellij.execution.process.ProcessTerminatedListener;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Disposer;
import de.php_perfect.intellij.ddev.cmd.wsl.WslAware;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.io.OutputStream;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;

public final class RunnerImpl implements Runner, Disposable {
    private static final Logger LOG = Logger.getInstance(RunnerImpl.class);

    @FunctionalInterface
    interface ConsoleLauncher {
        void launch(@NotNull ProcessHandler handler, @NotNull String title, @Nullable Runnable completionCallback);
    }

    @FunctionalInterface
    interface ProcessHandlerFactory {
        @NotNull ProcessHandler create(@NotNull GeneralCommandLine commandLine) throws ExecutionException;
    }

    private final @NotNull Project project;
    private final @NotNull ProcessHandlerFactory processHandlerFactory;
    private final @NotNull ConsoleLauncher consoleLauncher;

    public RunnerImpl(@NotNull Project project) {
        this.project = project;
        this.processHandlerFactory = this::createProcessHandler;
        this.consoleLauncher = this::launchRunContent;
    }

    RunnerImpl(@NotNull Project project, @NotNull ProcessHandlerFactory processHandlerFactory,
               @NotNull ConsoleLauncher consoleLauncher) {
        this.project = project;
        this.processHandlerFactory = processHandlerFactory;
        this.consoleLauncher = consoleLauncher;
    }

    @Override
    public void run(@NotNull RunOptions options) {
        // Create process handler on background thread to avoid EDT violations
        ApplicationManager.getApplication().executeOnPooledThread(() -> this.executeOnBackground(options));
    }

    private void executeOnBackground(@NotNull RunOptions request) {
        if (this.project.isDisposed()) {
            return;
        }
        ProcessHandler processHandler = null;
        try {
            processHandler = this.processHandlerFactory.create(request.commandLine());

            if (this.project.isDisposed()) {
                destroyQuietly(processHandler);
                return;
            }

            final ProcessHandler handler = processHandler;
            if (request.processHandlerConsumer() != null) {
                request.processHandlerConsumer().accept(handler);
            }
            final var input = scheduleStandardInput(handler, request.standardInput());
            // Switch back to EDT for UI operations
            ApplicationManager.getApplication().invokeLater(
                    () -> this.attachToConsole(handler, request, input), ModalityState.nonModal());
        } catch (ExecutionException | RuntimeException exception) {
            if (processHandler != null) {
                destroyQuietly(processHandler);
            }
            LOG.warn("Unable to start DDEV process", exception);
            final Runnable failureCallback = startupFailureCallback(request);
            if (failureCallback != null && !this.project.isDisposed()) {
                ApplicationManager.getApplication().invokeLater(
                        failureCallback, ModalityState.nonModal(), this.project.getDisposed());
            }
        }
    }

    private static @Nullable Runnable startupFailureCallback(@NotNull RunOptions request) {
        if (request.onFailure() == null && request.afterCompletion() == null) {
            return null;
        }
        return () -> complete(request, false);
    }

    private static void runIfPresent(@Nullable Runnable callback) {
        if (callback != null) {
            callback.run();
        }
    }

    static @NotNull CompletableFuture<Boolean> scheduleStandardInput(@NotNull ProcessHandler handler,
                                                                     byte @Nullable [] standardInput)
            throws ExecutionException {
        if (standardInput == null) {
            return CompletableFuture.completedFuture(true);
        }
        final OutputStream stream = handler.getProcessInput();
        if (stream == null) {
            throw new ExecutionException("Process does not accept standard input");
        }
        final var delivered = new CompletableFuture<Boolean>();
        final var started = new AtomicBoolean();
        final Runnable write = () -> {
            if (started.compareAndSet(false, true)) {
                ApplicationManager.getApplication().executeOnPooledThread(() -> {
                    if (!delivered.isDone()) {
                        try {
                            delivered.complete(writeStandardInputStream(handler, stream, standardInput));
                        } catch (RuntimeException exception) {
                            delivered.completeExceptionally(exception);
                        }
                    }
                });
            }
        };
        // Subscribe first so a start between registration and the state check cannot lose the write.
        handler.addProcessListener(new ProcessListener() {
            @Override
            public void startNotified(@NotNull ProcessEvent event) {
                write.run();
            }
        });
        if (handler.isStartNotified()) {
            write.run();
        }
        return delivered;
    }

    static boolean writeStandardInputStream(@NotNull ProcessHandler handler, @NotNull OutputStream stream,
                                            byte @NotNull [] standardInput) {
        try (stream) {
            stream.write(standardInput);
            return true;
        } catch (IOException | RuntimeException exception) {
            LOG.warn("Could not write process standard input", exception);
            destroyQuietly(handler);
            return false;
        }
    }

    private void attachToConsole(@NotNull ProcessHandler handler, @NotNull RunOptions request,
                                 @NotNull CompletableFuture<Boolean> input) {
        if (this.project.isDisposed()) {
            input.complete(false);
            destroyQuietly(handler);
            return;
        }
        final AtomicBoolean finished = new AtomicBoolean();
        try {
            final Runnable completionCallback = buildCompletionCallback(handler, request, input, finished);
            this.consoleLauncher.launch(handler, request.title(), completionCallback);
        } catch (RuntimeException exception) {
            final boolean first = finished.compareAndSet(false, true);
            input.complete(false);
            destroyQuietly(handler);
            final Runnable failureCallback = startupFailureCallback(request);
            if (first && failureCallback != null && !this.project.isDisposed()) {
                failureCallback.run();
            }
            throw exception;
        }
    }

    private void launchRunContent(@NotNull ProcessHandler handler, @NotNull String title,
                                  @Nullable Runnable completionCallback) {
        final RunContentExecutor runContentExecutor = new RunContentExecutor(this.project, handler)
                .withTitle(title)
                .withActivateToolWindow(true)
                .withAfterCompletion(completionCallback)
                .withStop(handler::destroyProcess, () -> !handler.isProcessTerminated());
        Disposer.register(this, runContentExecutor);
        runContentExecutor.run();
    }

    static void destroyQuietly(@NotNull ProcessHandler processHandler) {
        if (processHandler.isProcessTerminated()) {
            return;
        }
        // ProcessHandler.destroyProcess() only queues destruction until startNotify() has run.
        if (!processHandler.isStartNotified()) {
            processHandler.startNotify();
        }
        processHandler.destroyProcess();
    }

    private @Nullable Runnable buildCompletionCallback(@NotNull ProcessHandler handler, @NotNull RunOptions request,
                                                        @NotNull CompletableFuture<Boolean> input,
                                                        @NotNull AtomicBoolean finished) {
        if (request.onSuccess() == null && request.onFailure() == null && request.afterCompletion() == null) {
            return null;
        }
        return () -> {
            final boolean exitedCleanly = Integer.valueOf(0).equals(handler.getExitCode());
            // The console can report exit while the worker is still writing or closing stdin.
            // Never wait on the UI thread, and always dispatch the result back to the UI.
            input.whenComplete((written, error) -> ApplicationManager.getApplication().invokeLater(() -> {
                if (finished.compareAndSet(false, true)) {
                    complete(request, exitedCleanly && error == null && Boolean.TRUE.equals(written));
                }
            }, ModalityState.nonModal(), this.project.getDisposed()));
        };
    }

    static void complete(@NotNull RunOptions request, boolean success) {
        try {
            runIfPresent(success ? request.onSuccess() : request.onFailure());
        } finally {
            runIfPresent(request.afterCompletion());
        }
    }

    private @NotNull ProcessHandler createProcessHandler(GeneralCommandLine commandLine) throws ExecutionException {
        final ProcessHandler handler = new ColoredProcessHandler(WslAware.patchWithProgress(commandLine));
        ProcessTerminatedListener.attach(handler);

        return handler;
    }

    @Override
    public void dispose() {
        // Use service as parent disposable for running processes
    }
}
