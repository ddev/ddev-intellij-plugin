package de.php_perfect.intellij.ddev.expose;

import com.intellij.execution.ExecutionException;
import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.execution.process.ProcessOutput;
import com.intellij.execution.wsl.WSLDistribution;
import com.intellij.execution.wsl.WslPath;
import com.intellij.openapi.application.PathManager;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.SystemInfo;
import de.php_perfect.intellij.ddev.cmd.Description;
import de.php_perfect.intellij.ddev.cmd.ProcessExecutor;
import de.php_perfect.intellij.ddev.settings.DdevWorkspaceSettings;
import de.php_perfect.intellij.ddev.state.DdevConfigLoader;
import de.php_perfect.intellij.ddev.state.DdevStateManager;
import de.php_perfect.intellij.ddev.state.State;
import de.php_perfect.intellij.ddev.version.Version;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Prepares the launcher directory of a project's exposed commands.
 */
public final class ExposedLaunchers {
    private static final Logger LOG = Logger.getInstance(ExposedLaunchers.class);
    // DDEV 1.24.7 made `ddev exec` return the command's exit code and added --quiet.
    private static final @NotNull Version QUIET_EXEC_VERSION = new Version("1.24.7");
    private static final int CHMOD_TIMEOUT = 15_000;
    private static final Set<String> WSL_CHMOD_VERIFIED = ConcurrentHashMap.newKeySet();

    private ExposedLaunchers() {
    }

    /**
     * Writes the launchers and returns their directory as a local path to put on the terminal's
     * PATH, or {@code null} when nothing is exposed. For WSL projects the directory lies inside the
     * distribution, and the terminal translates it to the distribution's path.
     */
    @SuppressWarnings("deprecation")
    public static @Nullable String prepare(@NotNull Project project) {
        if (!com.intellij.ide.impl.TrustedProjects.isTrusted(project)) {
            return null;
        }
        final String projectRoot = project.getBasePath();
        if (projectRoot == null) {
            return null;
        }

        final List<ExposedCommands.Launcher> launchers = ExposedCommands.launchers(project);
        final State state = DdevStateManager.getInstance(project).getState();
        final WslPath wslProject = SystemInfo.isWindows ? WslPath.parseWindowsUncPath(projectRoot) : null;
        final String directoryPath = resolveLauncherDirectory(project, wslProject);
        if (directoryPath == null) {
            return null;
        }

        final boolean configured = state.isConfigured() || DdevConfigLoader.getInstance(project).exists();
        final String ddevBinary = resolveDdevBinary(project, state);
        if (launchers.isEmpty() || !configured || ddevBinary == null) {
            clearStaleLaunchers(directoryPath);
            return null;
        }

        final String projectName = resolveProjectName(state, projectRoot);
        final Version version = state.getDdevVersion();
        final boolean quietFlag = version != null && version.compareTo(QUIET_EXEC_VERSION) >= 0;

        try {
            if (wslProject != null) {
                final Path wslDir = Path.of(directoryPath);
                final LauncherWriter.WriteResult result = LauncherWriter.write(wslDir, LauncherWriter.Target.WSL, projectName,
                        wslProject.getLinuxPath(), ddevBinary, launchers, quietFlag);
                ensureWslExecutable(directoryPath, wslDir, projectRoot, result);
                return directoryPath;
            }

            final Path directory = Path.of(directoryPath);
            LauncherWriter.write(directory, SystemInfo.isWindows ? LauncherWriter.Target.WINDOWS : LauncherWriter.Target.UNIX,
                    projectName, projectRoot, ddevBinary, launchers, quietFlag);
            return directory.toString();
        } catch (IOException exception) {
            LOG.info("Could not write the exposed DDEV commands", exception);
            return null;
        }
    }

    static @Nullable String resolveLauncherDirectory(@NotNull Project project, @Nullable WslPath wslProject) {
        if (wslProject != null) {
            final WSLDistribution distribution = wslProject.getDistribution();
            final String userHome = distribution.getUserHome();
            if (userHome == null || userHome.isBlank()) {
                return null;
            }
            final String trimmedHome = userHome.endsWith("/") ? userHome.substring(0, userHome.length() - 1) : userHome;
            final String linuxDir = trimmedHome + "/.cache/ddev-intellij-plugin/exposed/" + project.getLocationHash();
            return distribution.getWindowsPath(linuxDir);
        }

        return Path.of(PathManager.getSystemPath(), "ddev-integration", "exposed", project.getLocationHash()).toString();
    }

    private static @Nullable String resolveDdevBinary(@NotNull Project project, @NotNull State state) {
        final String stateBinary = state.getDdevBinary();
        if (stateBinary != null && !stateBinary.isBlank()) {
            return stateBinary;
        }
        // Before DdevStateManager.initialize() finishes, state.getDdevBinary() is still null.
        // Fall back to the configured override or "ddev" on PATH so terminals restored at startup
        // still receive launchers; once initialize() finishes, listeners rewrite them with the exact path.
        if (stateBinary == null) {
            final String configured = DdevWorkspaceSettings.getInstance(project).ddevBinary.trim();
            return configured.isEmpty() ? "ddev" : configured;
        }
        // Empty string means initialization ran and confirmed DDEV is not installed.
        return null;
    }

