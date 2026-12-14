package de.php_perfect.intellij.ddev.cmd;

import com.intellij.execution.ExecutionException;
import com.intellij.execution.RunContentExecutor;
import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.execution.process.ColoredProcessHandler;
import com.intellij.execution.process.ProcessHandler;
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
        this.run(commandLine, title, afterCompletion, false);
    }

    @Override
    public void runOnSuccess(@NotNull GeneralCommandLine commandLine, @NotNull String title,
                             @Nullable Runnable afterSuccessfulCompletion) {
        this.run(commandLine, title, afterSuccessfulCompletion, true);
    }

    private void run(@NotNull GeneralCommandLine commandLine, @NotNull String title,
                     @Nullable Runnable afterCompletion, boolean onlyOnSuccess) {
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
                        () -> this.showRunContent(processHandler, title, afterCompletion, onlyOnSuccess),
                        ModalityState.nonModal()
                );
            } catch (ExecutionException exception) {
                LOG.warn("An error occurred running " + commandSummary + " (" + exception.getClass().getSimpleName() + ")");
            }
        });
    }

    private void showRunContent(@NotNull ProcessHandler processHandler, @NotNull String title,
                                @Nullable Runnable afterCompletion, boolean onlyOnSuccess) {
        if (this.project.isDisposed()) {
            // startNotify() registers ProcessWaitFor's callback so its waiter thread terminates cleanly.
            processHandler.startNotify();
            processHandler.destroyProcess();
            return;
        }
        final RunContentExecutor runContentExecutor = new RunContentExecutor(this.project, processHandler)
                .withTitle(title)
                .withActivateToolWindow(true)
                .withAfterCompletion(completionCallback(processHandler, afterCompletion, onlyOnSuccess))
                .withStop(processHandler::destroyProcess, () -> !processHandler.isProcessTerminated());
        Disposer.register(this, runContentExecutor);
        runContentExecutor.run();
    }

    private static @Nullable Runnable completionCallback(@NotNull ProcessHandler processHandler,
                                                         @Nullable Runnable afterCompletion,
                                                         boolean onlyOnSuccess) {
        if (afterCompletion == null) {
            return null;
        }
        return () -> {
            if (!onlyOnSuccess || Integer.valueOf(0).equals(processHandler.getExitCode())) {
                afterCompletion.run();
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
