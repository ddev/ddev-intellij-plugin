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
import java.util.function.BinaryOperator;
import java.util.function.Consumer;

public class WslAware {
    private WslAware() {
    }

    public static <T extends GeneralCommandLine> T patchCommandLine(T commandLine) {
        return patchCommandLine(commandLine, false);
    }

    public static <T extends GeneralCommandLine> T patchCommandLine(T commandLine, boolean loginShell) {
        if (commandLine.getWorkDirectory() == null) {
            return commandLine;
        }
        WSLDistribution distribution = WslPath.getDistributionByWindowsUncPath(commandLine.getWorkDirectory().getPath());

        if (distribution == null) {
            return commandLine;
        }

        try {
            return applyWslPatch(commandLine, distribution, loginShell);
        } catch (ExecutionException ignored) {
            return commandLine;
        }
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
            final String wslPath = distribution.getWslPath(Path.of(path));
            return wslPath != null && wslPath.startsWith("/") && !wslPath.startsWith("//") ? wslPath : null;
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    /**
     * Maps {@code path} off the EDT inside a progress indicator context and delivers the result on the EDT.
     */
    public static void mapCommandPathAsync(@NotNull String path, @Nullable String workingDirectory,
                                           @NotNull BinaryOperator<String> pathMapper,
                                           @NotNull Consumer<@Nullable String> callback) {
        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            final String[] mappedPath = new String[1];
            ProgressManager.getInstance().runProcess(
                    () -> mappedPath[0] = pathMapper.apply(path, workingDirectory),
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
