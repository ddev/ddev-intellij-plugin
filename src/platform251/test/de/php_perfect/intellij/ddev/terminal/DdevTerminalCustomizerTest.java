package de.php_perfect.intellij.ddev.terminal;

import org.junit.jupiter.api.Test;

import java.io.File;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

final class DdevTerminalCustomizerTest {
    @Test
    void prependsToExistingPathAndForcePrependOnUnix() {
        final Map<String, String> envs = new HashMap<>(Map.of(
                "PATH", "/usr/bin",
                DdevTerminalCustomizer.FORCE_PREPEND_PATH_VAR, "/existing/bin"
        ));

        DdevTerminalCustomizer.prependToPath(envs, "/launchers", false);

        assertThat(envs)
                .containsEntry("PATH", "/launchers" + File.pathSeparator + "/usr/bin")
                .containsEntry(DdevTerminalCustomizer.FORCE_PREPEND_PATH_VAR,
                        "/launchers" + File.pathSeparator + "/existing/bin" + File.pathSeparator);
    }

    @Test
    void keepsTheWindowsSpellingOfPathWithoutSettingForcePrepend() {
        final Map<String, String> envs = new HashMap<>(Map.of("Path", "C:\\Windows"));

        DdevTerminalCustomizer.prependToPath(envs, "C:\\launchers", true);

        assertThat(envs)
                .containsOnlyKeys("Path")
                .containsEntry("Path", "C:\\launchers" + File.pathSeparator + "C:\\Windows");
    }

    @Test
    void setsPathWhenMissing() {
        final Map<String, String> envs = new HashMap<>();

        DdevTerminalCustomizer.prependToPath(envs, "/launchers", false);

        assertThat(envs)
                .containsEntry("PATH", "/launchers")
                .containsEntry(DdevTerminalCustomizer.FORCE_PREPEND_PATH_VAR, "/launchers" + File.pathSeparator);
    }
}
