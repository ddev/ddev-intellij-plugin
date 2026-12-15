package de.php_perfect.intellij.ddev.cmd;

import com.google.gson.reflect.TypeToken;
import com.intellij.execution.ExecutionException;
import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.execution.process.ProcessOutput;
import com.intellij.openapi.project.Project;
import de.php_perfect.intellij.ddev.cmd.parser.JsonParser;
import de.php_perfect.intellij.ddev.cmd.parser.JsonParserException;
import de.php_perfect.intellij.ddev.util.DdevProjectRoot;
import de.php_perfect.intellij.ddev.version.Version;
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

    @Override
    public @NotNull Version version(@NotNull String binary, @NotNull Project project) throws CommandFailedException {
        final String versionString = this.executeVersionCommand(binary, project);

        if (versionString.isBlank()) {
            throw new CommandFailedException("DDEV returned no output for 'ddev --version'");
        }

        final Matcher m = VERSION_PATTERN.matcher(versionString);

        if (m.find()) {
            return new Version(m.group(1));
        }

        throw new CommandFailedException("Unexpected output of ddev version command");
    }

    public @NotNull Versions detailedVersions(final @NotNull String binary, final @NotNull Project project) throws CommandFailedException {
        return execute(binary, "version", Versions.class, project, DETAILED_VERSION_COMMAND_TIMEOUT);
    }

    public @NotNull Description describe(final @NotNull String binary, final @NotNull Project project) throws CommandFailedException {
        return execute(binary, "describe", Description.class, project, STATUS_COMMAND_TIMEOUT);
    }

    @Override
    public @NotNull List<Snapshot> listSnapshots(final @NotNull String binary, final @NotNull Project project) throws CommandFailedException {
        // The raw payload maps each project name to its snapshot list (null when there are none).
        final Type listType = TypeToken.getParameterized(List.class, Snapshot.class).getType();
        final Type type = TypeToken.getParameterized(Map.class, String.class, listType).getType();
        final Map<String, List<Snapshot>> snapshotsByProject = execute(binary, List.of("snapshot", "--list"), type, project, DETAILED_VERSION_COMMAND_TIMEOUT);

        return snapshotsByProject.values().stream()
                .filter(Objects::nonNull)
                .flatMap(List::stream)
                .toList();
    }

    @Override
    public @NotNull List<AddOn> listAddOns(final @NotNull String binary, final @NotNull Project project) throws CommandFailedException {
        final Type type = TypeToken.getParameterized(List.class, AddOn.class).getType();
        final List<AddOn> addOns = executeNullable(binary, List.of("add-on", "list", "--all"), type, project, DETAILED_VERSION_COMMAND_TIMEOUT);
        return Objects.requireNonNullElse(addOns, List.of());
    }

    @Override
    public @NotNull List<InstalledAddOn> listInstalledAddOns(final @NotNull String binary, final @NotNull Project project) throws CommandFailedException {
        final Type type = TypeToken.getParameterized(List.class, InstalledAddOn.class).getType();
        final List<InstalledAddOn> addOns = executeNullable(binary, List.of("add-on", "list", "--installed"), type, project, DETAILED_VERSION_COMMAND_TIMEOUT);
        return Objects.requireNonNullElse(addOns, List.of());
    }

    private @NotNull String executeVersionCommand(final @NotNull String binary, final @NotNull Project project) throws CommandFailedException {
        final GeneralCommandLine commandLine = createDdevCommandLine(binary, "--version", project, false);
        // Capture before execution, since WSL patching mutates GeneralCommandLine in place.
        final String commandSummary = CommandLineSummary.format(commandLine);

        try {
            final ProcessOutput processOutput = ProcessExecutor.getInstance().executeCommandLine(commandLine, VERSION_COMMAND_TIMEOUT, false);

            if (processOutput.isTimeout()) {
                throw new CommandFailedException("Command timed out after " + (VERSION_COMMAND_TIMEOUT / 1000) + " seconds: " + commandSummary);
            }

            if (processOutput.getExitCode() != 0) {
                throw new CommandFailedException("Command '" + commandSummary + "' returned non zero exit code " + processOutput.getExitCode(),
                        DdevErrorOutput.extractMessage(processOutput.getStderr()));
            }

            return processOutput.getStdout();
        } catch (ExecutionException exception) {
            throw new CommandFailedException("Failed to execute " + commandSummary, exception);
        }
    }

    private @NotNull <T> T execute(final @NotNull String binary, final @NotNull String action, final @NotNull Type type, final @NotNull Project project, int timeout) throws CommandFailedException {
        return execute(binary, List.of(action), type, project, timeout);
    }

    private @NotNull <T> T execute(final @NotNull String binary, final @NotNull List<String> actionArguments, final @NotNull Type type, final @NotNull Project project, int timeout) throws CommandFailedException {
        final GeneralCommandLine commandLine = createDdevCommandLine(binary, actionArguments, project, true);
        final String commandSummary = CommandLineSummary.format(commandLine);
        final String stdout = executeJsonStdout(commandLine, commandSummary, timeout);

        try {
            return JsonParser.getInstance().parse(stdout, type);
        } catch (JsonParserException exception) {
            throw new CommandFailedException("Failed to parse output of command '" + commandSummary + "'", exception);
        }
    }

    private @Nullable <T> T executeNullable(final @NotNull String binary, final @NotNull List<String> actionArguments, final @NotNull Type type, final @NotNull Project project, int timeout) throws CommandFailedException {
        final GeneralCommandLine commandLine = createDdevCommandLine(binary, actionArguments, project, true);
        final String commandSummary = CommandLineSummary.format(commandLine);
        final String stdout = executeJsonStdout(commandLine, commandSummary, timeout);

        try {
            return JsonParser.getInstance().parseNullable(stdout, type);
        } catch (JsonParserException exception) {
            throw new CommandFailedException("Failed to parse output of command '" + commandSummary + "'", exception);
        }
    }

    private @NotNull String executeJsonStdout(final @NotNull GeneralCommandLine commandLine, final @NotNull String commandSummary, int timeout) throws CommandFailedException {
        try {
            final ProcessOutput processOutput = ProcessExecutor.getInstance().executeCommandLine(commandLine, timeout, false);

            if (processOutput.isTimeout()) {
                throw new CommandFailedException("Command timed out after " + (timeout / 1000) + " seconds: " + commandSummary);
            }

            if (processOutput.getExitCode() != 0) {
                throw new CommandFailedException("Command '" + commandSummary + "' returned non zero exit code " + processOutput.getExitCode(),
                        DdevErrorOutput.extractMessage(processOutput.getStderr()));
            }

            if (processOutput.getStdout().isBlank()) {
                throw new CommandFailedException("Command '" + commandSummary + "' returned no output",
                        DdevErrorOutput.extractMessage(processOutput.getStderr()));
            }

            return processOutput.getStdout();
        } catch (ExecutionException exception) {
            throw new CommandFailedException("Failed to execute " + commandSummary, exception);
        }
    }

    private @NotNull GeneralCommandLine createDdevCommandLine(final @NotNull String binary, final @NotNull String action, final @NotNull Project project, boolean json) {
        return this.createDdevCommandLine(binary, List.of(action), project, json);
    }

    private @NotNull GeneralCommandLine createDdevCommandLine(final @NotNull String binary, final @NotNull List<String> actionArguments, final @NotNull Project project, boolean json) {
        final ArrayList<String> arguments = new ArrayList<>();
        arguments.add(binary);
        arguments.addAll(actionArguments);

        if (json) {
            arguments.add("--json-output");
        }

        return new GeneralCommandLine(arguments)
                .withWorkDirectory(DdevProjectRoot.of(project))
                .withEnvironment("DDEV_NONINTERACTIVE", "true");
    }
}
