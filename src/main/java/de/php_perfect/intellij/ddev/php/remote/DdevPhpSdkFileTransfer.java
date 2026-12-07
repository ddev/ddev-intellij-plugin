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
import java.util.UUID;

public final class DdevPhpSdkFileTransfer extends PhpSdkFileTransfer {
    private static final @NotNull String REMOTE_TMP_ROOT = "/tmp/.phpstorm_ddev_tmp";

    private final @NotNull PhpRemoteSdkAdditionalData sdkData;
    private @Nullable String remoteTempDir;

    public DdevPhpSdkFileTransfer(@NotNull PhpRemoteSdkAdditionalData sdkData) {
        this.sdkData = sdkData;
    }

    @Override
    public @NotNull String createFile(
            @NotNull Project project,
            @NotNull String name,
            @NotNull String extension,
            @NotNull String content,
            int timeout
    ) throws ExecutionException, IOException {
        final String service = DdevPhpRemoteProcessManager.resolveServiceName(this.sdkData);
        this.remoteTempDir = REMOTE_TMP_ROOT + "/" + UUID.randomUUID();
        final String suffix = extension.isEmpty() || extension.startsWith(".") ? extension : "." + extension;
        final String remotePath = this.remoteTempDir + "/" + name + suffix;

        DdevContainerExecutor.getInstance(project).uploadFile(service, content.getBytes(StandardCharsets.UTF_8), remotePath);
        return remotePath;
    }

    @Override
    public void delete(@NotNull Project project, int timeout, boolean throwIfFailed) throws ExecutionException {
        final String dirToDelete = this.remoteTempDir;
        if (dirToDelete == null) {
            return;
        }
        this.remoteTempDir = null;

        final String service = DdevPhpRemoteProcessManager.resolveServiceName(this.sdkData);
        try {
            DdevContainerExecutor.getInstance(project).deleteRemotePath(service, dirToDelete);
        } catch (ExecutionException e) {
            if (throwIfFailed) {
                throw e;
            }
        }
    }
}
