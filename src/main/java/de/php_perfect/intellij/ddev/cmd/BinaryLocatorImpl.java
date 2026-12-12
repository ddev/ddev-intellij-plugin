package de.php_perfect.intellij.ddev.cmd;

import com.intellij.execution.ExecutionException;
import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.execution.process.ProcessOutput;
import com.intellij.execution.wsl.WslPath;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.SystemInfo;
import com.intellij.util.EnvironmentUtil;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

public class BinaryLocatorImpl implements BinaryLocator {
    private static final @NotNull Logger LOG = Logger.getInstance(BinaryLocatorImpl.class);

    private static final @NotNull String DDEV_COMMAND = "ddev";
    private static final @NotNull String WHICH_COMMAND = "which";
    private static final @NotNull List<String> DEFAULT_WINDOWS_EXTENSIONS = List.of(".exe", ".cmd", ".bat", ".com");

    private static final int BINARY_LOOKUP_TIMEOUT = 15_000;

    @Override
    public @Nullable String findInPath(@NotNull Project project) {
        return findInPath(project.getBasePath(), SystemInfo.isWindows);
    }

    static @Nullable String findInPath(@Nullable String projectDir, boolean windows) {
        if (windows && projectDir != null && WslPath.parseWindowsUncPath(projectDir) != null) {
            return findInWslPath(projectDir);
        }

        return findInNativePath(
                EnvironmentUtil.getValue("PATH"),
                windows ? EnvironmentUtil.getValue("PATHEXT") : null,
                File.pathSeparator,
                windows
        );
    }

    static @Nullable String findInNativePath(@Nullable String pathValue, @Nullable String pathExt,
                                             @NotNull String pathSeparator, boolean windows) {
        if (pathValue == null || pathValue.isBlank()) {
            return null;
        }

        final List<String> candidates = candidateNames(pathExt, windows);
        for (String rawEntry : pathValue.split(Pattern.quote(pathSeparator))) {
            final Path dir = parsePathDir(rawEntry, windows);
            if (dir == null) {
                continue;
            }
            for (String candidateName : candidates) {
                final Path candidate = dir.resolve(candidateName);
                if (Files.isRegularFile(candidate) && (windows || Files.isExecutable(candidate))) {
                    return candidate.toAbsolutePath().toString();
                }
            }
        }
        return null;
    }

    private static @NotNull List<String> candidateNames(@Nullable String pathExt, boolean windows) {
        if (!windows) {
            return List.of(DDEV_COMMAND);
        }

        final List<String> names = new ArrayList<>();
        if (pathExt != null && !pathExt.isBlank()) {
            for (String ext : pathExt.split(";")) {
                final String trimmed = ext.strip();
                if (trimmed.startsWith(".") && trimmed.length() > 1) {
                    names.add(DDEV_COMMAND + trimmed.toLowerCase(Locale.ROOT));
                }
            }
        }
        if (names.isEmpty()) {
            for (String ext : DEFAULT_WINDOWS_EXTENSIONS) {
                names.add(DDEV_COMMAND + ext);
            }
        }
        return names;
    }

    private static @Nullable Path parsePathDir(@NotNull String rawEntry, boolean windows) {
        String entry = rawEntry.strip();
        if (windows && entry.length() >= 2 && entry.startsWith("\"") && entry.endsWith("\"")) {
            entry = entry.substring(1, entry.length() - 1).strip();
        }
        if (entry.isEmpty()) {
            return null;
        }
        try {
            final Path dir = Path.of(entry);
            return dir.isAbsolute() ? dir : null;
        } catch (InvalidPathException ignored) {
            return null;
        }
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
