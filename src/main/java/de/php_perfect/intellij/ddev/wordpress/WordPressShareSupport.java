package de.php_perfect.intellij.ddev.wordpress;

import com.google.gson.Gson;
import com.google.gson.JsonSyntaxException;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Makes WordPress output use a temporary DDEV share URL without changing database content. */
public final class WordPressShareSupport {
    private static final Gson GSON = new Gson();
    private static final String STATE_FILE = ".ddev-intellij-share-state.json";
    private static final Pattern PHP_OPEN_TAG = Pattern.compile("(?i)<\\?php\\b");
    private static final List<String> SHARE_CONSTANTS = List.of("WP_SHARED_URL", "WP_HOME", "WP_SITEURL");
    private static final String SHARE_PLUGIN = """
            <?php
            /** Temporary DDEV share URL rewriting, managed by the DDEV Integration plugin. */
            if ( ! defined( 'WP_SHARED_URL' ) ) {
                return;
            }

            add_action( 'template_redirect', static function (): void {
                ob_start( static function ( string $html ): string {
                    $local_host = $_SERVER['DDEV_HOSTNAME'] ?? '';
                    if ( '' === $local_host ) {
                        return $html;
                    }

                    $share_url = rtrim( WP_SHARED_URL, '/' );
                    return str_replace(
                        [
                            'https://' . $local_host,
                            'https://www.' . $local_host,
                            'http://' . $local_host,
                            'http://www.' . $local_host,
                        ],
                        $share_url,
                        $html
                    );
                } );
            }, 0 );
            """;

    private WordPressShareSupport() {
    }

    public static @Nullable Session start(@NotNull Path projectRoot, @NotNull String shareUrl)
            throws IOException {
        return start(projectRoot, null, shareUrl);
    }

    public static @Nullable Session start(@NotNull Path projectRoot, @Nullable String docroot,
                                          @NotNull String shareUrl) throws IOException {
        restoreStaleSession(projectRoot);
        if (WordPressConfigManager.isBedrock(projectRoot, docroot)) {
            return null;
        }
        final Path config = findShareConfig(projectRoot, docroot);
        if (config == null) {
            return null;
        }

        final String originalConfig = Files.readString(config);
        final String newline = originalConfig.contains("\r\n") ? "\r\n" : "\n";
        final String marker = "DDEV share " + UUID.randomUUID();
        final Map<String, String> replacements = new LinkedHashMap<>();
        String updatedConfig = originalConfig;
        for (String name : SHARE_CONSTANTS) {
            updatedConfig = WordPressConfigManager.constantPattern(name).matcher(updatedConfig).replaceAll(match -> {
                final String placeholder = "/* " + marker + ":" + replacements.size() + " */;";
                replacements.put(placeholder, match.group());
                return Matcher.quoteReplacement(placeholder);
            });
        }
        final int insertionOffset = findInsertionOffset(updatedConfig);
        if (insertionOffset < 0) {
            throw new IOException("Missing PHP opening tag in " + config);
        }
        final String definitions = newline + "/* " + marker + " */" + newline
                + "define( 'WP_SHARED_URL', '" + escapePhpString(shareUrl) + "' );" + newline
                + "define( 'WP_HOME', isset( $_SERVER['HTTP_HOST'] ) ? 'https://' . $_SERVER['HTTP_HOST'] : WP_SHARED_URL );" + newline
                + "define( 'WP_SITEURL', WP_HOME . '/' );" + newline;
        replacements.put(definitions, "");
        updatedConfig = updatedConfig.substring(0, insertionOffset) + definitions
                + updatedConfig.substring(insertionOffset);

        final Path plugin = WordPressConfigManager.documentRoot(projectRoot, docroot)
                .resolve("wp-content/mu-plugins/ddev-intellij-share.php");
        final boolean pluginExisted = Files.exists(plugin);
        final byte[] originalPlugin = pluginExisted ? Files.readAllBytes(plugin) : null;
        final Path stateFile = stateFile(projectRoot);

        persistState(stateFile, new PersistedState(
                config.toString(), replacements, plugin.toString(), pluginExisted,
                originalPlugin == null ? null : Base64.getEncoder().encodeToString(originalPlugin)));

        try {
            Files.writeString(config, updatedConfig, StandardCharsets.UTF_8);
            Files.createDirectories(plugin.getParent());
            Files.writeString(plugin, SHARE_PLUGIN, StandardCharsets.UTF_8);
        } catch (IOException exception) {
            rollbackShareStart(config, originalConfig, plugin, pluginExisted, originalPlugin, stateFile, exception);
            throw exception;
        }

        return new Session(config, replacements, plugin, pluginExisted, originalPlugin, stateFile);
    }

