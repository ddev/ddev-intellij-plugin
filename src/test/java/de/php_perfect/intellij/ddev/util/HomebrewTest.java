package de.php_perfect.intellij.ddev.util;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@DisabledOnOs(OS.WINDOWS)
final class HomebrewTest {
    @TempDir
    private Path temp;

    @Test
    void findsExecutableBrewAndChecksDdevKeg() throws Exception {
        final Path missing = this.temp.resolve("missing/bin/brew");
        final Path prefix = this.temp.resolve("homebrew");
        final Path brew = Files.createDirectories(prefix.resolve("bin")).resolve("brew");
        Files.writeString(brew, "#!/bin/sh\n");
        Files.setPosixFilePermissions(brew, PosixFilePermissions.fromString("rwx------"));

        final Path brewDdev = prefix.resolve("bin/ddev");
        final Path customDdev = this.temp.resolve("custom/bin/ddev");

        assertThat(Homebrew.find(List.of(missing, brew))).isEqualTo(brew.toString());
        assertThat(Homebrew.find(List.of(missing))).isNull();

        // Without Cellar/ddev, brew is not managing DDEV.
        assertThat(Homebrew.findManagingDdev(List.of(missing, brew), brewDdev.toString())).isNull();

        final Path keg = Files.createDirectories(prefix.resolve("Cellar/ddev/1.25.6/bin")).resolve("ddev");
        Files.createFile(keg);
        Files.setPosixFilePermissions(keg, PosixFilePermissions.fromString("rwx------"));
        Files.createDirectories(customDdev.getParent());
        Files.copy(keg, customDdev);
        Files.createSymbolicLink(brewDdev, customDdev);
        assertThat(Homebrew.findManagingDdev(List.of(brew), brewDdev.toString())).isNull();
        assertThat(Homebrew.findInstalledDdev(brew.toString())).isNull();

        Files.delete(brewDdev);
        Files.createSymbolicLink(brewDdev, keg);
        assertThat(Homebrew.findManagingDdev(List.of(missing, brew), brewDdev.toString())).isEqualTo(brew.toString());
        assertThat(Homebrew.findManagingDdev(List.of(brew), keg.toString())).isEqualTo(brew.toString());
        assertThat(Homebrew.findManagingDdev(List.of(missing, brew), customDdev.toString())).isNull();
        assertThat(Homebrew.findManagingDdev(List.of(missing, brew), null)).isNull();
        assertThat(Homebrew.findManagingDdev(List.of(missing, brew), "bad\0path")).isNull();

        // Directories must not be treated as executable brew binaries.
        final Path brewDir = Files.createDirectories(this.temp.resolve("dir-brew/bin/brew"));
        assertThat(Homebrew.find(List.of(brewDir))).isNull();

        assertThat(Homebrew.findInstalledDdev(brew.toString())).isEqualTo(brewDdev.toString());
        assertThat(Homebrew.findInstalledDdev("bad\0path")).isNull();
    }
}
