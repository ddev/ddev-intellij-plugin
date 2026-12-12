package de.php_perfect.intellij.ddev.state;

import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Key;
import com.intellij.openapi.util.SystemInfo;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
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

    enum Claim { START, JOINED, NONE, FAILED }

    /** Serialize the decision and the write across both windows and IDE processes. */
    @FunctionalInterface
    private interface Operation<T> {
        T run(Path directory) throws IOException;
    }

    private static synchronized <T> T locked(Path directory, T fallback, Operation<T> operation) {
        try {
            Files.createDirectories(directory);
            // Keep the guard file in place. Removing it would let waiters lock different inodes.
            try (var channel = FileChannel.open(directory.resolve(".guard"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
                 var guard = channel.lock()) {
                return operation.run(directory);
            }
        } catch (IOException | java.nio.file.DirectoryIteratorException | java.nio.channels.OverlappingFileLockException exception) {
            LOG.info("Could not update DDEV project locks", exception);
            return fallback;
        }
    }

    Claim claim(String key, String window, long pid, String binary, boolean allowStart) {
        if (!allowStart && Files.notExists(this.directory(key))) {
            return Claim.NONE;
        }
        return locked(this.directory(key), Claim.FAILED, directory -> {
            final Path existing = findLiveLock(directory);
            if (existing == null && !allowStart) {
                return Claim.NONE;
            }
            // All joining windows inherit the original executable identity. Even if the
            // starter closes first, a window using another binary cannot stop its project.
            final String owner = existing == null ? digest(binary) : Files.readString(existing);
            Files.writeString(directory.resolve(lockName(window, pid)), owner, StandardCharsets.UTF_8);
            return existing == null ? Claim.START : Claim.JOINED;
        });
    }

    boolean releaseAndCheckInUse(String key, String window) {
        return this.releaseAndCheckInUse(key, window, ProcessHandle.current().pid(), null);
    }

    /** With a binary supplied, a missing or mismatched claim must also veto the stop. */
    boolean releaseAndCheckInUse(String key, String window, long pid, @Nullable String binary) {
        return locked(this.directory(key), true, directory -> {
            final Path own = directory.resolve(lockName(window, pid));
            final boolean matches = binary == null || (Files.isRegularFile(own) && digest(binary).equals(Files.readString(own)));
            Files.deleteIfExists(own);
            return findLiveLock(directory) != null || !matches;
        });
    }

    private static @Nullable Path findLiveLock(Path directory) throws IOException {
        Path live = null;
        try (DirectoryStream<Path> locks = Files.newDirectoryStream(directory, "*.lock")) {
            for (Path lock : locks) {
                if (isAlive(lock)) {
                    live = lock;
                } else {
                    Files.deleteIfExists(lock);
                }
            }
        }
        return live;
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
        return this.locksDirectory.resolve(digest(projectKey));
    }

    private static String digest(String projectKey) {
        try {
            final byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(projectKey.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest, 0, 16);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static @NotNull String lockName(@NotNull String window, long pid) {
        return pid + "-" + window.replaceAll("[^A-Za-z0-9_.]", "_") + ".lock";
    }
}
