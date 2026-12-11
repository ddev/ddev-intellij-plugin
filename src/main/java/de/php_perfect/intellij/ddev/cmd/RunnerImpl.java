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
import com.intellij.openapi.progress.EmptyProgressIndicator;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Disposer;
import de.php_perfect.intellij.ddev.cmd.wsl.WslAware;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.function.Consumer;
import java.io.IOException;
import java.io.OutputStream;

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

    private static final class RunRequest {
        private final @NotNull GeneralCommandLine commandLine;
        private final @NotNull String title;
        private final byte @Nullable [] standardInput;
        private final @Nullable Runnable afterCompletion;
        private final @Nullable Consumer<ProcessHandler> processHandlerConsumer;
        private final boolean onlyAfterSuccessfulCompletion;
        private final @Nullable Runnable afterFailedCompletion;

        private RunRequest(@NotNull GeneralCommandLine commandLine, @NotNull String title,
                           byte @Nullable [] standardInput, @Nullable Runnable afterCompletion,
                           @Nullable Consumer<ProcessHandler> processHandlerConsumer,
                           boolean onlyAfterSuccessfulCompletion, @Nullable Runnable afterFailedCompletion) {
            this.commandLine = commandLine;
            this.title = title;
            this.standardInput = standardInput;
            this.afterCompletion = afterCompletion;
            this.processHandlerConsumer = processHandlerConsumer;
            this.onlyAfterSuccessfulCompletion = onlyAfterSuccessfulCompletion;
            this.afterFailedCompletion = afterFailedCompletion;
        }
    }

    @Override
    public void run(@NotNull GeneralCommandLine commandLine, @NotNull String title) {
        this.run(commandLine, title, null);
    }

    @Override
    public void run(@NotNull GeneralCommandLine commandLine, @NotNull String title, @Nullable Runnable afterCompletion) {
        this.run(commandLine, title, afterCompletion, null);
    }

    @Override
    public void runOnSuccess(@NotNull GeneralCommandLine commandLine, @NotNull String title,
                             @Nullable Runnable afterSuccessfulCompletion) {
        this.runInternal(new RunRequest(commandLine, title, null, afterSuccessfulCompletion, null, true, null));
    }

    @Override
    public void runWithOutcome(@NotNull GeneralCommandLine commandLine, @NotNull String title,
                               @Nullable Runnable afterSuccessfulCompletion,
                               @Nullable Runnable afterFailedCompletion) {
        this.runWithOutcome(commandLine, title, null, afterSuccessfulCompletion, afterFailedCompletion);
    }

    @Override
    public void runWithOutcome(@NotNull GeneralCommandLine commandLine, @NotNull String title,
                               byte @Nullable [] standardInput,
                               @Nullable Runnable afterSuccessfulCompletion,
                               @Nullable Runnable afterFailedCompletion) {
        this.runInternal(new RunRequest(commandLine, title, standardInput, afterSuccessfulCompletion, null, true,
                afterFailedCompletion));
    }

    @Override
    public void run(@NotNull GeneralCommandLine commandLine, @NotNull String title, @Nullable Runnable afterCompletion, @Nullable Consumer<ProcessHandler> processHandlerConsumer) {
        this.runInternal(new RunRequest(commandLine, title, null, afterCompletion, processHandlerConsumer, false, null));
    }

    private void runInternal(@NotNull RunRequest request) {
        // Create process handler on background thread to avoid EDT violations
        ApplicationManager.getApplication().executeOnPooledThread(() -> this.executeOnBackground(request));
    }

    private void executeOnBackground(@NotNull RunRequest request) {
        ProcessHandler processHandler = null;
        boolean handedOff = false;
        try {
            processHandler = this.processHandlerFactory.create(request.commandLine);
            prepareProcess(processHandler, request);

            if (this.project.isDisposed()) {
                destroyQuietly(processHandler);
                return;
            }

            final ProcessHandler handler = processHandler;
            handedOff = true;
            // Switch back to EDT for UI operations
            ApplicationManager.getApplication().invokeLater(
                    () -> this.attachToConsole(handler, request), ModalityState.nonModal());
        } catch (ExecutionException | RuntimeException exception) {
            if (processHandler != null && !handedOff) {
                destroyQuietly(processHandler);
            }
            LOG.warn("An error occurred running " + request.commandLine.getCommandLineString(), exception);
            if (request.afterFailedCompletion != null && !this.project.isDisposed()) {
                ApplicationManager.getApplication().invokeLater(
                        request.afterFailedCompletion, ModalityState.nonModal(), this.project.getDisposed());
            }
        }
    }

    private static void prepareProcess(@NotNull ProcessHandler processHandler, @NotNull RunRequest request)
            throws ExecutionException {
        scheduleStandardInput(processHandler, request.standardInput);
        if (request.processHandlerConsumer != null) {
            request.processHandlerConsumer.accept(processHandler);
        }
    }

    static void scheduleStandardInput(@NotNull ProcessHandler processHandler, byte @Nullable [] standardInput)
            throws ExecutionException {
        if (standardInput == null) {
            return;
        }
        final OutputStream input = processHandler.getProcessInput();
        if (input == null) {
            throw new ExecutionException("Process does not accept standard input");
        }
        final Runnable writer = () -> ApplicationManager.getApplication().executeOnPooledThread(
                () -> writeStandardInputStream(processHandler, input, standardInput));
        if (processHandler.isStartNotified()) {
            writer.run();
            return;
        }
        processHandler.addProcessListener(new ProcessListener() {
            @Override
            public void startNotified(@NotNull ProcessEvent event) {
                writer.run();
            }
        });
    }

    private static void writeStandardInputStream(@NotNull ProcessHandler processHandler, @NotNull OutputStream input,
                                                 byte @NotNull [] standardInput) {
        try (input) {
            input.write(standardInput);
        } catch (IOException exception) {
            LOG.warn("Could not write process standard input", exception);
            destroyQuietly(processHandler);
        }
    }

    private void attachToConsole(@NotNull ProcessHandler handler, @NotNull RunRequest request) {
        if (this.project.isDisposed()) {
            destroyQuietly(handler);
            return;
        }
        try {
            final Runnable completionCallback = buildCompletionCallback(
                    handler, request.afterCompletion, request.onlyAfterSuccessfulCompletion,
                    request.afterFailedCompletion);
            this.consoleLauncher.launch(handler, request.title, completionCallback);
        } catch (RuntimeException exception) {
            destroyQuietly(handler);
            if (request.afterFailedCompletion != null && !this.project.isDisposed()) {
                request.afterFailedCompletion.run();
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

    static void writeStandardInput(@NotNull ProcessHandler processHandler, byte @Nullable [] standardInput)
            throws ExecutionException {
        if (standardInput == null) {
            return;
        }
        final OutputStream input = processHandler.getProcessInput();
        if (input == null) {
            throw new ExecutionException("Process does not accept standard input");
        }
        try (input) {
            input.write(standardInput);
        } catch (IOException exception) {
            throw new ExecutionException("Could not write process standard input", exception);
        }
    }

    static @Nullable Runnable buildCompletionCallback(@NotNull ProcessHandler processHandler,
                                                      @Nullable Runnable afterCompletion,
                                                      boolean onlyAfterSuccessfulCompletion,
                                                      @Nullable Runnable afterFailedCompletion) {
        if (afterCompletion == null && afterFailedCompletion == null) {
            return null;
        }
        return () -> {
            if (!onlyAfterSuccessfulCompletion || Integer.valueOf(0).equals(processHandler.getExitCode())) {
                if (afterCompletion != null) {
                    afterCompletion.run();
                }
            } else if (afterFailedCompletion != null) {
                afterFailedCompletion.run();
            }
        };
    }

    private @NotNull ProcessHandler createProcessHandler(GeneralCommandLine commandLine) throws ExecutionException {
        // Wrap WSL patching in progress indicator context to avoid "no ProgressIndicator" errors
        final GeneralCommandLine[] patchedCommandLine = new GeneralCommandLine[1];
        ProgressManager.getInstance().runProcess(
                () -> patchedCommandLine[0] = WslAware.patchCommandLine(commandLine),
                new EmptyProgressIndicator()
        );

        final ProcessHandler handler = new ColoredProcessHandler(patchedCommandLine[0]);
        ProcessTerminatedListener.attach(handler);

        return handler;
    }

    @Override
    public void dispose() {
        // Use service as parent disposable for running processes
    }
}
