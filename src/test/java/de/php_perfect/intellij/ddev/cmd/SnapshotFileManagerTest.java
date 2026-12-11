package de.php_perfect.intellij.ddev.cmd;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

final class SnapshotFileManagerTest {
    @TempDir
    private Path projectRoot;

    @Test
    void deletesOnlyFilesBelongingToTheSelectedSnapshot() throws Exception {
        final Path snapshots = Files.createDirectories(this.projectRoot.resolve(".ddev/db_snapshots"));
        final Path selected = Files.createFile(snapshots.resolve("before-upgrade-mariadb_11.8.gz"));
        final Path other = Files.createFile(snapshots.resolve("keep-this-mariadb_11.8.gz"));

        assertThat(SnapshotFileManager.deleteSnapshot(this.projectRoot, "before-upgrade")).isTrue();
        assertThat(selected).doesNotExist();
        assertThat(other).exists();
    }

    @Test
    void deletesZstSnapshotsCreatedByDdev125() throws Exception {
        final Path snapshots = Files.createDirectories(this.projectRoot.resolve(".ddev/db_snapshots"));
        final Path zstSnapshot = Files.createFile(snapshots.resolve("ddev125-mariadb_11.8.zst"));
        final Path other = Files.createFile(snapshots.resolve("keep-postgres_17.zst"));

        assertThat(SnapshotFileManager.deleteSnapshot(this.projectRoot, "ddev125")).isTrue();
        assertThat(zstSnapshot).doesNotExist();
        assertThat(other).exists();
    }

    @Test
    void doesNotDeleteSnapshotsWithCollidingPrefixNames() throws Exception {
        final Path snapshots = Files.createDirectories(this.projectRoot.resolve(".ddev/db_snapshots"));
        final Path exact = Files.createFile(snapshots.resolve("backup-mariadb_10.11.gz"));
        final Path colliding = Files.createFile(snapshots.resolve("backup-mariadb_10-mariadb_10.11.gz"));

        assertThat(SnapshotFileManager.deleteSnapshot(this.projectRoot, "backup")).isTrue();
        assertThat(exact).doesNotExist();
        assertThat(colliding).exists();
    }

    @Test
    void reportsMissingSnapshotWithoutTouchingTheDirectory() throws Exception {
        final Path snapshots = Files.createDirectories(this.projectRoot.resolve(".ddev/db_snapshots"));

        assertThat(SnapshotFileManager.deleteSnapshot(this.projectRoot, "missing")).isFalse();
        assertThat(snapshots).exists();
    }

    @Test
    void returnsFalseWhenSnapshotsDirectoryDoesNotExist() throws Exception {
        assertThat(SnapshotFileManager.deleteSnapshot(this.projectRoot, "any")).isFalse();
    }
}