    static @NotNull String resolveProjectName(@NotNull State state, @NotNull String projectRoot) {
        final Description description = state.getDescription();
        if (description != null && description.getName() != null && !description.getName().isBlank()) {
            return description.getName();
        }
        final String fromConfig = readProjectNameFromConfig(projectRoot);
        if (fromConfig != null && !fromConfig.isBlank()) {
            return fromConfig;
        }
        try {
            final Path fileName = Path.of(projectRoot).getFileName();
            return fileName != null ? fileName.toString() : "";
        } catch (InvalidPathException ignored) {
            return "";
        }
    }

    static @Nullable String readProjectNameFromConfig(@NotNull String projectRoot) {
        final Path ddevDir;
        try {
            ddevDir = Path.of(projectRoot, ".ddev");
        } catch (InvalidPathException ignored) {
            return null;
        }
        if (!Files.isDirectory(ddevDir)) {
            return null;
        }
        final List<Path> configFiles = new ArrayList<>();
        final Path baseConfig = ddevDir.resolve("config.yaml");
        if (Files.isRegularFile(baseConfig)) {
            configFiles.add(baseConfig);
        }
        final List<Path> overrides = new ArrayList<>();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(ddevDir, "config.*.yaml")) {
            for (Path file : stream) {
                if (Files.isRegularFile(file)) {
                    overrides.add(file);
                }
            }
        } catch (IOException ignored) {
            // Best-effort override scan.
        }
        overrides.sort(Comparator.comparing(path -> path.getFileName().toString()));
        configFiles.addAll(overrides);

        String resolved = null;
        for (Path configFile : configFiles) {
            final String parsed = parseTopLevelName(configFile);
            if (parsed != null && !parsed.isBlank()) {
                resolved = parsed;
            }
        }
        return resolved;
    }

    private static @Nullable String parseTopLevelName(@NotNull Path configFile) {
        try {
            for (String line : Files.readAllLines(configFile, StandardCharsets.UTF_8)) {
                final String parsed = parseNameLine(line);
                if (parsed != null) {
                    return parsed;
                }
            }
        } catch (IOException ignored) {
            // Fall through to default project name.
        }
        return null;
    }

    private static @Nullable String parseNameLine(@NotNull String line) {
        if (!line.startsWith("name:")) {
            return null;
        }
        String value = line.substring("name:".length()).trim();
        if (value.isEmpty() || value.startsWith("#")) {
            return null;
        }
        if ((value.startsWith("\"") || value.startsWith("'")) && value.length() >= 2) {
            final int end = value.indexOf(value.charAt(0), 1);
            if (end >= 1) {
                final String unquoted = value.substring(1, end).trim();
                return unquoted.isEmpty() ? null : unquoted;
            }
        }
        final int commentIndex = value.indexOf('#');
        if (commentIndex >= 0) {
            value = value.substring(0, commentIndex).trim();
        }
        return value.isEmpty() ? null : value;
    }

    private static void clearStaleLaunchers(@NotNull String directoryPath) {
        try {
            LauncherWriter.clear(Path.of(directoryPath));
            WSL_CHMOD_VERIFIED.remove(directoryPath);
        } catch (IOException | InvalidPathException exception) {
            LOG.debug("Could not clear stale exposed DDEV commands", exception);
        }
    }

    private static void ensureWslExecutable(@NotNull String directory, @NotNull Path directoryPath,
                                            @NotNull String projectRoot,
                                            @NotNull LauncherWriter.WriteResult result) {
        final List<Path> toChmod = new ArrayList<>();
        if (!WSL_CHMOD_VERIFIED.contains(directory)) {
            toChmod.add(directoryPath);
            toChmod.addAll(result.allBashLaunchers());
        } else {
            toChmod.addAll(result.writtenBashLaunchers());
        }
        if (toChmod.isEmpty()) {
            return;
        }
        if (makeExecutableInWsl(projectRoot, toChmod)) {
            WSL_CHMOD_VERIFIED.add(directory);
        } else {
            WSL_CHMOD_VERIFIED.remove(directory);
        }
    }

    /**
     * Files written through the \\wsl$ share do not carry the executable bit, so it is set inside the distribution.
     */
    static boolean makeExecutableInWsl(@NotNull String projectRoot, @NotNull List<Path> launchers) {
        if (launchers.isEmpty()) {
            return true;
        }

        final List<String> command = new ArrayList<>(List.of("chmod", "700"));
        for (Path launcher : launchers) {
            final WslPath wslPath = WslPath.parseWindowsUncPath(launcher.toString());
            if (wslPath != null) {
                command.add(wslPath.getLinuxPath());
            }
        }

        // The executor runs the command inside the distribution of the WSL working directory.
        final GeneralCommandLine commandLine = new GeneralCommandLine(command).withWorkDirectory(projectRoot);
        try {
            final ProcessOutput output = ProcessExecutor.getInstance().executeCommandLine(commandLine, CHMOD_TIMEOUT, false);
            if (output.isCancelled() || output.isTimeout() || output.getExitCode() != 0) {
                LOG.info("Could not make the exposed DDEV commands executable: " + output.getStderr());
                return false;
            }
            return true;
        } catch (ExecutionException exception) {
            LOG.info("Could not make the exposed DDEV commands executable", exception);
            return false;
        }
    }
}
