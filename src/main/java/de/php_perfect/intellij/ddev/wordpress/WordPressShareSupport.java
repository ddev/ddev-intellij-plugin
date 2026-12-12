package de.php_perfect.intellij.ddev.wordpress;

import com.google.gson.Gson;
import com.google.gson.JsonSyntaxException;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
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
    private static final String GROUP_STATEMENT = "statement";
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
        final Path root = projectRoot.toAbsolutePath().normalize();
        final Path stateFile = checkedPath(root, stateFile(root));
        restoreStaleSession(root, docroot);
        if (Files.exists(stateFile)) {
            throw new IOException("Cannot safely restore the previous WordPress share from " + stateFile);
        }
        checkedPath(root, WordPressConfigManager.documentRoot(root, docroot));
        if (WordPressConfigManager.isBedrock(root, docroot)) {
            return null;
        }
        final Path config = findShareConfig(root, docroot);
        if (config == null) {
            return null;
        }

        checkedPath(root, config);
        final Path plugin = pluginPath(root, docroot);
        final String originalConfig = Files.readString(config);
        final String newline = originalConfig.contains("\r\n") ? "\r\n" : "\n";
        final String marker = "DDEV share " + UUID.randomUUID();
        final Map<String, String> replacements = new LinkedHashMap<>();
        String updatedConfig = originalConfig;
        for (String name : SHARE_CONSTANTS) {
            final Matcher matcher = WordPressConfigManager.constantPattern(name).matcher(updatedConfig);
            final PhpCode code = new PhpCode(updatedConfig);
            final StringBuilder result = new StringBuilder();
            int offset = 0;
            while (code.find(matcher)) {
                final String placeholder = "/* " + marker + ":" + replacements.size() + " */;";
                replacements.put(placeholder, matcher.group(GROUP_STATEMENT));
                result.append(updatedConfig, offset, matcher.start(GROUP_STATEMENT)).append(placeholder);
                offset = matcher.end(GROUP_STATEMENT);
            }
            updatedConfig = result.append(updatedConfig, offset, updatedConfig.length()).toString();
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

        final boolean pluginExisted = Files.exists(plugin);
        final byte[] originalPlugin = pluginExisted ? Files.readAllBytes(plugin) : null;

        persistState(stateFile, new PersistedState(
                config.toString(), replacements, plugin.toString(), pluginExisted,
                originalPlugin == null ? null : Base64.getEncoder().encodeToString(originalPlugin), fingerprint(originalConfig)));

        try {
            Files.writeString(config, updatedConfig, StandardCharsets.UTF_8);
            Files.createDirectories(plugin.getParent());
            Files.writeString(plugin, SHARE_PLUGIN, StandardCharsets.UTF_8);
        } catch (IOException exception) {
            rollbackShareStart(config, originalConfig, plugin, pluginExisted, originalPlugin, stateFile, exception);
            throw exception;
        }

        return new Session(root, config, replacements, plugin, originalPlugin, stateFile);
    }

    /**
     * Restores a WordPress configuration left behind by an IDE crash or hard termination during share.
     */
    public static void restoreStaleSession(@NotNull Path projectRoot) throws IOException {
        restoreStaleSession(projectRoot, null);
    }

    public static void restoreStaleSession(@NotNull Path projectRoot, @Nullable String docroot) throws IOException {
        final Path root = projectRoot.toAbsolutePath().normalize();
        final Path stateFile = checkedPath(root, stateFile(root));
        if (!Files.isRegularFile(stateFile)) {
            return;
        }

        // A checkout or copy can contain another project's recovery data. Reconstruct both targets
        // locally and use the persisted names only to check identity, never to select a file to write.
        checkedPath(root, WordPressConfigManager.documentRoot(root, docroot));
        final Path config = findShareConfig(root, docroot);
        if (config == null) {
            return;
        }
        checkedPath(root, config);
        final Path plugin = pluginPath(root, docroot);
        try {
            final PersistedState state = GSON.fromJson(Files.readString(stateFile), PersistedState.class);
            if (state == null || !config.toString().equals(state.configPath())
                    || !plugin.toString().equals(state.pluginPath()) || state.replacements() == null
                    || state.pluginExisted() != (state.originalPluginBase64() != null)) {
                return;
            }
            final byte[] backup = state.originalPluginBase64() == null ? null
                    : Base64.getDecoder().decode(state.originalPluginBase64());
            if (alreadyRestored(state, config, plugin, backup)
                    || restoreFiles(stateFile, config, state.replacements(), plugin, backup)) {
                Files.deleteIfExists(stateFile);
            }
        } catch (JsonSyntaxException | IllegalArgumentException ignored) {
            // Keep unrecognised recovery data for manual inspection. Never overwrite it with a new session.
        }
    }

    private static @NotNull Path pluginPath(@NotNull Path root, @Nullable String docroot) throws IOException {
        return checkedPath(root, WordPressConfigManager.documentRoot(root, docroot)
                .resolve("wp-content/mu-plugins/ddev-intellij-share.php"));
    }

    private static @NotNull Path checkedPath(@NotNull Path root, @NotNull Path path) throws IOException {
        final Path target = path.toAbsolutePath().normalize();
        if (!target.startsWith(root)) {
            throw new IOException("WordPress share path outside project: " + target);
        }
        Path current = root;
        for (Path part : root.relativize(target)) {
            current = current.resolve(part);
            if (Files.isSymbolicLink(current)) {
                throw new IOException("Refusing to follow a symbolic link during WordPress share: " + current);
            }
        }
        return target;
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
            if (!pluginExisted && Files.exists(plugin)) {
                Files.deleteIfExists(plugin);
            } else if (originalPlugin != null) {
                Files.write(plugin, originalPlugin);
            }
        } catch (IOException rollback) {
            cause.addSuppressed(rollback);
        }
        if (cause.getSuppressed().length != 0) {
            return;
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
        Files.writeString(stateFile, GSON.toJson(state), StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW);
    }

    private static boolean appearsOnce(@NotNull String text, @NotNull String token) {
        final int index = text.indexOf(token);
        return index >= 0 && index == text.lastIndexOf(token);
    }

    private static String fingerprint(String contents) {
        try {
            return Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256")
                    .digest(contents.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }

    // A previous close may already have restored wp-config.php while retaining the only backup
    // of a locally edited plugin. Once both files match, only the recovery file needs removing.
    private static boolean alreadyRestored(PersistedState state, Path config, Path plugin, byte @Nullable [] backup)
            throws IOException {
        return state.restoredConfigHash() != null && Files.isRegularFile(config)
                && state.restoredConfigHash().equals(fingerprint(Files.readString(config)))
                && (backup == null ? Files.notExists(plugin)
                : Files.isRegularFile(plugin) && Arrays.equals(backup, Files.readAllBytes(plugin)));
    }

    private static void rememberPartialRestore(Path stateFile, Path config, Map<String, String> replacements,
                                               Path plugin, byte[] backup, String restored) throws IOException {
        final PersistedState recovery = new PersistedState(config.toString(), replacements, plugin.toString(),
                true, Base64.getEncoder().encodeToString(backup), fingerprint(restored));
        final Path temporary = Files.createTempFile(stateFile.getParent(), STATE_FILE, ".tmp");
        try {
            Files.writeString(temporary, GSON.toJson(recovery), StandardCharsets.UTF_8);
            Files.move(temporary, stateFile, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private static boolean restoreFiles(@NotNull Path stateFile, @NotNull Path config, @NotNull Map<String, String> replacements,
                                        @NotNull Path plugin, byte @Nullable [] originalPlugin) throws IOException {
        if (!Files.isRegularFile(config)) {
            return false;
        }
        final String current = Files.readString(config);
        // Only undo the session still present in this configuration. Another share may have taken over.
        final String definitions = replacements.entrySet().stream()
                .filter(entry -> "".equals(entry.getValue()) && entry.getKey() != null
                        && entry.getKey().stripLeading().startsWith("/* DDEV share ")
                        && entry.getKey().contains("define( 'WP_SHARED_URL'")
                        && appearsOnce(current, entry.getKey()))
                .map(Map.Entry::getKey).findFirst().orElse(null);
        if (definitions == null) {
            return false;
        }
        final String marker = definitions.stripLeading().split(" \\*/", 2)[0];
        String restored = current.replace(definitions, "");
        for (Map.Entry<String, String> entry : replacements.entrySet()) {
            if (definitions.equals(entry.getKey())) {
                continue;
            }
            if (entry.getKey() == null || !entry.getKey().startsWith(marker + ":") || entry.getValue() == null
                    || !appearsOnce(current, entry.getKey())) {
                return false;
            }
            restored = restored.replace(entry.getKey(), entry.getValue());
        }

        final boolean conflict = !restorePlugin(plugin, originalPlugin);
        if (conflict) {
            rememberPartialRestore(stateFile, config, replacements, plugin, originalPlugin, restored);
        }
        Files.writeString(config, restored, StandardCharsets.UTF_8);
        return !conflict;
    }

    private static boolean restorePlugin(Path plugin, byte @Nullable [] originalPlugin) throws IOException {
        // A user may have replaced the temporary plugin while sharing.
        final byte[] current = Files.isRegularFile(plugin) ? Files.readAllBytes(plugin) : null;
        if (!Arrays.equals(current, SHARE_PLUGIN.getBytes(StandardCharsets.UTF_8))) {
            return originalPlugin == null || Arrays.equals(originalPlugin, current);
        }
        if (originalPlugin == null) {
            Files.delete(plugin);
        } else {
            Files.write(plugin, originalPlugin);
        }
        return true;
    }

    private record PersistedState(
            @Nullable String configPath,
            @Nullable Map<String, String> replacements,
            @Nullable String pluginPath,
            boolean pluginExisted,
            @Nullable String originalPluginBase64,
            @Nullable String restoredConfigHash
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
        private final @NotNull Path root;
        private final @NotNull Path config;
        private final @NotNull Map<String, String> replacements;
        private final @NotNull Path plugin;
        private final byte @Nullable [] originalPlugin;
        private final @NotNull Path stateFile;
        private boolean closed;

        private Session(@NotNull Path root, @NotNull Path config, @NotNull Map<String, String> replacements,
                        @NotNull Path plugin, byte @Nullable [] originalPlugin,
                        @NotNull Path stateFile) {
            this.root = root;
            this.config = config;
            this.replacements = replacements;
            this.plugin = plugin;
            this.originalPlugin = originalPlugin;
            this.stateFile = stateFile;
        }

        @Override
        public synchronized void close() throws IOException {
            if (this.closed) {
                return;
            }
            checkedPath(this.root, this.stateFile);
            checkedPath(this.root, this.config);
            checkedPath(this.root, this.plugin);
            if (restoreFiles(this.stateFile, this.config, this.replacements, this.plugin, this.originalPlugin)) {
                Files.deleteIfExists(this.stateFile);
            }
            this.closed = true;
        }
    }
}
