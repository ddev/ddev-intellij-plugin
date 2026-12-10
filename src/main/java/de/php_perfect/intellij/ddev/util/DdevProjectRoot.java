package de.php_perfect.intellij.ddev.util;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Key;
import com.intellij.openapi.util.io.FileUtil;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;

/**
 * Resolves the DDEV project an IDE project belongs to. The IDE project may be opened at the DDEV
 * project root or at any folder below it, as DDEV itself finds its project from subfolders.
 */
public final class DdevProjectRoot {
    private static final @NotNull String CONFIG_FILE = ".ddev/config.yaml";
    private static final long CACHE_TTL_MS = 5_000L;
    private static final Key<CachedRoot> CACHE_KEY = Key.create("ddev.projectRoot.cache");

    private record CachedRoot(@NotNull String basePath, @NotNull String resolvedRoot, long expiresAtMillis) {
    }

    private DdevProjectRoot() {
    }

    /**
     * Returns the directory holding {@code .ddev/config.yaml} at or above the IDE project's base path,
     * or the base path itself when no DDEV project encloses it. Results are cached briefly per project
     * to avoid walking ancestor directories on hot path-translation calls.
     */
    public static @Nullable String of(@NotNull Project project) {
        final String basePath = project.getBasePath();
        if (basePath == null) {
            return null;
        }
        final long now = System.currentTimeMillis();
        final CachedRoot cached = project.getUserData(CACHE_KEY);
        if (cached != null && cached.basePath().equals(basePath) && now < cached.expiresAtMillis()) {
            return cached.resolvedRoot();
        }
        final String resolved = find(basePath);
        project.putUserData(CACHE_KEY, new CachedRoot(basePath, resolved, now + CACHE_TTL_MS));
        return resolved;
    }

    /** Clears the cached project root so the next lookup re-scans the filesystem. */
    public static void invalidate(@NotNull Project project) {
        project.putUserData(CACHE_KEY, null);
    }

    public static @NotNull String find(@NotNull String basePath) {
        final String normalizedBase = FileUtil.toSystemIndependentName(basePath);
        final Path start;
        try {
            start = Path.of(basePath).toAbsolutePath().normalize();
        } catch (InvalidPathException exception) {
            return normalizedBase;
        }

        // The home directory's own .ddev holds DDEV's global configuration, not a project.
        final Path home = Path.of(System.getProperty("user.home")).toAbsolutePath().normalize();
        for (Path directory = start; directory != null && !directory.equals(home); directory = directory.getParent()) {
            if (Files.isRegularFile(directory.resolve(CONFIG_FILE))) {
                return directory.equals(start)
                        ? normalizedBase
                        : FileUtil.toSystemIndependentName(directory.toString());
            }
        }

        return normalizedBase;
    }
}
