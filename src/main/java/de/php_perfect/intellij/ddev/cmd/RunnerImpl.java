package de.php_perfect.intellij.ddev.cmd;

import com.intellij.execution.ExecutionException;
import com.intellij.execution.RunContentExecutor;
import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.execution.executors.DefaultRunExecutor;
import com.intellij.execution.process.ColoredProcessHandler;
import com.intellij.execution.process.ProcessEvent;
import com.intellij.execution.process.ProcessHandler;
import com.intellij.execution.process.ProcessListener;
import com.intellij.execution.process.ProcessTerminatedListener;
import com.intellij.execution.ui.RunContentManager;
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

public final class RunnerImpl implements Runner, Disposable {
    private static final Logger LOG = Logger.getInstance(RunnerImpl.class);

    private final @NotNull Project project;

    public RunnerImpl(@NotNull Project project) {
        this.project = project;
    }

    @Override
    public void run(@NotNull GeneralCommandLine commandLine, @NotNull String title) {
        this.run(commandLine, title, null);
    }

    @Override
    public void run(@NotNull GeneralCommandLine commandLine, @NotNull String title, @Nullable Runnable afterCompletion) {
        this.execute(commandLine, title, afterCompletion, true);
    }

    @Override
    public void runInBackground(@NotNull GeneralCommandLine commandLine, @NotNull String title, @Nullable Runnable afterCompletion) {
        this.execute(commandLine, title, afterCompletion, false);
    }

    private void execute(@NotNull GeneralCommandLine commandLine, @NotNull String title,
                         @Nullable Runnable afterCompletion, boolean activateToolWindow) {
        // Create process handler on background thread to avoid EDT violations
        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            if (this.project.isDisposed()) {
                return;
            }
            // Capture before WSL patching, which mutates GeneralCommandLine in place.
            final String commandSummary = CommandLineSummary.format(commandLine);
            try {
                final ProcessHandler processHandler = this.createProcessHandler(commandLine);

                // Switch back to EDT for UI operations
                ApplicationManager.getApplication().invokeLater(
                        () -> this.showRunContent(processHandler, title, afterCompletion, activateToolWindow),
                        ModalityState.nonModal()
                );
            } catch (ExecutionException exception) {
                LOG.warn("An error occurred running " + commandSummary + " (" + exception.getClass().getSimpleName() + ")");
            }
        });
    }

    private void showRunContent(@NotNull ProcessHandler processHandler, @NotNull String title,
                                @Nullable Runnable afterCompletion, boolean activateToolWindow) {
        if (this.project.isDisposed()) {
            // startNotify() registers ProcessWaitFor's callback so its waiter thread terminates cleanly.
            processHandler.startNotify();
            processHandler.destroyProcess();
            return;
        }
        if (!activateToolWindow) {
            processHandler.addProcessListener(new ProcessListener() {
                @Override
                public void processTerminated(@NotNull ProcessEvent event) {
                    if (event.getExitCode() != 0) {
                        ApplicationManager.getApplication().invokeLater(() -> {
                            if (!RunnerImpl.this.project.isDisposed()) {
                                RunContentManager.getInstance(RunnerImpl.this.project)
                                        .toFrontRunContent(DefaultRunExecutor.getRunExecutorInstance(), processHandler);
                            }
                        }, ModalityState.nonModal());
                    }
                }
            });
        }
        final RunContentExecutor runContentExecutor = new RunContentExecutor(this.project, processHandler)
                .withTitle(title)
                .withActivateToolWindow(activateToolWindow)
                .withFocusToolWindow(activateToolWindow)
                .withAfterCompletion(afterCompletion)
                .withStop(processHandler::destroyProcess, () -> !processHandler.isProcessTerminated());
        Disposer.register(this, runContentExecutor);
        runContentExecutor.run();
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
