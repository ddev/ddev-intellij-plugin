package de.php_perfect.intellij.ddev.cmd;

import com.intellij.execution.ExecutionException;
import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.execution.process.ProcessOutput;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.project.Project;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

public class BinaryLocatorImpl implements BinaryLocator {
    private static final @NotNull Logger LOG = Logger.getInstance(BinaryLocatorImpl.class);

    private static final @NotNull String DDEV_COMMAND = "ddev";
    private static final @NotNull String WINDOWS_PATH_DDEV_COMMAND = "$PATH:ddev";
    private static final @NotNull String WHERE_COMMAND = "where";

    private static final int BINARY_LOOKUP_TIMEOUT = 15_000;

    @Override
    public @Nullable String findInPath(@NotNull Project project) {
        final String projectDir = project.getBasePath();
        final GeneralCommandLine commandLine = buildLookupCommand(WhichProvider.getWhichCommand(projectDir), projectDir);

        try {
            final ProcessOutput processOutput = ProcessExecutor.getInstance().executeCommandLine(commandLine, BINARY_LOOKUP_TIMEOUT, true);

            if (processOutput.getExitCode() != 0) {
                return null;
            }

            return processOutput.getStdout().lines()
                    .map(String::strip)
                    .filter(line -> !line.isEmpty())
                    .findFirst()
                    .orElse(null);
        } catch (ExecutionException exception) {
            LOG.warn("Unable to look up the ddev binary on the PATH", exception);
            return null;
        }
    }

    static @NotNull GeneralCommandLine buildLookupCommand(@NotNull String whichCommand, @Nullable String projectDir) {
        if (WHERE_COMMAND.equals(whichCommand)) {
            // Windows `where` searches the current directory before PATH unless scoped with $PATH:
            // and must not run with an untrusted project directory as its working directory.
            final String systemRoot = System.getenv("SystemRoot");
            final String safeDir = (systemRoot != null && !systemRoot.isBlank())
                    ? systemRoot
                    : System.getProperty("java.io.tmpdir");
            return new GeneralCommandLine(whichCommand, WINDOWS_PATH_DDEV_COMMAND).withWorkDirectory(safeDir);
        }
        return new GeneralCommandLine(whichCommand, DDEV_COMMAND).withWorkDirectory(projectDir);
    }
}
