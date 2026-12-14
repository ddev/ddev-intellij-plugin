package de.php_perfect.intellij.ddev.cmd;

import de.php_perfect.intellij.ddev.version.Version;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * Validates database dump filenames and resolves explicit {@code ddev export-db} compression flags.
 *
 * <p>DDEV's {@code import-db} selects decompression using case-sensitive filename suffixes and
 * treats unrecognized extensions as plain SQL after dropping the existing database, while DDEV
 * versions before 1.25.5 default to gzip even for {@code .sql} exports unless {@code --gzip=false}
 * or another compression flag is passed.
 */
public final class DatabaseDumpFormat {
    // DDEV 1.25.5 added zstd support and the --compression flag to export-db/import-db.
    public static final @NotNull Version COMPRESSION_FLAG_VERSION = new Version("1.25.5");

    private static final List<String> PLAIN_EXPORT_SUFFIXES = List.of(".sql", ".mysql");
    private static final List<String> GZIP_EXPORT_SUFFIXES = List.of(".sql.gz", ".mysql.gz");
    private static final List<String> BZIP2_EXPORT_SUFFIXES = List.of(".sql.bz2", ".mysql.bz2");
    private static final List<String> XZ_EXPORT_SUFFIXES = List.of(".sql.xz", ".mysql.xz");
    private static final List<String> ZSTD_EXPORT_SUFFIXES = List.of(".sql.zst", ".mysql.zst");

    private static final List<String> ARCHIVE_IMPORT_SUFFIXES = List.of(
            ".zip", ".tar", ".tar.gz", ".tar.bz2", ".tar.xz", ".tgz"
    );
    private static final List<String> ZSTD_ARCHIVE_IMPORT_SUFFIXES = List.of(".tar.zst");

    private DatabaseDumpFormat() {
    }

    public static boolean supportsZstd(@Nullable Version ddevVersion) {
        return ddevVersion != null && ddevVersion.compareTo(COMPRESSION_FLAG_VERSION) >= 0;
    }

    /**
     * Returns the explicit {@code ddev export-db} compression flag for {@code filePath}, or
     * {@code null} if the filename extension is not safely re-importable by {@code ddev import-db}
     * for {@code ddevVersion}.
     */
    public static @Nullable String exportCompressionFlag(@NotNull String filePath, @Nullable Version ddevVersion) {
        final String fileName = fileNameOf(filePath);
        final boolean modern = supportsZstd(ddevVersion);
        if (hasAnySuffix(fileName, PLAIN_EXPORT_SUFFIXES)) {
            return modern ? "--compression=none" : "--gzip=false";
        }
        if (hasAnySuffix(fileName, GZIP_EXPORT_SUFFIXES)) {
            return modern ? "--compression=gzip" : "--gzip";
        }
        if (hasAnySuffix(fileName, BZIP2_EXPORT_SUFFIXES)) {
            return modern ? "--compression=bzip2" : "--bzip2";
        }
        if (hasAnySuffix(fileName, XZ_EXPORT_SUFFIXES)) {
            return modern ? "--compression=xz" : "--xz";
        }
        if (modern && hasAnySuffix(fileName, ZSTD_EXPORT_SUFFIXES)) {
            return "--compression=zstd";
        }
        return null;
    }

    /**
     * Returns whether {@code filePath} has a filename extension that {@code ddev import-db}
     * recognizes and handles safely for {@code ddevVersion}.
     */
    public static boolean isSupportedImportFile(@NotNull String filePath, @Nullable Version ddevVersion) {
        if (exportCompressionFlag(filePath, ddevVersion) != null) {
            return true;
        }
        final String fileName = fileNameOf(filePath);
        if (hasAnySuffix(fileName, ARCHIVE_IMPORT_SUFFIXES)) {
            return true;
        }
        return supportsZstd(ddevVersion) && hasAnySuffix(fileName, ZSTD_ARCHIVE_IMPORT_SUFFIXES);
    }

    private static @NotNull String fileNameOf(@NotNull String filePath) {
        final int slash = Math.max(filePath.lastIndexOf('/'), filePath.lastIndexOf('\\'));
        return slash >= 0 ? filePath.substring(slash + 1) : filePath;
    }

    private static boolean hasAnySuffix(@NotNull String fileName, @NotNull List<String> suffixes) {
        for (final String suffix : suffixes) {
            if (fileName.length() > suffix.length() && fileName.endsWith(suffix)) {
                return true;
            }
        }
        return false;
    }
}
