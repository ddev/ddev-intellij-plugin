package de.php_perfect.intellij.ddev.state;

import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.SystemInfo;
import org.jetbrains.annotations.NotNull;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * Records which IDE windows share an IDE-auto-started DDEV project session, across all JetBrains
 * IDE processes of the user, so the project is only stopped once the last participating window closes.
 */
final class ProjectLocks {
    private static final Logger LOG = Logger.getInstance(ProjectLocks.class);

    private final @NotNull Path locksDirectory;

    ProjectLocks(@NotNull Path locksDirectory) {
        this.locksDirectory = locksDirectory;
    }

    static @NotNull ProjectLocks shared() {
        // Store locks in the OS-standard user-private cache directory so all JetBrains IDEs share them
        // without creating ~/.ddev (which would switch DDEV's global config directory away from XDG on Linux).
        return new ProjectLocks(defaultLocksDirectory());
    }

    static @NotNull Path defaultLocksDirectory() {
        final String home = System.getProperty("user.home");
        if (SystemInfo.isWindows) {
            final String localAppData = System.getenv("LOCALAPPDATA");
            final Path base = (localAppData != null && !localAppData.isBlank())
                    ? Path.of(localAppData)
                    : Path.of(home, "AppData", "Local");
            return base.resolve("ddev-intellij-plugin").resolve("locks");
        }
        if (SystemInfo.isMac) {
            return Path.of(home, "Library", "Caches", "ddev-intellij-plugin", "locks");
        }
        final String xdgCache = System.getenv("XDG_CACHE_HOME");
        final Path base = (xdgCache != null && !xdgCache.isBlank())
                ? Path.of(xdgCache)
                : Path.of(home, ".cache");
        return base.resolve("ddev-intellij-plugin").resolve("locks");
    }

    @NotNull Path getLocksDirectory() {
        return this.locksDirectory;
    }

    void acquire(@NotNull String projectKey, @NotNull Project project) {
        this.acquire(projectKey, project.getLocationHash(), ProcessHandle.current().pid());
    }

    /**
     * Joins an existing IDE-auto-started session if at least one live IDE window already holds a lock
     * for {@code projectKey}. Returns {@code false} without creating a lock if no live session exists
     * (e.g. the user started DDEV manually outside the IDE).
     */
    boolean joinIfActive(@NotNull String projectKey, @NotNull Project project) {
        return this.joinIfActive(projectKey, project.getLocationHash(), ProcessHandle.current().pid());
    }

    boolean joinIfActive(@NotNull String projectKey, @NotNull String window, long pid) {
        final Path directory = this.directory(projectKey);
        if (!Files.isDirectory(directory)) {
            return false;
        }
        boolean hasLiveLock = false;
        try (DirectoryStream<Path> locks = Files.newDirectoryStream(directory, "*.lock")) {
            for (Path lock : locks) {
                if (isAlive(lock)) {
                    hasLiveLock = true;
                } else {
                    Files.deleteIfExists(lock);
                }
            }
        } catch (IOException exception) {
            LOG.info("Could not inspect existing DDEV project locks", exception);
            return false;
        }
        if (!hasLiveLock) {
            return false;
        }
        this.acquire(projectKey, window, pid);
        return true;
    }

    /**
     * Removes this window's lock and reports whether another live window still uses the project.
     */
    boolean releaseAndCheckInUse(@NotNull String projectKey, @NotNull String window) {
        return this.releaseAndCheckInUse(projectKey, window, ProcessHandle.current().pid());
    }

    void acquire(@NotNull String projectKey, @NotNull String window, long pid) {
        final Path directory = this.directory(projectKey);
        try {
            Files.createDirectories(directory);
            Files.writeString(directory.resolve(lockName(window, pid)), projectKey, StandardCharsets.UTF_8);
        } catch (IOException exception) {
            LOG.info("Could not record the DDEV project lock", exception);
        }
    }

    boolean releaseAndCheckInUse(@NotNull String projectKey, @NotNull String window, long pid) {
        final Path directory = this.directory(projectKey);
        boolean inUse = false;

        try {
            Files.deleteIfExists(directory.resolve(lockName(window, pid)));
            if (!Files.isDirectory(directory)) {
                return false;
            }
            try (DirectoryStream<Path> locks = Files.newDirectoryStream(directory, "*.lock")) {
                for (Path lock : locks) {
                    if (isAlive(lock)) {
                        inUse = true;
                    } else {
                        Files.deleteIfExists(lock);
                    }
                }
            }
            if (!inUse) {
                try {
                    Files.deleteIfExists(directory);
                } catch (IOException ignored) {
                    // Directory may have received a concurrent lock; leave it intact.
                }
            }
        } catch (IOException exception) {
            LOG.info("Could not read the DDEV project locks", exception);
            // Keeping the project running is the safe outcome when other windows cannot be ruled out.
            return true;
        }

        return inUse;
    }

    private static boolean isAlive(@NotNull Path lock) {
        final String name = lock.getFileName().toString();
        try {
            final long pid = Long.parseLong(name.substring(0, name.indexOf('-')));
            return ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false);
        } catch (RuntimeException exception) {
            return false;
        }
    }

    private @NotNull Path directory(@NotNull String projectKey) {
        try {
            final byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(projectKey.getBytes(StandardCharsets.UTF_8));
            return this.locksDirectory.resolve(HexFormat.of().formatHex(digest, 0, 16));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static @NotNull String lockName(@NotNull String window, long pid) {
        return pid + "-" + window.replaceAll("[^A-Za-z0-9_.]", "_") + ".lock";
    }
}
