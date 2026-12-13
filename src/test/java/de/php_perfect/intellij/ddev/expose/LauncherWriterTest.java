package de.php_perfect.intellij.ddev.expose;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

final class LauncherWriterTest {
    @TempDir
    private Path directory;

    @Test
    void windowsGetsCmdWrappersAPowerShellLauncherAndGitBashLaunchers() throws Exception {
        LauncherWriter.write(this.directory, LauncherWriter.Target.WINDOWS, "C:/Users/me/site",
                "C:\\Program Files\\DDEV\\ddev.exe", List.of(new ExposedCommands.Launcher("wp", "wp")), true);

        assertThat(names()).containsExactlyInAnyOrder("wp", "wp.cmd", "ddev-exposed.ps1");
        assertThat(Files.readString(this.directory.resolve("wp.cmd")))
                .contains("-File \"%~dp0ddev-exposed.ps1\" wp %*\r\n");
        assertThat(Files.readString(this.directory.resolve("ddev-exposed.ps1")))
                .contains("$approot = ('C:\\Users\\me\\site').Replace('/', '\\').TrimEnd('\\')\r\n", "'exec', '--quiet', '--raw'");
        assertThat(Files.readString(this.directory.resolve("wp")))
                .contains("approot='C:/Users/me/site'\n", "ddev='C:/Program Files/DDEV/ddev.exe'\n");

        // Writing identical Windows launchers a second time leaves bash and non-bash files untouched.
        final LauncherWriter.WriteResult unchanged = LauncherWriter.write(this.directory, LauncherWriter.Target.WINDOWS,
                "C:/Users/me/site", "C:\\Program Files\\DDEV\\ddev.exe",
                List.of(new ExposedCommands.Launcher("wp", "wp")), true);
        assertThat(unchanged.writtenBashLaunchers()).isEmpty();

        // Empty launcher list on Windows removes the PowerShell helper too.
        LauncherWriter.write(this.directory, LauncherWriter.Target.WINDOWS, "C:/Users/me/site",
                "C:\\Program Files\\DDEV\\ddev.exe", List.of(), true);
        assertThat(names()).isEmpty();
    }

    @Test
    void removesLaunchersThatAreNoLongerConfigured() throws Exception {
        LauncherWriter.write(this.directory, LauncherWriter.Target.UNIX, "/site", "/usr/bin/ddev",
                List.of(new ExposedCommands.Launcher("wp", "wp"), new ExposedCommands.Launcher("drush", "drush")), true);
        final LauncherWriter.WriteResult result = LauncherWriter.write(this.directory, LauncherWriter.Target.UNIX, "/site",
                "/usr/bin/ddev", List.of(new ExposedCommands.Launcher("wp", "wp")), true);

        assertThat(names()).containsExactly("wp");
        assertThat(result.writtenBashLaunchers()).as("unchanged launchers are not rewritten").isEmpty();
        assertThat(result.allBashLaunchers()).containsExactly(this.directory.resolve("wp"));
    }

    @Test
    void replacesChangedLaunchersWithANewFile() throws Exception {
        LauncherWriter.write(this.directory, LauncherWriter.Target.UNIX, "/site", "/usr/bin/ddev",
                List.of(new ExposedCommands.Launcher("wp", "wp")), true);
        final Path wp = this.directory.resolve("wp");
        final Object initialFileKey = Files.readAttributes(wp, BasicFileAttributes.class).fileKey();

        final LauncherWriter.WriteResult result = LauncherWriter.write(this.directory, LauncherWriter.Target.UNIX,
                "/site", "/opt/ddev/bin/ddev",
                List.of(new ExposedCommands.Launcher("wp", "wp")), true);

        assertThat(result.writtenBashLaunchers()).containsExactly(wp);
        assertThat(names()).containsExactly("wp");
        assertThat(Files.readString(wp)).contains("ddev='/opt/ddev/bin/ddev'");
        if (initialFileKey != null) {
            assertThat(Files.readAttributes(wp, BasicFileAttributes.class).fileKey()).isNotEqualTo(initialFileKey);
        }
    }

    private List<String> names() throws Exception {
        try (var files = Files.list(this.directory)) {
            return files.map(file -> file.getFileName().toString()).toList();
        }
    }

    @Test
    @DisabledOnOs(OS.WINDOWS)
    void refusesToCleanOrPopulateALinkedLauncherDirectory() throws Exception {
        final Path elsewhere = Files.createDirectory(this.directory.resolve("other"));
        final Path original = Files.writeString(elsewhere.resolve("original"), "keep");
        final Path linked = Files.createSymbolicLink(this.directory.resolve("linked"), elsewhere);
        LauncherWriter.clear(linked);
        assertThatThrownBy(() ->
                LauncherWriter.write(linked, LauncherWriter.Target.UNIX, "/site", "ddev",
                        List.of(new ExposedCommands.Launcher("wp", "wp")), true))
                .isInstanceOf(IOException.class);
        assertThat(original).hasContent("keep");
        assertThat(elsewhere.resolve("wp")).doesNotExist();
    }

    @Test
    void clearIgnoresMissingDirectoryAndCleansTempFileWhenMoveFails() throws Exception {
        LauncherWriter.clear(this.directory.resolve("does-not-exist"));

        final Path blockingDir = Files.createDirectory(this.directory.resolve("wp"));
        Files.writeString(blockingDir.resolve("nested"), "busy");

        assertThatThrownBy(() -> LauncherWriter.write(this.directory, LauncherWriter.Target.UNIX, "/site", "ddev",
                List.of(new ExposedCommands.Launcher("wp", "wp")), true))
                .isInstanceOf(IOException.class);
        assertThat(names()).containsExactly("wp");
    }
}
