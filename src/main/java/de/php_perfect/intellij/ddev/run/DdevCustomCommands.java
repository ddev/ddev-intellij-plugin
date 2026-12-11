package de.php_perfect.intellij.ddev.run;

import de.php_perfect.intellij.ddev.cmd.CommandHelp;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.NotDirectoryException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Discovers project-local custom DDEV commands under {@code .ddev/commands/<container>/}.
 */
public final class DdevCustomCommands {
    private static final String DESCRIPTION_PREFIX = "## Description:";
    private static final String USAGE_PREFIX = "## Usage:";

    private DdevCustomCommands() {
    }

    public static @NotNull List<DdevCustomCommand> discover(@NotNull Path projectRoot,
                                                               @NotNull CommandHelp help)
            throws IOException {
        final Path commandsRoot = projectRoot.resolve(".ddev").resolve("commands");
        final List<Path> containerDirs;
        try {
            containerDirs = listSortedDirectories(commandsRoot);
        } catch (NoSuchFileException | NotDirectoryException ignored) {
            return List.of();
        }
        final Map<String, DdevCustomCommand> commandsByName = new LinkedHashMap<>();

        for (final Path containerDir : containerDirs) {
            final String container = containerDir.getFileName().toString();
            for (final Path script : listSortedCommandFiles(containerDir)) {
                final DdevCustomCommand command = parseCommand(script, container);
                if (command != null && help.isProjectCommand(command.name(), container)) {
                    commandsByName.putIfAbsent(command.name(), command);
                }
            }
        }

        return commandsByName.values().stream()
                .sorted(Comparator.comparing(DdevCustomCommand::name))
                .toList();
    }

    private static @NotNull List<Path> listSortedDirectories(@NotNull Path root) throws IOException {
        final List<Path> dirs = new ArrayList<>();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(root)) {
            for (final Path entry : stream) {
                final String name = entry.getFileName().toString();
                if (!name.startsWith(".") && Files.isDirectory(entry)) {
                    dirs.add(entry);
                }
            }
        }
        dirs.sort(Comparator.comparing(p -> p.getFileName().toString()));
        return dirs;
    }

    private static @NotNull List<Path> listSortedCommandFiles(@NotNull Path containerDir) throws IOException {
        final List<Path> files = new ArrayList<>();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(containerDir)) {
            for (final Path entry : stream) {
                if (isCommandCandidate(entry)) {
                    files.add(entry);
                }
            }
        }
        files.sort(Comparator.comparing(p -> p.getFileName().toString()));
        return files;
    }

    static boolean isCommandCandidate(@NotNull Path entry) {
        if (!Files.isRegularFile(entry)) {
            return false;
        }
        final String name = entry.getFileName().toString();
        final String lower = name.toLowerCase(Locale.ROOT);
        return !name.startsWith(".")
                && !lower.endsWith(".example")
                && !lower.endsWith(".md")
                && !lower.endsWith(".txt")
                && !lower.startsWith("readme");
    }

    private static @Nullable DdevCustomCommand parseCommand(@NotNull Path script, @NotNull String container)
            throws IOException {
        // Use the registry for ProjectTypes, including all DDEV overrides. A read failure
        // aborts this scan so it cannot silently remove an existing run configuration.
        final String content = Files.readString(script, StandardCharsets.UTF_8);
        if (content.contains("\r\n")) {
            return null;
        }
        String description = null;
        String usage = null;
        final var lines = content.lines().iterator();
        while (lines.hasNext()) {
            final String trimmed = lines.next().trim();
            if (trimmed.startsWith(DESCRIPTION_PREFIX)) {
                description = trimmed.substring(DESCRIPTION_PREFIX.length()).trim();
            } else if (trimmed.startsWith(USAGE_PREFIX)) {
                usage = trimmed.substring(USAGE_PREFIX.length()).trim();
            }
        }

        // Cobra registers the first word of Usage. The script filename is only the default.
        final String name = usage == null || usage.isBlank()
                ? script.getFileName().toString() : usage.split("\\s+", 2)[0];
        return new DdevCustomCommand(
                name,
                container,
                emptyToNull(description),
                emptyToNull(usage),
                script
        );
    }

    private static @Nullable String emptyToNull(@Nullable String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
