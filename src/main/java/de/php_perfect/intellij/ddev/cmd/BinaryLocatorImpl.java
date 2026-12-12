package de.php_perfect.intellij.ddev.cmd;

import com.intellij.execution.ExecutionException;
import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.execution.configurations.PathEnvironmentVariableUtil;
import com.intellij.execution.process.ProcessOutput;
import com.intellij.execution.wsl.WslPath;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.SystemInfo;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.File;

public class BinaryLocatorImpl implements BinaryLocator {
    private static final @NotNull Logger LOG = Logger.getInstance(BinaryLocatorImpl.class);

    private static final @NotNull String DDEV_COMMAND = "ddev";
    private static final @NotNull String WHICH_COMMAND = "which";

    private static final int BINARY_LOOKUP_TIMEOUT = 15_000;

    @Override
    public @Nullable String findInPath(@NotNull Project project) {
        return findInPath(project.getBasePath(), SystemInfo.isWindows);
    }

    static @Nullable String findInPath(@Nullable String projectDir, boolean windows) {
        if (windows && projectDir != null && WslPath.parseWindowsUncPath(projectDir) != null) {
            return findInWslPath(projectDir);
        }

        final File binary = PathEnvironmentVariableUtil.findExecutableInPathOnAnyOS(DDEV_COMMAND);
        return binary != null ? binary.getAbsolutePath() : null;
    }

    private static @Nullable String findInWslPath(@NotNull String projectDir) {
        if (WslPath.getDistributionByWindowsUncPath(projectDir) == null) {
            LOG.warn("No WSL distribution found for project directory " + projectDir);
            return null;
        }

        final GeneralCommandLine commandLine = new GeneralCommandLine(WHICH_COMMAND, DDEV_COMMAND).withWorkDirectory(projectDir);

        try {
            final ProcessOutput processOutput = ProcessExecutor.getInstance().executeCommandLine(commandLine, BINARY_LOOKUP_TIMEOUT, true);

            if (processOutput.isTimeout()) {
                LOG.warn("Looking up the ddev binary on the WSL PATH timed out after " + (BINARY_LOOKUP_TIMEOUT / 1000) + " seconds");
                return null;
            }

            if (processOutput.isCancelled() || processOutput.getExitCode() != 0) {
                return null;
            }

            return processOutput.getStdout().lines()
                    .map(String::strip)
                    .filter(line -> line.startsWith("/"))
                    .reduce((first, second) -> second)
                    .orElse(null);
        } catch (ExecutionException exception) {
            LOG.warn("Unable to look up the ddev binary on the WSL PATH", exception);
            return null;
        }
    }
}
