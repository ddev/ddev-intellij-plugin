package de.php_perfect.intellij.ddev.terminal;

import com.intellij.execution.wsl.WslPath;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.SystemInfo;
import de.php_perfect.intellij.ddev.expose.ExposedLaunchers;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.jetbrains.plugins.terminal.LocalTerminalCustomizer;

import java.io.File;
import java.util.Map;

/**
 * Puts the launchers of the exposed container commands first on the PATH of terminals opened in a
 * DDEV project.
 *
 * <p>WSL projects are left alone: this API customizes the Windows-side environment and does not
 * translate the launcher directory for the distribution.</p>
 */
@SuppressWarnings("deprecation")
public final class DdevTerminalCustomizer extends LocalTerminalCustomizer {
    static final String FORCE_PREPEND_PATH_VAR = "_INTELLIJ_FORCE_PREPEND_PATH";

    @Override
    public String[] customizeCommandAndEnvironment(@NotNull Project project, @Nullable String workingDirectory,
                                                   String @NotNull [] command, @NotNull Map<String, String> envs) {
        final String basePath = project.getBasePath();
        if (basePath != null && WslPath.parseWindowsUncPath(basePath) != null) {
            return command;
        }

        final String launchers = ExposedLaunchers.prepare(project);
        if (launchers != null) {
            prependToPath(envs, launchers, SystemInfo.isWindows);
        }

        return command;
    }

    static void prependToPath(@NotNull Map<String, String> envs, @NotNull String directory) {
        prependToPath(envs, directory, SystemInfo.isWindows);
    }

    static void prependToPath(@NotNull Map<String, String> envs, @NotNull String directory, boolean isWindows) {
        // Windows spells the variable "Path"; the existing key is kept so no second PATH is introduced
        final String key = envs.keySet().stream()
                .filter(name -> name.equalsIgnoreCase("PATH"))
                .findFirst()
                .orElse("PATH");
        final String current = envs.get(key);

        envs.put(key, current == null || current.isEmpty() ? directory : directory + File.pathSeparator + current);

        // On macOS/Linux, login shell profiles (e.g. path_helper, brew shellenv) reorder PATH.
        // IntelliJ's shell integration re-prepends _INTELLIJ_FORCE_PREPEND_PATH after profiles run
        // via direct concatenation (${_INTELLIJ_FORCE_PREPEND_PATH}${PATH}), so a trailing separator
        // is required. Do not set it on Windows because MSYS2/Git Bash does not translate it.
        if (!isWindows) {
            final String existingForce = envs.get(FORCE_PREPEND_PATH_VAR);
            final String prefix = directory + File.pathSeparator;
            if (existingForce == null || existingForce.isEmpty()) {
                envs.put(FORCE_PREPEND_PATH_VAR, prefix);
            } else {
                final String normalizedExisting = existingForce.endsWith(File.pathSeparator)
                        ? existingForce
                        : existingForce + File.pathSeparator;
                envs.put(FORCE_PREPEND_PATH_VAR, prefix + normalizedExisting);
            }
        }
    }
}
