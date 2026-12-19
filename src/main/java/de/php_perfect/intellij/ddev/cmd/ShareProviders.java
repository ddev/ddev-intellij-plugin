package de.php_perfect.intellij.ddev.cmd;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Tunnel providers accepted by {@code ddev share --provider}: built-in providers plus custom
 * scripts under {@code .ddev/share-providers/<name>.sh}.
 */
public final class ShareProviders {
    public static final @NotNull List<String> BUILT_IN = List.of("ngrok", "cloudflared");

    private ShareProviders() {
    }

    public static @NotNull List<String> list(@Nullable String projectRoot) {
        final List<String> providers = new ArrayList<>(BUILT_IN);

        if (projectRoot == null || projectRoot.isBlank()) {
            return providers;
        }

        final Path directory;
        try {
            directory = Path.of(projectRoot, ".ddev", "share-providers");
        } catch (InvalidPathException ignored) {
            return providers;
        }
        if (!Files.isDirectory(directory)) {
            return providers;
        }

        final List<String> custom = new ArrayList<>();
        try (DirectoryStream<Path> scripts = Files.newDirectoryStream(directory, "*.sh")) {
            for (Path script : scripts) {
                final String fileName = script.getFileName().toString();
                final String name = fileName.substring(0, fileName.length() - ".sh".length());
                if (!name.isBlank() && Files.isRegularFile(script) && !providers.contains(name)) {
                    custom.add(name);
                }
            }
        } catch (IOException | DirectoryIteratorException ignored) {
            // Built-in providers remain available if custom scripts cannot be listed.
        }
        custom.sort(String::compareTo);
        providers.addAll(custom);
        return providers;
    }
}