    /**
     * Restores a WordPress configuration left behind by an IDE crash or hard termination during share.
     */
    public static void restoreStaleSession(@NotNull Path projectRoot) throws IOException {
        final Path stateFile = stateFile(projectRoot);
        if (!Files.isRegularFile(stateFile)) {
            return;
        }
        final PersistedState persisted;
        try {
            persisted = GSON.fromJson(Files.readString(stateFile, StandardCharsets.UTF_8), PersistedState.class);
        } catch (JsonSyntaxException exception) {
            Files.deleteIfExists(stateFile);
            return;
        }
        if (persisted != null && persisted.configPath() != null && persisted.pluginPath() != null) {
            try {
                final byte[] pluginBytes = persisted.originalPluginBase64() == null
                        ? null
                        : Base64.getDecoder().decode(persisted.originalPluginBase64());
                restoreFiles(Path.of(persisted.configPath()),
                        persisted.replacements() != null ? persisted.replacements() : Map.of(),
                        Path.of(persisted.pluginPath()), persisted.pluginExisted(), pluginBytes);
            } catch (IllegalArgumentException ignored) {
                // Corrupt base64 or path in state file; discard stale state so future shares are unblocked.
            }
        }
        Files.deleteIfExists(stateFile);
    }

    private static void rollbackShareStart(@NotNull Path config, @NotNull String originalConfig, @NotNull Path plugin,
                                           boolean pluginExisted, byte @Nullable [] originalPlugin,
                                           @NotNull Path stateFile, @NotNull IOException cause) {
        try {
            Files.writeString(config, originalConfig, StandardCharsets.UTF_8);
        } catch (IOException rollback) {
            cause.addSuppressed(rollback);
        }
        try {
            if (!pluginExisted) {
                Files.deleteIfExists(plugin);
            } else if (originalPlugin != null) {
                Files.write(plugin, originalPlugin);
            }
        } catch (IOException rollback) {
            cause.addSuppressed(rollback);
        }
        try {
            Files.deleteIfExists(stateFile);
        } catch (IOException rollback) {
            cause.addSuppressed(rollback);
        }
    }

    private static @Nullable Path findShareConfig(@NotNull Path projectRoot, @Nullable String docroot) {
        // Prefer user-owned wp-config.php over DDEV-managed wp-config-ddev.php.
        final Path wpConfig = WordPressConfigManager.findFile(projectRoot, docroot, "wp-config.php");
        if (wpConfig != null) {
            return wpConfig;
        }
        return WordPressConfigManager.findFile(projectRoot, docroot, "wp-config-ddev.php");
    }

    private static @NotNull Path stateFile(@NotNull Path projectRoot) {
        return projectRoot.resolve(".ddev").resolve(STATE_FILE);
    }

    private static void persistState(@NotNull Path stateFile, @NotNull PersistedState state) throws IOException {
        if (stateFile.getParent() != null) {
            Files.createDirectories(stateFile.getParent());
        }
        Files.writeString(stateFile, GSON.toJson(state), StandardCharsets.UTF_8);
    }

    private static void restoreFiles(@NotNull Path config, @NotNull Map<String, String> replacements,
                                     @NotNull Path plugin, boolean pluginExisted, byte @Nullable [] originalPlugin)
            throws IOException {
        if (Files.isRegularFile(config)) {
            String content = Files.readString(config);
            for (Map.Entry<String, String> replacement : replacements.entrySet()) {
                content = content.replace(replacement.getKey(), replacement.getValue());
            }
            Files.writeString(config, content, StandardCharsets.UTF_8);
        }

        if (pluginExisted && originalPlugin != null) {
            Files.write(plugin, originalPlugin);
        } else {
            Files.deleteIfExists(plugin);
        }
    }

