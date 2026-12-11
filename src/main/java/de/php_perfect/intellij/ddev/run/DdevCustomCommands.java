package de.php_perfect.intellij.ddev.run;

import com.intellij.openapi.diagnostic.Logger;
import de.php_perfect.intellij.ddev.cmd.CommandHelp;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.BufferedReader;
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
    private static final Logger LOG = Logger.getInstance(DdevCustomCommands.class);
    private static final int MAX_HEADER_LINES = 40;
    private static final String DESCRIPTION_PREFIX = "## Description:";
    private static final String USAGE_PREFIX = "## Usage:";
    private static final String PROJECT_TYPES_PREFIX = "## ProjectTypes:";

    private DdevCustomCommands() {
    }

    public static @NotNull List<DdevCustomCommand> discover(@NotNull Path projectRoot, @Nullable String projectType,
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
                final DdevCustomCommand command = parseCommand(script, container, projectType);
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

    private static @Nullable DdevCustomCommand parseCommand(@NotNull Path script, @NotNull String container,
                                                            @Nullable String projectType) {
        String description = null;
        String usage = null;
        List<String> allowedTypes = List.of();

        try {
            // DDEV rejects CRLF anywhere in the script, including after the directive header.
            final String content = Files.readString(script, StandardCharsets.UTF_8);
            if (content.contains("\r\n")) {
                return null;
            }
            for (final String line : content.lines().limit(MAX_HEADER_LINES).toList()) {
                final String trimmed = line.trim();
                if (trimmed.startsWith(DESCRIPTION_PREFIX)) {
                    description = trimmed.substring(DESCRIPTION_PREFIX.length()).trim();
                } else if (trimmed.startsWith(USAGE_PREFIX)) {
                    usage = trimmed.substring(USAGE_PREFIX.length()).trim();
                } else if (trimmed.startsWith(PROJECT_TYPES_PREFIX)) {
                    allowedTypes = parseProjectTypes(trimmed.substring(PROJECT_TYPES_PREFIX.length()));
                }
            }
        } catch (IOException exception) {
            LOG.debug("Could not read custom DDEV command header from " + script, exception);
            return null;
        }

        if (!matchesProjectType(allowedTypes, projectType)) {
            return null;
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

    private static @NotNull List<String> parseProjectTypes(@NotNull String raw) {
        final List<String> types = new ArrayList<>();
        for (final String part : raw.split(",")) {
            final String trimmed = part.trim().toLowerCase(Locale.ROOT);
            if (!trimmed.isEmpty()) {
                types.add(trimmed);
            }
        }
        return types;
    }

    private static boolean matchesProjectType(@NotNull List<String> allowedTypes, @Nullable String projectType) {
        if (allowedTypes.isEmpty() || projectType == null || projectType.isBlank()) {
            return true;
        }
        return allowedTypes.contains(projectType.trim().toLowerCase(Locale.ROOT));
    }

    public static @Nullable String readProjectType(@NotNull Path projectRoot) {
        final Path configPath = projectRoot.resolve(".ddev").resolve("config.yaml");
        if (!Files.isRegularFile(configPath)) {
            return null;
        }
        try (BufferedReader reader = Files.newBufferedReader(configPath, StandardCharsets.UTF_8)) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (!line.startsWith(" ") && !line.startsWith("\t") && line.startsWith("type:")) {
                    final String value = line.substring("type:".length()).trim();
                    final int commentIdx = value.indexOf('#');
                    final String withoutComment = (commentIdx >= 0 ? value.substring(0, commentIdx) : value).trim();
                    return stripQuotes(withoutComment);
                }
            }
        } catch (IOException exception) {
            LOG.debug("Could not read project type from " + configPath, exception);
        }
        return null;
    }

    private static @Nullable String stripQuotes(@NotNull String value) {
        String result = value;
        if (result.length() >= 2 && ((result.startsWith("\"") && result.endsWith("\""))
                || (result.startsWith("'") && result.endsWith("'")))) {
            result = result.substring(1, result.length() - 1).trim();
        }
        return emptyToNull(result);
    }

    private static @Nullable String emptyToNull(@Nullable String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
