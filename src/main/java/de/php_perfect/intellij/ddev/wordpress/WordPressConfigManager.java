package de.php_perfect.intellij.ddev.wordpress;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import de.php_perfect.intellij.ddev.DdevIntegrationBundle;
import de.php_perfect.intellij.ddev.cmd.Description;
import de.php_perfect.intellij.ddev.state.DdevStateManager;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class WordPressConfigManager {
    private static final String WP_CONFIG = "wp-config.php";
    private static final String WP_CONFIG_DDEV = "wp-config-ddev.php";
    private static final String CONST_WP_DEBUG_LOG = "WP_DEBUG_LOG";
    private static final String CONST_WP_DEBUG_DISPLAY = "WP_DEBUG_DISPLAY";
    private static final String GROUP_VALUE = "value";
    private static final String MANAGED_MARKER = "// ddev-intellij-managed";
    /**
     * DDEV may overwrite any file that still carries this signature, so wp-config.php loses it once
     * the plugin writes settings into it. wp-config-ddev.php keeps it: DDEV has to keep regenerating
     * that file, and wp-config.php overrides its guarded definitions.
     */
    private static final String DDEV_GENERATED_SIGNATURE = "#ddev-generated";
    private static final Pattern DDEV_GENERATED_LINE = Pattern.compile("(?m)^[\\t #*/]*" + DDEV_GENERATED_SIGNATURE + "[^\\r\\n]*\\R?");
    private static final Pattern DDEV_MANAGES_LINE = Pattern.compile("(?m)^[\\t *]*ddev manages this file[^\\r\\n]*\\R?");
    private static final Pattern DDEV_LEAVE_ALONE_LINE = Pattern.compile("(?m)^[\\t *]*It is recommended that you leave this file alone\\.[\\t ]*\\R?");

    public enum DebugMode {
        ENABLED,
        SILENT,
        DISABLED
    }

    public record DebugState(boolean enabled, boolean silent) {
    }

    public record UpdateResult(@NotNull Path config, boolean removedDdevGenerated) {
    }

    private WordPressConfigManager() {
    }

    public static @Nullable String docroot(@NotNull Project project) {
        final Description description = DdevStateManager.getInstance(project).getState().getDescription();
        return description == null ? null : description.getDocroot();
    }

    public static @NotNull Path documentRoot(@NotNull Path projectRoot, @Nullable String docroot) {
        return docroot == null || docroot.isBlank() ? projectRoot : projectRoot.resolve(docroot).normalize();
    }

    public static boolean isBedrock(@NotNull Path projectRoot, @Nullable String docroot) {
        if (Files.isRegularFile(projectRoot.resolve("config/application.php"))
                && (Files.isRegularFile(projectRoot.resolve("web/wp-config.php"))
                || Files.isDirectory(projectRoot.resolve("web/app")))) {
            return true;
        }
        final Path wpConfig = findFile(projectRoot, docroot, WP_CONFIG);
        if (wpConfig == null) {
            return false;
        }
        try {
            final String content = Files.readString(wpConfig);
            return content.contains("config/application.php") || content.contains("Roots\\WPConfig\\Config");
        } catch (IOException ignored) {
            return false;
        }
    }

    public static @Nullable Path findFile(@NotNull Path projectRoot, @Nullable String docroot,
                                          @NotNull String relativePath) {
        final Path documentRoot = documentRoot(projectRoot, docroot);
        final Path file = documentRoot.resolve(relativePath);
        if (Files.isRegularFile(file)) {
            return file;
        }
        // WordPress also supports wp-config.php in the parent of its document root.
        if ((relativePath.equals(WP_CONFIG) || relativePath.equals(WP_CONFIG_DDEV))
                && documentRoot.getParent() != null
                && documentRoot.getParent().startsWith(projectRoot.normalize())) {
            final Path parentConfig = documentRoot.getParent().resolve(relativePath);
            if (Files.isRegularFile(parentConfig)) {
                return parentConfig;
            }
        }
        return null;
    }

    public static @Nullable Path findConfig(@NotNull Path projectRoot) {
        return findConfig(projectRoot, null);
    }

    public static @Nullable Path findConfig(@NotNull Path projectRoot, @Nullable String docroot) {
        final Path documentRoot = documentRoot(projectRoot, docroot);
        for (String name : List.of(WP_CONFIG_DDEV, WP_CONFIG)) {
            final Path file = documentRoot.resolve(name);
            if (Files.isRegularFile(file)) {
                return file;
            }
        }
        final Path ddevConfig = findFile(projectRoot, docroot, WP_CONFIG_DDEV);

        if (ddevConfig != null) {
            return ddevConfig;
        }

        return findFile(projectRoot, docroot, WP_CONFIG);
    }

    public static @Nullable DebugState readDebugState(@NotNull Path projectRoot) throws IOException {
        return readDebugState(projectRoot, null);
    }

    /**
     * Reads the effective debug state. wp-config.php is evaluated before it includes
     * wp-config-ddev.php, whose definitions are guarded with {@code defined( 'X' ) ||}, so a
     * definition in wp-config.php takes precedence.
     */
    public static @Nullable DebugState readDebugState(@NotNull Path projectRoot, @Nullable String docroot) throws IOException {
        return readDebugState(null, projectRoot, docroot);
    }

    public static @Nullable DebugState readDebugState(@Nullable Project project, @NotNull Path projectRoot,
                                                      @Nullable String docroot) throws IOException {
        final Path config = findFile(projectRoot, docroot, WP_CONFIG);
        final Path ddevConfig = findFile(projectRoot, docroot, WP_CONFIG_DDEV);

        if (config == null && ddevConfig == null) {
            return null;
        }

        final List<String> contents = new ArrayList<>();
        for (Path file : new Path[]{config, ddevConfig}) {
            if (file != null) {
                contents.add(readCurrentContent(project, file));
            }
        }
        final boolean enabled = isTrue(contents, "WP_DEBUG");
        final boolean silent = enabled && isTrue(contents, CONST_WP_DEBUG_LOG) && isFalse(contents, CONST_WP_DEBUG_DISPLAY);
        return new DebugState(enabled, silent);
    }

    public static @NotNull Path setDebugMode(@NotNull Path projectRoot, @NotNull DebugMode mode) throws IOException {
        return setDebugMode(projectRoot, null, mode);
    }

    public static @NotNull Path setDebugMode(@NotNull Path projectRoot, @Nullable String docroot,
                                             @NotNull DebugMode mode) throws IOException {
        return setDebugMode(null, projectRoot, docroot, mode).config();
    }

    public static @NotNull UpdateResult setDebugMode(@Nullable Project project, @NotNull Path projectRoot,
                                                     @Nullable String docroot, @NotNull DebugMode mode)
            throws IOException {
        if (isBedrock(projectRoot, docroot)) {
            throw new IOException("Bedrock manages WordPress constants in config/application.php and .env.");
        }
        final Path config = findFile(projectRoot, docroot, WP_CONFIG);

        if (config == null) {
            throw new IOException("No wp-config.php found in " + projectRoot);
        }

        if (!config.toRealPath().startsWith(projectRoot.toRealPath())) {
            throw new IOException("WordPress configuration outside project: " + config);
        }

        if (project != null && ApplicationManager.getApplication() != null) {
            final UpdateResult documentResult = tryUpdateViaDocument(project, config, mode);
            if (documentResult != null) {
                return documentResult;
            }
        }

        final String original = Files.readString(config);
        final boolean removedDdevGenerated = DDEV_GENERATED_LINE.matcher(original).find();
        final String updated = applyDebugMode(original, mode);
        Files.writeString(config, updated);
        return new UpdateResult(config, removedDdevGenerated);
    }

    private static @Nullable UpdateResult tryUpdateViaDocument(@NotNull Project project, @NotNull Path config,
                                                               @NotNull DebugMode mode) {
        VirtualFile virtualFile = LocalFileSystem.getInstance().findFileByNioFile(config);
        if (virtualFile == null) {
            virtualFile = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(config);
        }
        if (virtualFile == null) {
            return null;
        }
        final VirtualFile targetFile = virtualFile;
        final AtomicBoolean applied = new AtomicBoolean(false);
        final AtomicBoolean removedSignature = new AtomicBoolean(false);
        ApplicationManager.getApplication().invokeAndWait(() -> {
            if (project.isDisposed()) {
                return;
            }
            final FileDocumentManager documentManager = FileDocumentManager.getInstance();
            final Document document = documentManager.getDocument(targetFile);
            if (document == null) {
                return;
            }
            final String original = document.getText();
            removedSignature.set(DDEV_GENERATED_LINE.matcher(original).find());
            final String updated = applyDebugMode(original, mode);
            WriteCommandAction.writeCommandAction(project)
                    .withName(DdevIntegrationBundle.message("wordpress.debug.undoName"))
                    .run(() -> document.setText(updated));
            documentManager.saveDocument(document);
            applied.set(true);
        });
        return applied.get() ? new UpdateResult(config, removedSignature.get()) : null;
    }

    private static @NotNull String readCurrentContent(@Nullable Project project, @NotNull Path file) throws IOException {
        if (project != null && ApplicationManager.getApplication() != null) {
            final VirtualFile virtualFile = LocalFileSystem.getInstance().findFileByNioFile(file);
            if (virtualFile != null) {
                final Optional<String> cached = ReadAction.compute(() ->
                        Optional.ofNullable(FileDocumentManager.getInstance().getCachedDocument(virtualFile))
                                .map(Document::getText));
                if (cached.isPresent()) {
                    return cached.get();
                }
            }
        }
        return Files.readString(file);
    }

    private static @NotNull String applyDebugMode(@NotNull String original, @NotNull DebugMode mode) {
        String content = takeOwnership(original);
        content = setBoolean(content, "WP_DEBUG", mode != DebugMode.DISABLED, false);

        if (mode == DebugMode.SILENT) {
            content = enableDebugLog(content);
            content = setBoolean(content, CONST_WP_DEBUG_DISPLAY, false, true);
        } else {
            content = removeManagedConstant(content, CONST_WP_DEBUG_LOG);
            content = removeManagedConstant(content, CONST_WP_DEBUG_DISPLAY);
            if (mode == DebugMode.ENABLED && isFalse(List.of(content), CONST_WP_DEBUG_DISPLAY)) {
                // Keep user-authored WP_DEBUG_DISPLAY intact while ensuring display is enabled.
                content = setBoolean(content, CONST_WP_DEBUG_DISPLAY, true, false);
            }
        }
        return content;
    }

    private static @NotNull String enableDebugLog(@NotNull String content) {
        final Matcher matcher = constantPattern(CONST_WP_DEBUG_LOG).matcher(content);
        if (new PhpCode(content).find(matcher)) {
            final String existing = matcher.group(GROUP_VALUE).trim();
            // Preserve custom log paths (e.g. '/var/log/wp.log') or already-truthy definitions.
            if (!"false".equalsIgnoreCase(existing) && !"0".equals(existing) && !"''".equals(existing) && !"\"\"".equals(existing)) {
                return content;
            }
            return content.substring(0, matcher.start(GROUP_VALUE)) + "true" + content.substring(matcher.end(GROUP_VALUE));
        }
        return insertDefinition(content, "define( '" + CONST_WP_DEBUG_LOG + "', true ); " + MANAGED_MARKER);
    }

    private static @NotNull String takeOwnership(@NotNull String content) {
        final Matcher signature = DDEV_GENERATED_LINE.matcher(content);
        if (!signature.find()) {
            return content;
        }
        String result = signature.replaceAll("");
        result = DDEV_MANAGES_LINE.matcher(result).replaceAll("");
        return DDEV_LEAVE_ALONE_LINE.matcher(result).replaceAll("");
    }

    private static boolean isTrue(@NotNull List<String> contents, @NotNull String name) {
        final String value = constantValue(contents, name);
        if (value == null) {
            return false;
        }
        final String trimmed = value.trim();
        if ("true".equalsIgnoreCase(trimmed) || "1".equals(trimmed)) {
            return true;
        }
        // In WordPress, WP_DEBUG_LOG accepts a non-empty file path string as a truthy value.
        if (CONST_WP_DEBUG_LOG.equals(name) && trimmed.length() > 2
                && ((trimmed.startsWith("'") && trimmed.endsWith("'")) || (trimmed.startsWith("\"") && trimmed.endsWith("\"")))) {
            return true;
        }
        // DDEV's stock wp-config-ddev.php defaults WP_DEBUG to true via:
        // getenv( 'WP_DEBUG' ) === false || getenv( 'WP_DEBUG' ) === 'true'
        return trimmed.contains("getenv") && trimmed.contains("=== false");
    }

    private static boolean isFalse(@NotNull List<String> contents, @NotNull String name) {
        final String value = constantValue(contents, name);
        return value != null && ("false".equalsIgnoreCase(value.trim()) || "0".equals(value.trim()));
    }

    private static @Nullable String constantValue(@NotNull List<String> contents, @NotNull String name) {
        for (String content : contents) {
            final Matcher matcher = constantPattern(name).matcher(content);
            if (new PhpCode(content).find(matcher)) {
                return matcher.group(GROUP_VALUE);
            }
        }
        return null;
    }

    /**
     * Rewrites only the value of an existing definition, so a {@code defined( 'X' ) ||} guard and
     * the surrounding formatting are kept.
     */
    private static @NotNull String setBoolean(@NotNull String content, @NotNull String name, boolean value, boolean markManaged) {
        final Matcher matcher = constantPattern(name).matcher(content);

        if (new PhpCode(content).find(matcher)) {
            return content.substring(0, matcher.start(GROUP_VALUE)) + value + content.substring(matcher.end(GROUP_VALUE));
        }

        final String suffix = markManaged ? " " + MANAGED_MARKER : "";
        return insertDefinition(content, "define( '" + name + "', " + value + " );" + suffix);
    }

    /**
     * Removes only definitions previously inserted by this plugin (carrying {@link #MANAGED_MARKER}),
     * leaving all user-authored constants untouched.
     */
    private static @NotNull String removeManagedConstant(@NotNull String content, @NotNull String name) {
        final Matcher matcher = managedConstantLinePattern(name).matcher(content);
        final PhpCode code = new PhpCode(content);
        final StringBuilder result = new StringBuilder();
        while (code.find(matcher)) {
            matcher.appendReplacement(result, "");
        }
        return matcher.appendTail(result).toString();
    }

    private static @NotNull Pattern managedConstantLinePattern(@NotNull String name) {
        final String quotedName = Pattern.quote(name);
        return Pattern.compile("(?m)^[\\t ]*"
                + "(?:defined\\s*\\(\\s*(['\"])" + quotedName + "\\1\\s*\\)\\s*\\|\\|\\s*)?"
                + "define\\s*\\(\\s*(['\"])" + quotedName + "\\2\\s*,\\s*[^;\\r\\n]+?\\s*\\)\\s*;[\\t ]*"
                + Pattern.quote(MANAGED_MARKER) + "[\\t ]*\\R?");
    }

    /**
     * The statement includes an optional short-circuit guard, but excludes both sides of any
     * surrounding if block. Sharing can then replace the statement with an empty statement.
     */
    static @NotNull Pattern constantPattern(@NotNull String name) {
        final String quotedName = Pattern.quote(name);
        return Pattern.compile("(?m)(?:^|(?<=;)|(?<=<\\?php)|(?<=\\{))[\\t ]*"
                + "(?:if\\s*\\(\\s*!\\s*defined\\s*\\(\\s*(['\"])" + quotedName + "\\1\\s*\\)\\s*\\)\\s*(?:\\{\\s*)?)?"
                + "(?<statement>(?:defined\\s*\\(\\s*(['\"])" + quotedName + "\\3\\s*\\)\\s*\\|\\|\\s*)?"
                + "define\\s*\\(\\s*(['\"])" + quotedName + "\\4\\s*,\\s*(?<value>[^;\\r\\n]+?)\\s*\\)\\s*;)"
                + "(?=[\\t ]*(?://|#|/\\*|\\}|\\R|$|\\w|\\$|\\?>))");
    }

    private static @NotNull String insertDefinition(@NotNull String content, @NotNull String definition) {
        final String newline = content.contains("\r\n") ? "\r\n" : "\n";
        // Whichever comes first: the DDEV include, the bootstrap or the "stop editing" marker.
        final Matcher anchor = Pattern.compile("(?im)(?:^|(?<=;)|(?<=<\\?php))[\\t ]*(?:/\\*\\s+That's all"
                + "|\\$\\w+\\s*=.*wp-config-ddev\\.php"
                + "|(?:require|include)(?:_once)?\\b.*wp-(?:config-ddev|settings)\\.php)").matcher(content);
        final PhpCode code = new PhpCode(content);
        if (code.find(anchor)) {
            final String before = content.substring(0, anchor.start());
            return before + (before.isEmpty() || before.endsWith("\n") ? "" : newline)
                    + definition + newline + content.substring(anchor.start());
        }

        final Matcher close = Pattern.compile("?>", Pattern.LITERAL).matcher(content);
        final int insertionPoint = code.find(close) ? close.start() : content.length();
        final String separator = insertionPoint > 0 && !content.substring(0, insertionPoint).endsWith(newline) ? newline : "";
        return content.substring(0, insertionPoint) + separator + definition + newline + content.substring(insertionPoint);
    }
}
