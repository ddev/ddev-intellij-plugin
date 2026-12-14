package de.php_perfect.intellij.ddev.cmd;

import com.intellij.execution.configurations.GeneralCommandLine;
import org.jetbrains.annotations.NotNull;

import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Formats allowlisted, argument-free command summaries for logs and exception messages
 * so arbitrary paths, arguments, and nested scripts are never written to diagnostics.
 */
public final class CommandLineSummary {
    private static final Set<String> DDEV_ACTIONS = Set.of(
            "--version", "version", "describe", "exec", "start", "stop", "restart",
            "poweroff", "delete", "share", "config",
            "snapshot", "import-db", "export-db", "add-on",
            "tableplus", "tablepro", "sequelace", "querious", "dbeaver", "heidisql"
    );

    private static final Set<String> WINDOWS_EXTENSIONS = Set.of(".exe", ".cmd", ".bat", ".com");

    private CommandLineSummary() {
    }

    public static @NotNull String format(@NotNull GeneralCommandLine commandLine) {
        final List<String> args = commandLine.getParametersList().getList();
        final boolean isDdev = "ddev".equals(baseCommandName(commandLine.getExePath()));
        final String operation = isDdev && !args.isEmpty() && DDEV_ACTIONS.contains(args.getFirst())
                ? "ddev " + args.getFirst() : "external command";
        return operation + " (argCount=" + args.size() + ")";
    }

    private static @NotNull String baseCommandName(@NotNull String path) {
        final int slash = Math.max(path.lastIndexOf('/'), path.lastIndexOf('\\'));
        final String name = (slash >= 0 ? path.substring(slash + 1) : path).toLowerCase(Locale.ROOT);
        for (String extension : WINDOWS_EXTENSIONS) {
            if (name.endsWith(extension)) {
                return name.substring(0, name.length() - extension.length());
            }
        }
        return name;
    }
}
