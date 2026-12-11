package de.php_perfect.intellij.ddev.cmd;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.Comparator;
import java.util.stream.Stream;

public final class DdevProjectFiles {
    private DdevProjectFiles() {
    }

    // A project may be moved or replaced while the external delete command runs.
    public record ConfigIdentity(@Nullable Object directoryKey, @NotNull FileTime directoryCreated,
                          @Nullable Object configKey, @NotNull FileTime configModified, long configSize) {
    }

    public static @Nullable ConfigIdentity identity(@NotNull Path root) throws IOException {
        final Path directory = root.resolve(".ddev");
        final BasicFileAttributes folder = Files.readAttributes(directory, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        if (!folder.isDirectory()) {
            return null;
        }
        final BasicFileAttributes config = Files.readAttributes(directory.resolve("config.yaml"),
                BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        return config.isRegularFile()
                ? new ConfigIdentity(folder.fileKey(), folder.creationTime(), config.fileKey(), config.lastModifiedTime(), config.size())
                : null;
    }

    public static boolean deleteDdevConfig(@NotNull Path projectRoot) throws IOException {
        final Path ddevDirectory = projectRoot.resolve(".ddev");

        if (!Files.exists(ddevDirectory, LinkOption.NOFOLLOW_LINKS)) {
            return false;
        }

        try (Stream<Path> paths = Files.walk(ddevDirectory)) {
            for (final Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        }

        return true;
    }
}
