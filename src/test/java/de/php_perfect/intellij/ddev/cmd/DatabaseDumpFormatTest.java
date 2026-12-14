package de.php_perfect.intellij.ddev.cmd;

import de.php_perfect.intellij.ddev.version.Version;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

final class DatabaseDumpFormatTest {
    private static final Version DDEV_1_25_4 = new Version("v1.25.4");
    private static final Version DDEV_1_25_5 = new Version("v1.25.5");
    private static final Version DDEV_1_25_6 = new Version("v1.25.6");

    @Test
    void exportCompressionFlagUsesExplicitLegacyFlagsBefore1255() {
        assertThat(DatabaseDumpFormat.exportCompressionFlag("/tmp/backup.sql", DDEV_1_25_4)).isEqualTo("--gzip=false");
        assertThat(DatabaseDumpFormat.exportCompressionFlag("/tmp/backup.mysql", null)).isEqualTo("--gzip=false");
        assertThat(DatabaseDumpFormat.exportCompressionFlag("/tmp/backup.sql.gz", DDEV_1_25_4)).isEqualTo("--gzip");
        assertThat(DatabaseDumpFormat.exportCompressionFlag("/tmp/backup.sql.bz2", DDEV_1_25_4)).isEqualTo("--bzip2");
        assertThat(DatabaseDumpFormat.exportCompressionFlag("/tmp/backup.sql.xz", DDEV_1_25_4)).isEqualTo("--xz");
        assertThat(DatabaseDumpFormat.exportCompressionFlag("/tmp/backup.sql.zst", DDEV_1_25_4)).isNull();
        assertThat(DatabaseDumpFormat.exportCompressionFlag("/tmp/backup.mysql.zst", null)).isNull();
    }

    @Test
    void exportCompressionFlagUsesModernCompressionFlagFrom1255() {
        assertThat(DatabaseDumpFormat.exportCompressionFlag("/tmp/backup.sql", DDEV_1_25_5)).isEqualTo("--compression=none");
        assertThat(DatabaseDumpFormat.exportCompressionFlag("/tmp/backup.sql.gz", DDEV_1_25_6)).isEqualTo("--compression=gzip");
        assertThat(DatabaseDumpFormat.exportCompressionFlag("/tmp/backup.sql.bz2", DDEV_1_25_6)).isEqualTo("--compression=bzip2");
        assertThat(DatabaseDumpFormat.exportCompressionFlag("/tmp/backup.sql.xz", DDEV_1_25_6)).isEqualTo("--compression=xz");
        assertThat(DatabaseDumpFormat.exportCompressionFlag("/tmp/backup.sql.zst", DDEV_1_25_6)).isEqualTo("--compression=zstd");
        assertThat(DatabaseDumpFormat.exportCompressionFlag("C:\\dumps\\backup.mysql.zst", DDEV_1_25_6)).isEqualTo("--compression=zstd");
    }

    @Test
    void rejectsUnsafeExportAndImportExtensions() {
        for (String unsafe : new String[]{
                "/tmp/backup.gz",
                "/tmp/backup.bz2",
                "/tmp/backup.xz",
                "/tmp/backup.zst",
                "/tmp/backup.SQL",
                "/tmp/backup.SQL.GZ",
                "/tmp/backup.txt",
                "/tmp/backup",
                "/tmp/.sql",
                "/tmp/.sql.gz"
        }) {
            assertThat(DatabaseDumpFormat.exportCompressionFlag(unsafe, DDEV_1_25_6)).as(unsafe).isNull();
            assertThat(DatabaseDumpFormat.isSupportedImportFile(unsafe, DDEV_1_25_6)).as(unsafe).isFalse();
        }
    }

    @Test
    void supportsArchiveExtensionsOnlyForImportAndGatesZstdByVersion() {
        for (String archive : new String[]{
                "/tmp/dump.zip",
                "/tmp/dump.tar",
                "/tmp/dump.tar.gz",
                "/tmp/dump.tar.bz2",
                "/tmp/dump.tar.xz",
                "/tmp/dump.tgz"
        }) {
            assertThat(DatabaseDumpFormat.exportCompressionFlag(archive, DDEV_1_25_6)).as(archive).isNull();
            assertThat(DatabaseDumpFormat.isSupportedImportFile(archive, DDEV_1_25_4)).as(archive).isTrue();
            assertThat(DatabaseDumpFormat.isSupportedImportFile(archive, DDEV_1_25_6)).as(archive).isTrue();
        }

        assertThat(DatabaseDumpFormat.isSupportedImportFile("/tmp/dump.tar.zst", DDEV_1_25_4)).isFalse();
        assertThat(DatabaseDumpFormat.isSupportedImportFile("/tmp/dump.sql.zst", DDEV_1_25_4)).isFalse();
        assertThat(DatabaseDumpFormat.isSupportedImportFile("/tmp/dump.tar.zst", DDEV_1_25_5)).isTrue();
        assertThat(DatabaseDumpFormat.isSupportedImportFile("/tmp/dump.sql.zst", DDEV_1_25_6)).isTrue();
    }
}
