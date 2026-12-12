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
            final Path configured = Path.of(activeDdevBinary);
            if (!configured.isAbsolute()) {
                return null;
            }
            activePath = configured.toRealPath();
        } catch (IOException | InvalidPathException ignored) {
            return null;
        }
        for (final Path brew : candidates) {
            if (isExecutableFile(brew) && activePath.equals(linkedKeg(brew))) {
                return brew.toString();
            }
        }

        return null;
    }

    public static @Nullable String findInstalledDdev(@NotNull String brewBinary) {
        try {
            final Path brew = Path.of(brewBinary);
            return linkedKeg(brew) == null ? null : brew.resolveSibling("ddev").toString();
        } catch (InvalidPathException ignored) {
            return null;
        }
    }

    private static boolean isExecutableFile(@NotNull Path path) {
        return Files.isRegularFile(path) && Files.isExecutable(path);
    }

    /** Only the linked DDEV executable is upgraded, not an old keg or a helper in the Cellar. */
    private static @Nullable Path linkedKeg(@NotNull Path brew) {
        final Path bin = brew.getParent();
        if (bin == null || bin.getParent() == null) {
            return null;
        }
        try {
            final Path active = bin.resolve("ddev").toRealPath();
            final Path cellar = bin.getParent().resolve("Cellar/ddev").toRealPath();
            // The version directory sits immediately below Cellar/ddev.
            if (active.startsWith(cellar) && active.endsWith("bin/ddev")
                    && active.getNameCount() == cellar.getNameCount() + 3 && isExecutableFile(active)) {
                return active;
            }
        } catch (IOException ignored) {
            // Missing, dangling or manually installed binaries are not upgrade targets.
        }
        return null;
    }
}
