package de.php_perfect.intellij.ddev.cmd;

import com.intellij.execution.ExecutionException;
import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.execution.process.ProcessOutput;
import com.intellij.execution.wsl.WslPath;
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
        final String lookup = WhichProvider.getWhichCommand(projectDir);
        if (WHERE_COMMAND.equals(lookup) && projectDir != null && WslPath.parseWindowsUncPath(projectDir) != null) {
            // A missing WSL distribution must not select a native Windows binary.
            return null;
        }
        final GeneralCommandLine commandLine = buildLookupCommand(lookup, projectDir);

        try {
            final ProcessOutput processOutput = ProcessExecutor.getInstance().executeCommandLine(commandLine, BINARY_LOOKUP_TIMEOUT, true);

            if (processOutput.isTimeout() || processOutput.isCancelled() || processOutput.getExitCode() != 0) {
                return null;
            }

            return processOutput.getStdout().lines()
                    .map(String::strip)
                    .filter(BinaryLocatorImpl::isAbsoluteDdevPath)
                    .findFirst()
                    .orElse(null);
        } catch (ExecutionException exception) {
            LOG.warn("Unable to look up the ddev binary on the PATH", exception);
            return null;
        }
    }

    // WSL login shells can print banners before which. Never run one as a command,
    // or interpret a relative result in the project's working directory.
    static boolean isAbsoluteDdevPath(@NotNull String value) {
        final String path = value.replace('\\', '/');
        if (path.chars().anyMatch(Character::isISOControl) || !(path.startsWith("/")
                || (path.length() > 2 && Character.isLetter(path.charAt(0)) && path.startsWith(":/", 1)))) {
            return false;
        }
        final String name = path.substring(path.lastIndexOf('/') + 1);
        return "ddev".equalsIgnoreCase(name) || "ddev.exe".equalsIgnoreCase(name)
                || "ddev.cmd".equalsIgnoreCase(name) || "ddev.bat".equalsIgnoreCase(name)
                || "ddev.com".equalsIgnoreCase(name);
    }

    static @NotNull GeneralCommandLine buildLookupCommand(@NotNull String whichCommand, @Nullable String projectDir) {
        if (WHERE_COMMAND.equals(whichCommand)) {
            // Scope Windows where to PATH outside project dir.
            final String systemRoot = System.getenv("SystemRoot");
            final String safeDir = (systemRoot != null && !systemRoot.isBlank())
                    ? systemRoot
                    : System.getProperty("java.io.tmpdir");
            return new GeneralCommandLine(whichCommand, WINDOWS_PATH_DDEV_COMMAND).withWorkDirectory(safeDir);
        }
        return new GeneralCommandLine(whichCommand, DDEV_COMMAND).withWorkDirectory(
                projectDir != null ? projectDir : System.getProperty("java.io.tmpdir"));
    }
}
