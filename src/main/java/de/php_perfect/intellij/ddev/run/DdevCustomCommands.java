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
        // A README-like prefix or documentation extension does not determine whether
        // a script is runnable. The project-specific shell entry in help does.
        return !name.startsWith(".") && !name.endsWith(".example");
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
            final String line = lines.next();
            if (line.startsWith(DESCRIPTION_PREFIX)) {
                description = line.substring(DESCRIPTION_PREFIX.length()).trim();
            } else if (line.startsWith(USAGE_PREFIX)) {
                usage = trimSpaces(line.substring(USAGE_PREFIX.length()));
            }
        }

        // Cobra registers the first word of Usage. The script filename is only the default.
        final String registeredUsage = usage == null || usage.isBlank() ? script.getFileName().toString() : usage;
        final String name = registeredUsage.split(" ", 2)[0];
        return new DdevCustomCommand(
                name,
                container,
                emptyToNull(description),
                emptyToNull(usage),
                script
        );
    }

    // DDEV strips ordinary spaces only. Tabs can be part of the actual registered name.
    static @NotNull String trimSpaces(@NotNull String input) {
        int start = 0;
        int end = input.length();
        while (start < end && input.charAt(start) == ' ') {
            start++;
        }
        while (end > start && input.charAt(end - 1) == ' ') {
            end--;
        }
        return input.substring(start, end);
    }

    private static @Nullable String emptyToNull(@Nullable String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
