package de.php_perfect.intellij.ddev.cmd;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.stream.Stream;

public final class DdevProjectFiles {
    private DdevProjectFiles() {
    }

    // A project may be moved or replaced while the external delete command runs.
    public record ConfigIdentity(@Nullable Object directoryKey, @NotNull FileTime directoryCreated,
                          @Nullable Object configKey, @NotNull FileTime configModified, long configSize,
                          @NotNull Path realRoot, @NotNull Map<String, String> fingerprints) {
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
                ? new ConfigIdentity(folder.fileKey(), folder.creationTime(), config.fileKey(), config.lastModifiedTime(),
                        config.size(), root.toRealPath(), fingerprints(directory))
                : null;
    }

    // A branch switch can replace an override or preserve both the size and timestamp of config.yaml.
    private static Map<String, String> fingerprints(Path directory) throws IOException {
        final MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
        final Map<String, String> result = new HashMap<>();
        try (var files = Files.newDirectoryStream(directory, "config*.yaml")) {
            for (Path file : files) {
                final String name = file.getFileName().toString();
                if (name.startsWith("config.") && Files.isRegularFile(file)) {
                    try (var input = new DigestInputStream(Files.newInputStream(file), digest)) {
                        input.transferTo(OutputStream.nullOutputStream());
                    }
                    result.put(name, HexFormat.of().formatHex(digest.digest()));
                }
            }
        }
        if (!result.containsKey("config.yaml")) {
            throw new IOException("Missing local DDEV configuration");
        }
        return Map.copyOf(result);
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
