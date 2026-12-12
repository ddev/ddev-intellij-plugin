package de.php_perfect.intellij.ddev.cmd;

import com.google.gson.annotations.SerializedName;
import com.intellij.execution.ExecutionException;
import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.execution.process.ProcessOutput;
import de.php_perfect.intellij.ddev.cmd.parser.JsonParser;
import de.php_perfect.intellij.ddev.cmd.parser.JsonParserException;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/** DDEV appends the command origin to descriptions in the JSON help listing. */
public record CommandHelp(@SerializedName("Commands") @Nullable List<Entry> commands) {
    public record Entry(@SerializedName("Name") String name, @SerializedName("Description") String description) {
    }

    public static @NotNull CommandHelp load(@NotNull String binary, @NotNull String workingDirectory)
            throws CommandFailedException {
        final GeneralCommandLine help = new GeneralCommandLine(binary, "help", "--json-output")
                .withWorkDirectory(workingDirectory)
                .withEnvironment("DDEV_NONINTERACTIVE", "true");
        try {
            final ProcessOutput output = ProcessExecutor.getInstance().executeCommandLine(help, 15_000, false);
            if (output.isTimeout() || output.isCancelled() || output.getExitCode() != 0) {
                throw new CommandFailedException("Could not retrieve the DDEV command list");
            }
            final CommandHelp result = JsonParser.getInstance().parse(output.getStdout(), CommandHelp.class);
            // Even projects with no scripts have built-in commands. An empty or damaged
            // registry cannot establish that previously managed commands disappeared.
            if (result.commands() == null || result.commands().isEmpty()
                    || result.commands().stream().anyMatch(entry -> entry == null || entry.name() == null
                    || entry.name().isBlank() || entry.description() == null)) {
                throw new CommandFailedException("DDEV help returned an incomplete command list");
            }
            return result;
        } catch (ExecutionException | JsonParserException exception) {
            throw new CommandFailedException("Could not read the DDEV command list", exception);
        }
    }

    public boolean isProjectCommand(@NotNull String name, @NotNull String container) {
        final String suffix = " (shell " + container + " container command)";
        return commands != null && commands.stream().anyMatch(entry -> entry != null && name.equals(entry.name())
                && entry.description() != null && entry.description().endsWith(suffix));
    }
}
