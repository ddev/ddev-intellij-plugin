package de.php_perfect.intellij.ddev.util;

import com.intellij.openapi.util.SystemInfo;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.List;

/**
 * Locates a Homebrew installation in its default prefixes on macOS and Linux.
 */
public final class Homebrew {
    private static final @NotNull List<Path> BREW_PATHS = List.of(
            Path.of("/opt/homebrew/bin/brew"),
            Path.of("/usr/local/bin/brew"),
            Path.of("/home/linuxbrew/.linuxbrew/bin/brew")
    );

    private Homebrew() {
    }

    public static @Nullable String find() {
        if (SystemInfo.isWindows) {
            return null;
        }
        return find(BREW_PATHS);
    }

    static @Nullable String find(@NotNull List<Path> candidates) {
        return candidates.stream()
                .filter(Homebrew::isExecutableFile)
                .map(Path::toString)
                .findFirst()
                .orElse(null);
    }

    /**
     * Returns the brew binary whose prefix owns {@code activeDdevBinary} and holds a DDEV keg,
     * so upgrading via Homebrew only updates the binary actually configured in the IDE.
     */
    public static @Nullable String findManagingDdev(@Nullable String activeDdevBinary) {
        if (SystemInfo.isWindows) {
            return null;
        }
        return findManagingDdev(BREW_PATHS, activeDdevBinary);
    }

    static @Nullable String findManagingDdev(@NotNull List<Path> candidates, @Nullable String activeDdevBinary) {
        if (activeDdevBinary == null || activeDdevBinary.isBlank()) {
            return null;
        }
        final Path activePath;
        try {
            activePath = normalizePath(Path.of(activeDdevBinary));
        } catch (InvalidPathException ignored) {
            return null;
        }
        for (final Path brew : candidates) {
            final Path binDir = brew.getParent();
            final Path prefix = binDir == null ? null : binDir.getParent();
            // brew lives at <prefix>/bin/brew; DDEV installed via Homebrew has a keg at <prefix>/Cellar/ddev.
            if (prefix != null && isExecutableFile(brew)
                    && Files.isDirectory(prefix.resolve("Cellar").resolve("ddev"))
                    && belongsToPrefix(activePath, prefix)) {
                return brew.toString();
            }
        }

        return null;
    }

    public static @Nullable String findInstalledDdev(@NotNull String brewBinary) {
        try {
            final Path sibling = Path.of(brewBinary).resolveSibling("ddev");
            return isExecutableFile(sibling) ? sibling.toString() : null;
        } catch (InvalidPathException ignored) {
            return null;
        }
    }

    private static boolean isExecutableFile(@NotNull Path path) {
        return Files.isRegularFile(path) && Files.isExecutable(path);
    }

    private static boolean belongsToPrefix(@NotNull Path activePath, @NotNull Path prefix) {
        final Path brewDdev = normalizePath(prefix.resolve("bin").resolve("ddev"));
        final Path cellarDdev = normalizePath(prefix.resolve("Cellar").resolve("ddev"));
        return activePath.equals(brewDdev) || activePath.startsWith(cellarDdev);
    }

    private static @NotNull Path normalizePath(@NotNull Path path) {
        try {
            return path.toRealPath();
        } catch (IOException ignored) {
            return path.toAbsolutePath().normalize();
        }
    }
}
