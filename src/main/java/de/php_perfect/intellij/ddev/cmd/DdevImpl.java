package de.php_perfect.intellij.ddev.cmd;

import com.google.gson.reflect.TypeToken;
import com.intellij.execution.ExecutionException;
import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.execution.process.ProcessOutput;
import com.intellij.openapi.project.Project;
import de.php_perfect.intellij.ddev.cmd.parser.JsonParser;
import de.php_perfect.intellij.ddev.cmd.parser.JsonParserException;
import de.php_perfect.intellij.ddev.cmd.wsl.WslAware;
import de.php_perfect.intellij.ddev.version.Version;
import org.apache.commons.compress.utils.Lists;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class DdevImpl implements Ddev {
    // Short timeout for simple version command that should be nearly instant
    private static final int VERSION_COMMAND_TIMEOUT = 15_000;

    // Medium timeout for detailed version command with JSON parsing
    private static final int DETAILED_VERSION_COMMAND_TIMEOUT = 30_000;

    // Long timeout for status commands due to possibly being blocked by ddev being busy
    private static final int STATUS_COMMAND_TIMEOUT = 300_000;

    // Only the version token itself, so JSON-formatted output (json-output enabled globally) is matched as well
    private static final Pattern VERSION_PATTERN = Pattern.compile("ddev version (v\\d[\\w.\\-]*)");

    // Medium timeout for add-on listing which may fetch the registry from the network
    private static final int ADD_ON_LIST_COMMAND_TIMEOUT = 60_000;

    @Override
    public @NotNull Version version(@NotNull String binary, @NotNull Project project) throws CommandFailedException {
        final String versionString = this.executePlainCommand(createDdevCommandLine(binary, "--version", project, false));

        if (versionString.isBlank()) {
            throw new CommandFailedException("DDEV returned no output for 'ddev --version'");
        }

        final Matcher m = VERSION_PATTERN.matcher(versionString);

        if (m.find()) {
            return new Version(m.group(1));
        }

        throw new CommandFailedException("Unexpected output of ddev version command: " + versionString);
    }

    public @NotNull Versions detailedVersions(final @NotNull String binary, final @NotNull Project project) throws CommandFailedException {
        return execute(binary, "version", Versions.class, project, DETAILED_VERSION_COMMAND_TIMEOUT);
    }

    public @NotNull Description describe(final @NotNull String binary, final @NotNull Project project) throws CommandFailedException {
        return execute(binary, "describe", Description.class, project, STATUS_COMMAND_TIMEOUT);
    }

    @Override
    public @NotNull Description describeProject(final @NotNull String binary, final @NotNull Project project, final @NotNull String projectName) throws CommandFailedException {
        return execute(binary, List.of("describe", projectName), Description.class, project, STATUS_COMMAND_TIMEOUT);
    }

    @Override
    public @NotNull List<AddOn> listAddOns(final @NotNull String binary, final @NotNull Project project) throws CommandFailedException {
        final Type type = TypeToken.getParameterized(List.class, AddOn.class).getType();
        final List<AddOn> addOns = executeNullable(binary, List.of("add-on", "list", "--all"), type, project, ADD_ON_LIST_COMMAND_TIMEOUT, null);
        return Objects.requireNonNullElse(addOns, List.of());
    }

    @Override
    public @NotNull List<InstalledAddOn> listInstalledAddOns(final @NotNull String binary, final @NotNull Project project) throws CommandFailedException {
        return this.listInstalledAddOns(binary, project, null);
    }

    @Override
    public @NotNull List<InstalledAddOn> listInstalledAddOns(final @NotNull String binary, final @NotNull Project project,
                                                             final @Nullable String workingDirectory) throws CommandFailedException {
        final Type type = TypeToken.getParameterized(List.class, InstalledAddOn.class).getType();
        final List<InstalledAddOn> addOns = executeNullable(binary, List.of("add-on", "list", "--installed"), type, project, ADD_ON_LIST_COMMAND_TIMEOUT, workingDirectory);
        return Objects.requireNonNullElse(addOns, List.of());
    }

    @Override
    public @NotNull List<DdevProject> listProjects(final @NotNull String binary, final @NotNull Project project) throws CommandFailedException {
        final Type type = TypeToken.getParameterized(List.class, DdevProject.class).getType();
        final String output = executeOutput(binary, List.of("list"), project, STATUS_COMMAND_TIMEOUT, null);
        final List<DdevProject> projects;
        try {
            projects = Objects.requireNonNullElse(JsonParser.getInstance().parsePayload(output, type), List.of());
        } catch (JsonParserException exception) {
            throw new CommandFailedException("Failed to parse DDEV project list", exception);
        }
        // A failed pre-describe hook can leave a null entry even with a successful list exit.
        if (projects.stream().anyMatch(item -> item == null || item.getName() == null || item.getName().isBlank()
                || item.getAppRoot() == null || item.getAppRoot().isBlank())) {
            throw new CommandFailedException("DDEV returned an incomplete project list");
        }
        return projects.stream()
                .map(item -> item.withAppRoot(WslAware.toHostPath(item.getAppRoot(), project.getBasePath())))
                .toList();
    }

    @Override
    public @NotNull List<Snapshot> listSnapshots(final @NotNull String binary, final @NotNull Project project) throws CommandFailedException {
        return this.listSnapshots(binary, project, null);
    }

    @Override
    public @NotNull List<Snapshot> listSnapshots(final @NotNull String binary, final @NotNull Project project, final @Nullable String workingDirectory) throws CommandFailedException {
        // The raw payload maps each project name to its snapshot list (null when there are none).
        final Type listType = TypeToken.getParameterized(List.class, Snapshot.class).getType();
        final Type type = TypeToken.getParameterized(Map.class, String.class, listType).getType();
        final Map<String, List<Snapshot>> snapshotsByProject = Objects.requireNonNullElse(
                executeNullable(binary, List.of("snapshot", "--list"), type, project, STATUS_COMMAND_TIMEOUT, workingDirectory),
                Map.of());

        if (snapshotsByProject.size() > 1) {
            throw new CommandFailedException("Snapshot list spans more than one project");
        }
        return snapshotsByProject.values().stream()
                .filter(Objects::nonNull)
                .flatMap(List::stream)
                .filter(Objects::nonNull)
                .filter(snapshot -> snapshot.getName() != null && !snapshot.getName().isBlank())
                .toList();
    }

    @Override
    public boolean supportsSeedSnapshot(@NotNull String binary, @NotNull Project project,
                                        @Nullable String workingDirectory) throws CommandFailedException {
        final GeneralCommandLine help = createDdevCommandLine(binary, List.of("start", "--help"), project, false, workingDirectory);
        return executePlainCommand(help).lines().anyMatch(line -> line.stripLeading().startsWith("--seed-snapshot "));
    }

    private @NotNull String executePlainCommand(@NotNull GeneralCommandLine commandLine) throws CommandFailedException {
        try {
            final ProcessOutput processOutput = ProcessExecutor.getInstance().executeCommandLine(commandLine, VERSION_COMMAND_TIMEOUT, false);

            if (processOutput.isCancelled()) {
                throw new CommandFailedException("DDEV command was canceled");
            }
            if (processOutput.isTimeout()) {
                final String workDir = commandLine.getWorkDirectory() != null ? commandLine.getWorkDirectory().getPath() : "<unknown>";
                throw new CommandFailedException("Command timed out after " + (VERSION_COMMAND_TIMEOUT / 1000)
                        + " seconds: " + commandLine.getCommandLineString() + " in " + workDir);
            }

            if (processOutput.getExitCode() != 0) {
                throw new CommandFailedException("Command '" + commandLine.getCommandLineString()
                        + "' returned non zero exit code " + processOutput,
                        DdevErrorOutput.extractMessage(processOutput.getStderr()));
            }

            return processOutput.getStdout();
        } catch (ExecutionException exception) {
            throw new CommandFailedException("Failed to execute " + commandLine.getCommandLineString(),
                    exception);
        }
    }

    private @NotNull <T> T execute(final @NotNull String binary, final @NotNull String action, final @NotNull Type type, final @NotNull Project project, int timeout) throws CommandFailedException {
        return execute(binary, List.of(action), type, project, timeout);
    }

    private @NotNull <T> T execute(final @NotNull String binary, final @NotNull List<String> actionArguments, final @NotNull Type type, final @NotNull Project project, int timeout) throws CommandFailedException {
        return execute(binary, actionArguments, type, project, timeout, null);
    }

    private @NotNull <T> T execute(final @NotNull String binary, final @NotNull List<String> actionArguments, final @NotNull Type type, final @NotNull Project project, int timeout, final @Nullable String workingDirectory) throws CommandFailedException {
        final String output = executeOutput(binary, actionArguments, project, timeout, workingDirectory);
        try {
            return JsonParser.getInstance().parse(output, type);
        } catch (JsonParserException exception) {
            throw new CommandFailedException("Failed to parse DDEV JSON output", exception);
        }
    }

    private @Nullable <T> T executeNullable(final @NotNull String binary, final @NotNull List<String> actionArguments, final @NotNull Type type, final @NotNull Project project, int timeout, final @Nullable String workingDirectory) throws CommandFailedException {
        final String output = executeOutput(binary, actionArguments, project, timeout, workingDirectory);
        try {
            return JsonParser.getInstance().parseNullable(output, type);
        } catch (JsonParserException exception) {
            throw new CommandFailedException("Failed to parse DDEV JSON output", exception);
        }
    }

    private @NotNull String executeOutput(final @NotNull String binary,
                                          final @NotNull List<String> actionArguments,
                                          final @NotNull Project project, int timeout,
                                          final @Nullable String workingDirectory) throws CommandFailedException {
        final GeneralCommandLine commandLine = createDdevCommandLine(
                binary, actionArguments, project, true, workingDirectory);
        try {
            final ProcessOutput processOutput = ProcessExecutor.getInstance()
                    .executeCommandLine(commandLine, timeout, false);
            if (processOutput.isCancelled()) {
                throw new CommandFailedException("DDEV command was canceled");
            }
            if (processOutput.isTimeout()) {
                final String workDir = commandLine.getWorkDirectory() != null ? commandLine.getWorkDirectory().getPath() : "<unknown>";
                throw new CommandFailedException("Command timed out after " + (timeout / 1000)
                        + " seconds: " + commandLine.getCommandLineString() + " in " + workDir);
            }
            if (processOutput.getExitCode() != 0) {
                throw new CommandFailedException("Command '" + commandLine.getCommandLineString()
                        + "' returned non zero exit code " + processOutput,
                        DdevErrorOutput.extractMessage(processOutput.getStderr()));
            }
            if (processOutput.getStdout().isBlank()) {
                throw new CommandFailedException("Command '" + commandLine.getCommandLineString()
                        + "' returned no output", DdevErrorOutput.extractMessage(processOutput.getStderr()));
            }
            return processOutput.getStdout();
        } catch (ExecutionException exception) {
            throw new CommandFailedException("Failed to execute " + commandLine.getCommandLineString(),
                    exception);
        }
    }

    private @NotNull GeneralCommandLine createDdevCommandLine(final @NotNull String binary, final @NotNull String action, final @NotNull Project project, boolean json) {
        return this.createDdevCommandLine(binary, List.of(action), project, json, null);
    }

    private @NotNull GeneralCommandLine createDdevCommandLine(final @NotNull String binary, final @NotNull List<String> actionArguments, final @NotNull Project project, boolean json, final @Nullable String workingDirectory) {
        final ArrayList<String> arguments = Lists.newArrayList();
        arguments.add(binary);
        arguments.addAll(actionArguments);

        if (json) {
            arguments.add("--json-output");
        }

        return new GeneralCommandLine(arguments)
                .withWorkDirectory(workingDirectory != null ? workingDirectory : project.getBasePath())
                .withEnvironment("DDEV_NONINTERACTIVE", "true");
    }
}
