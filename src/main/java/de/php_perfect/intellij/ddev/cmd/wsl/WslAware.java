package de.php_perfect.intellij.ddev.cmd.wsl;

import com.intellij.execution.ExecutionException;
import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.execution.wsl.WSLCommandLineOptions;
import com.intellij.execution.wsl.WSLDistribution;
import com.intellij.execution.wsl.WslPath;
import com.intellij.openapi.progress.EmptyProgressIndicator;
import com.intellij.openapi.progress.ProgressManager;
import org.jetbrains.annotations.NotNull;

import java.util.concurrent.atomic.AtomicReference;

public class WslAware {
    private WslAware() {
    }

    public static <T extends GeneralCommandLine> T patchCommandLine(T commandLine) {
        try {
            return patchCommandLine(commandLine, false);
        } catch (ExecutionException ignored) {
            // Preserve the existing single-argument API for legacy console callers.
            return commandLine;
        }
    }

    public static <T extends GeneralCommandLine> T patchCommandLine(T commandLine, boolean loginShell) throws ExecutionException {
        if (commandLine.getWorkDirectory() == null) {
            return commandLine;
        }
        WSLDistribution distribution = WslPath.getDistributionByWindowsUncPath(commandLine.getWorkDirectory().getPath());

        if (distribution == null) {
            if (WslPath.parseWindowsUncPath(commandLine.getWorkDirectory().getPath()) != null) {
                throw new ExecutionException("The selected WSL distribution is unavailable");
            }
            return commandLine;
        }
        // A failed patch must never turn a WSL operation into a native Windows operation.
        return applyWslPatch(commandLine, distribution, loginShell);
    }

    /** WSL launches from the console require a progress indicator. */
    public static <T extends GeneralCommandLine> T patchWithProgress(T commandLine) throws ExecutionException {
        final AtomicReference<T> patched = new AtomicReference<>();
        final AtomicReference<ExecutionException> failure = new AtomicReference<>();
        ProgressManager.getInstance().runProcess(() -> {
            try {
                patched.set(patchCommandLine(commandLine, false));
            } catch (ExecutionException exception) {
                failure.set(exception);
            }
        }, new EmptyProgressIndicator());
        if (failure.get() != null) {
            throw failure.get();
        }
        return patched.get();
    }

    @NotNull
    private static <T extends GeneralCommandLine> T applyWslPatch(T generalCommandLine, WSLDistribution distribution, boolean loginShell) throws ExecutionException {
        WSLCommandLineOptions options = new WSLCommandLineOptions()
                .setExecuteCommandInLoginShell(loginShell);

        return distribution.patchCommandLine(generalCommandLine, null, options);
    }
}
