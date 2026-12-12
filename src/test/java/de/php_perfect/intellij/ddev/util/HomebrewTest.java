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

    @Test
    void selectsTheOwnerOfTheActiveBinaryAcrossTwoPrefixes() throws Exception {
        final Path first = this.temp.resolve("one");
        final Path second = this.temp.resolve("two");
        for (Path prefix : List.of(first, second)) {
            final Path brew = Files.createFile(Files.createDirectories(prefix.resolve("bin")).resolve("brew"));
            final Path keg = Files.createFile(Files.createDirectories(prefix.resolve("Cellar/ddev/1/bin")).resolve("ddev"));
            Files.setPosixFilePermissions(brew, PosixFilePermissions.fromString("rwx------"));
            Files.setPosixFilePermissions(keg, PosixFilePermissions.fromString("rwx------"));
            Files.createSymbolicLink(prefix.resolve("bin/ddev"), Path.of("../Cellar/ddev/1/bin/ddev"));
        }
        final List<Path> brews = List.of(first.resolve("bin/brew"), second.resolve("bin/brew"));
        assertThat(Homebrew.findManagingDdev(brews, second.resolve("bin/ddev").toString())).isEqualTo(brews.getLast().toString());
    }

    @Test
    void rejectsUnlinkedVersionsAndUnrelatedExecutablesInTheDdevCellar() throws Exception {
        final Path bin = Files.createDirectories(this.temp.resolve("bin"));
        final Path brew = Files.createFile(bin.resolve("brew"));
        final Path cellar = Files.createDirectories(this.temp.resolve("Cellar/ddev"));
        final Path linked = Files.createFile(Files.createDirectories(cellar.resolve("2/bin")).resolve("ddev"));
        final Path previous = Files.createFile(Files.createDirectories(cellar.resolve("1/bin")).resolve("ddev"));
        final Path helper = Files.createFile(linked.resolveSibling("helper"));
        for (Path executable : List.of(brew, linked, previous, helper)) {
            Files.setPosixFilePermissions(executable, PosixFilePermissions.fromString("rwx------"));
        }
        final Path active = Files.createSymbolicLink(bin.resolve("ddev"), linked);
        assertThat(Homebrew.findManagingDdev(List.of(brew), previous.toString())).isNull();
        assertThat(Homebrew.findManagingDdev(List.of(brew), helper.toString())).isNull();
        Files.delete(active);
        Files.createSymbolicLink(active, helper);
        assertThat(Homebrew.findInstalledDdev(brew.toString())).isNull();
        assertThat(Homebrew.findManagingDdev(List.of(brew), active.toString())).isNull();
    }
}