    private record PersistedState(
            @Nullable String configPath,
            @Nullable Map<String, String> replacements,
            @Nullable String pluginPath,
            boolean pluginExisted,
            @Nullable String originalPluginBase64
    ) {
    }

    /**
     * Finds the offset right after {@code <?php} and any leading {@code declare(...);} statements
     * (which PHP requires to appear before any other statements).
     */
    private static int findInsertionOffset(@NotNull String content) {
        final Matcher openingTag = PHP_OPEN_TAG.matcher(content);
        if (!openingTag.find()) {
            return -1;
        }

        int pos = openingTag.end();
        while (pos < content.length()) {
            final int afterDeclare = matchDeclareStatement(content, skipWhitespaceAndComments(content, pos));
            if (afterDeclare < 0) {
                break;
            }
            pos = afterDeclare;
        }
        return pos;
    }

    private static int skipWhitespaceAndComments(@NotNull String content, int start) {
        int pos = start;
        final int length = content.length();
        while (pos < length) {
            final char c = content.charAt(pos);
            if (Character.isWhitespace(c)) {
                pos++;
            } else if (content.startsWith("/*", pos)) {
                final int end = content.indexOf("*/", pos + 2);
                pos = end < 0 ? length : end + 2;
            } else if (content.startsWith("//", pos) || c == '#') {
                pos = skipToEndOfLine(content, pos);
            } else {
                break;
            }
        }
        return pos;
    }

    private static int skipToEndOfLine(@NotNull String content, int start) {
        int pos = start;
        while (pos < content.length() && content.charAt(pos) != '\n' && content.charAt(pos) != '\r') {
            pos++;
        }
        return pos;
    }

    private static int matchDeclareStatement(@NotNull String content, int start) {
        if (!content.regionMatches(true, start, "declare", 0, 7)) {
            return -1;
        }
        int pos = skipHorizontalOrAnyWhitespace(content, start + 7);
        if (pos >= content.length() || content.charAt(pos) != '(') {
            return -1;
        }
        final int closeParen = content.indexOf(')', pos + 1);
        if (closeParen < 0) {
            return -1;
        }
        pos = skipHorizontalOrAnyWhitespace(content, closeParen + 1);
        if (pos >= content.length() || content.charAt(pos) != ';') {
            return -1;
        }
        return pos + 1;
    }

    private static int skipHorizontalOrAnyWhitespace(@NotNull String content, int start) {
        int pos = start;
        while (pos < content.length() && Character.isWhitespace(content.charAt(pos))) {
            pos++;
        }
        return pos;
    }

    private static @NotNull String escapePhpString(@NotNull String value) {
        return value.replace("\\", "\\\\").replace("'", "\\'");
    }

    public static final class Session implements AutoCloseable {
        private final @NotNull Path config;
        private final @NotNull Map<String, String> replacements;
        private final @NotNull Path plugin;
        private final boolean pluginExisted;
        private final byte @Nullable [] originalPlugin;
        private final @NotNull Path stateFile;
        private boolean closed;

        private Session(@NotNull Path config, @NotNull Map<String, String> replacements,
                        @NotNull Path plugin, boolean pluginExisted, byte @Nullable [] originalPlugin,
                        @NotNull Path stateFile) {
            this.config = config;
            this.replacements = replacements;
            this.plugin = plugin;
            this.pluginExisted = pluginExisted;
            this.originalPlugin = originalPlugin;
            this.stateFile = stateFile;
        }

        @Override
        public synchronized void close() throws IOException {
            if (this.closed) {
                return;
            }
            restoreFiles(this.config, this.replacements, this.plugin, this.pluginExisted, this.originalPlugin);
            Files.deleteIfExists(this.stateFile);
            this.closed = true;
        }
    }
}
