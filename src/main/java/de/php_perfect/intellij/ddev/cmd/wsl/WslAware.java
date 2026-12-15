package de.php_perfect.intellij.ddev.cmd.wsl;

import com.intellij.execution.ExecutionException;
import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.execution.wsl.WSLCommandLineOptions;
import com.intellij.execution.wsl.WSLDistribution;
import com.intellij.execution.wsl.WslPath;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.progress.EmptyProgressIndicator;
import com.intellij.openapi.progress.ProgressManager;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

public class WslAware {
    private WslAware() {
    }

    public static <T extends GeneralCommandLine> T patchCommandLine(T commandLine) throws ExecutionException {
        return patchCommandLine(commandLine, false);
    }

    public static <T extends GeneralCommandLine> T patchCommandLine(T commandLine, boolean loginShell) throws ExecutionException {
        if (commandLine.getWorkDirectory() == null) {
            return commandLine;
        }
        final String workDir = commandLine.getWorkDirectory().getPath();
        WSLDistribution distribution = WslPath.getDistributionByWindowsUncPath(workDir);

        if (distribution == null) {
            if (isWslPath(workDir)) {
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
                patched.set(patchCommandLine(commandLine));
            } catch (ExecutionException exception) {
                failure.set(exception);
            }
        }, new EmptyProgressIndicator());
        if (failure.get() != null) {
            throw failure.get();
        }
        return patched.get();
    }

    public static boolean isWslPath(@Nullable String path) {
        return path != null && WslPath.parseWindowsUncPath(path) != null;
    }

    /**
     * Maps a host file path into the WSL distribution of {@code workingDirectory} when needed.
     * Returns {@code null} if the project is inside WSL and the path cannot be addressed from that distribution.
     */
    public static @Nullable String toCommandPath(@NotNull String path, @Nullable String workingDirectory) {
        if (!isWslPath(workingDirectory)) {
            return path;
        }
        final WSLDistribution distribution = WslPath.getDistributionByWindowsUncPath(workingDirectory);
        if (distribution == null) {
            return null;
        }
        try {
            return distribution.getWslPath(Path.of(path));
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    /**
     * Maps {@code path} off the EDT inside a progress indicator context and delivers the result on the EDT.
     */
    public static void mapCommandPathAsync(@NotNull String path, @Nullable String workingDirectory,
                                           @NotNull Consumer<@Nullable String> callback) {
        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            final String[] mappedPath = new String[1];
            ProgressManager.getInstance().runProcess(
                    () -> mappedPath[0] = toCommandPath(path, workingDirectory),
                    new EmptyProgressIndicator()
            );
            ApplicationManager.getApplication().invokeLater(() -> callback.accept(mappedPath[0]), ModalityState.nonModal());
        });
    }

    @NotNull
    private static <T extends GeneralCommandLine> T applyWslPatch(T generalCommandLine, WSLDistribution distribution, boolean loginShell) throws ExecutionException {
        WSLCommandLineOptions options = new WSLCommandLineOptions()
                .setExecuteCommandInLoginShell(loginShell);

        return distribution.patchCommandLine(generalCommandLine, null, options);
    }
}
