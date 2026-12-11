package de.php_perfect.intellij.ddev.state;

import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Key;
import com.intellij.openapi.util.SystemInfo;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;

/**
 * Records which IDE windows share an IDE-auto-started DDEV project session, across all JetBrains
 * IDE processes of the user, so the project is only stopped once the last participating window closes.
 */
record ProjectLocks(@NotNull Path locksDirectory) {
    private static final Logger LOG = Logger.getInstance(ProjectLocks.class);
    private static final String PLUGIN_CACHE_DIR = "ddev-intellij-plugin";
    private static final String LOCKS_DIR = "locks";

    static @NotNull ProjectLocks shared() {
        // Store locks in the OS-standard user-private cache directory so all JetBrains IDEs share them
        // without creating ~/.ddev (which would switch DDEV's global config directory away from XDG on Linux).
        return new ProjectLocks(defaultLocksDirectory());
    }

    static @NotNull Path defaultLocksDirectory() {
        return resolveLocksDirectory(
                SystemInfo.isWindows,
                SystemInfo.isMac,
                System.getProperty("user.home"),
                System.getenv("LOCALAPPDATA"),
                System.getenv("XDG_CACHE_HOME")
        );
    }

    static @NotNull Path resolveLocksDirectory(boolean isWindows, boolean isMac, @NotNull String home,
                                               @Nullable String localAppData, @Nullable String xdgCache) {
        if (isWindows) {
            final Path base = (localAppData != null && !localAppData.isBlank())
                    ? Path.of(localAppData)
                    : Path.of(home, "AppData", "Local");
            return base.resolve(PLUGIN_CACHE_DIR).resolve(LOCKS_DIR);
        }
        if (isMac) {
            return Path.of(home, "Library", "Caches", PLUGIN_CACHE_DIR, LOCKS_DIR);
        }
        final Path base = (xdgCache != null && !xdgCache.isBlank())
                ? Path.of(xdgCache)
                : Path.of(home, ".cache");
        return base.resolve(PLUGIN_CACHE_DIR).resolve(LOCKS_DIR);
    }

    private static final Key<String> WINDOW_ID = Key.create("ddev.autoStart.windowId");

    // A location hash is shared by a closing window and a new window opened at the same path.
    static synchronized @NotNull String windowId(@NotNull Project project) {
        String id = project.getUserData(WINDOW_ID);
        if (id == null) {
            id = UUID.randomUUID().toString();
            project.putUserData(WINDOW_ID, id);
        }
        return id;
    }

    static synchronized @NotNull String detachWindow(@NotNull Project project) {
        final String id = windowId(project);
        project.putUserData(WINDOW_ID, null);
        return id;
    }

    void acquire(@NotNull String projectKey, @NotNull Project project) {
        this.acquire(projectKey, windowId(project), ProcessHandle.current().pid());
    }

    /**
     * Joins an existing IDE-auto-started session if at least one live IDE window already holds a lock
     * for {@code projectKey}. Returns {@code false} without creating a lock if no live session exists
     * (e.g. the user started DDEV manually outside the IDE).
     */
    boolean joinIfActive(@NotNull String projectKey, @NotNull Project project) {
        return this.joinIfActive(projectKey, windowId(project), ProcessHandle.current().pid());
    }

    boolean joinIfActive(@NotNull String projectKey, @NotNull String window, long pid) {
        final Path directory = this.directory(projectKey);
        if (!Files.isDirectory(directory)) {
            return false;
        }
        try {
            if (!hasAnyLiveLock(directory)) {
                return false;
            }
        } catch (IOException exception) {
            LOG.info("Could not inspect existing DDEV project locks", exception);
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
        try {
            Files.deleteIfExists(directory.resolve(lockName(window, pid)));
            if (!Files.isDirectory(directory)) {
                return false;
            }
            final boolean inUse = hasAnyLiveLock(directory);
            if (!inUse) {
                deleteEmptyDirectory(directory);
            }
            return inUse;
        } catch (IOException exception) {
            LOG.info("Could not read the DDEV project locks", exception);
            // Keeping the project running is the safe outcome when other windows cannot be ruled out.
            return true;
        }
    }

    private static boolean hasAnyLiveLock(@NotNull Path directory) throws IOException {
        boolean hasLiveLock = false;
        try (DirectoryStream<Path> locks = Files.newDirectoryStream(directory, "*.lock")) {
            for (Path lock : locks) {
                if (isAlive(lock)) {
                    hasLiveLock = true;
                } else {
                    Files.deleteIfExists(lock);
                }
            }
        }
        return hasLiveLock;
    }

    private static void deleteEmptyDirectory(@NotNull Path directory) {
        try {
            Files.deleteIfExists(directory);
        } catch (IOException ignored) {
            // Directory may have received a concurrent lock; leave it intact.
        }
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
