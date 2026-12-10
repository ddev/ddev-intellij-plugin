package de.php_perfect.intellij.ddev.php.remote;

import com.intellij.execution.ExecutionException;
import com.intellij.openapi.project.Project;
import com.jetbrains.php.config.interpreters.PhpSdkFileTransfer;
import com.jetbrains.php.remote.interpreter.PhpRemoteSdkAdditionalData;
import de.php_perfect.intellij.ddev.remote.DdevContainerExecutor;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public final class DdevPhpSdkFileTransfer extends PhpSdkFileTransfer {
    private static final @NotNull String REMOTE_TMP_ROOT = "/tmp/.phpstorm_ddev_tmp";
    private static final @NotNull String DEFAULT_TMP_DIR_PREFIX = "tmp";

    private final @NotNull PhpRemoteSdkAdditionalData sdkData;
    private @Nullable String remoteTempDir;

    public DdevPhpSdkFileTransfer(@NotNull PhpRemoteSdkAdditionalData sdkData) {
        this.sdkData = sdkData;
    }

    @Override
    public @NotNull String createFile(
            @NotNull Project project,
            @NotNull String path,
            @NotNull String content,
            @NotNull String tmpDirName,
            int timeout
    ) throws ExecutionException, IOException {
        final String normalizedPath = normalizeRelativePath(path);
        final String dirPrefix = sanitizeTmpDirName(tmpDirName);
        final String service = DdevPhpRemoteProcessManager.resolveServiceName(this.sdkData);
        final String tempDir = new StringBuilder(REMOTE_TMP_ROOT)
                .append('/')
                .append(dirPrefix)
                .append('-')
                .append(UUID.randomUUID())
                .toString();
        final String filePath = new StringBuilder(tempDir)
                .append('/')
                .append(normalizedPath)
                .toString();

        final DdevContainerExecutor executor = DdevContainerExecutor.getInstance(project);
        try {
            executor.uploadFile(service, content.getBytes(StandardCharsets.UTF_8), filePath);
        } catch (ExecutionException | IOException e) {
            this.remoteTempDir = null;
            try {
                executor.deleteRemotePath(service, tempDir);
            } catch (ExecutionException cleanupFailure) {
                e.addSuppressed(cleanupFailure);
            }
            throw e;
        }
        this.remoteTempDir = tempDir;
        return filePath;
    }

    @Override
    public void delete(@NotNull Project project, int timeout, boolean deleteDir) throws ExecutionException {
        final String dirToDelete = this.remoteTempDir;
        if (dirToDelete == null) {
            return;
        }
        this.remoteTempDir = null;

        final String service = DdevPhpRemoteProcessManager.resolveServiceName(this.sdkData);
        // Each createFile() allocates a dedicated UUID directory for this single file, so always
        // remove the whole temp directory even when callers (such as QualityToolAnnotator) pass deleteDir = false.
        DdevContainerExecutor.getInstance(project).deleteRemotePath(service, dirToDelete);
    }

    static @NotNull String normalizeRelativePath(@NotNull String path) throws IOException {
        final String unixPath = path.replace('\\', '/');
        if (isAbsolutePath(unixPath)) {
            throw new IOException("Path must be relative: " + path);
        }
        final String[] rawSegments = unixPath.split("/");
        final List<String> segments = new ArrayList<>();
        for (String segment : rawSegments) {
            if (segment.isEmpty() || ".".equals(segment)) {
                continue;
            }
            if ("..".equals(segment)) {
                throw new IOException("Relative path must not contain parent directory traversal: " + path);
            }
            segments.add(segment);
        }
        if (segments.isEmpty()) {
            throw new IOException("Relative path must not be empty");
        }
        return String.join("/", segments);
    }

    private static boolean isAbsolutePath(@NotNull String unixPath) {
        if (!unixPath.isEmpty() && unixPath.charAt(0) == '/') {
            return true;
        }
        return unixPath.length() >= 3
                && isAsciiLetter(unixPath.charAt(0))
                && unixPath.charAt(1) == ':'
                && unixPath.charAt(2) == '/';
    }

    private static boolean isAsciiLetter(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
    }

    static @NotNull String sanitizeTmpDirName(@NotNull String tmpDirName) {
        final StringBuilder sanitized = new StringBuilder(tmpDirName.length());
        for (int i = 0; i < tmpDirName.length(); i++) {
            final char c = tmpDirName.charAt(i);
            if (isAllowedTmpDirChar(c) || (c == '.' && !sanitized.isEmpty())) {
                sanitized.append(c);
            }
        }
        return sanitized.isEmpty() ? DEFAULT_TMP_DIR_PREFIX : sanitized.toString();
    }

    private static boolean isAllowedTmpDirChar(char c) {
        return isAsciiLetter(c)
                || (c >= '0' && c <= '9')
                || c == '_'
                || c == '-';
    }
}
