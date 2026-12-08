package de.php_perfect.intellij.ddev.remote;

import com.intellij.execution.ExecutionException;
import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.execution.process.ProcessOutput;
import com.intellij.openapi.project.Project;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

public interface DdevContainerExecutor {
    static @NotNull DdevContainerExecutor getInstance(@NotNull Project project) {
        return project.getService(DdevContainerExecutor.class);
    }

    /**
     * Ensures DDEV is configured and currently running for this project, returning the ddev binary path.
     * Throws {@link com.intellij.execution.CantRunException} with a user-facing message instead of auto-starting containers.
     */
    @NotNull String requireRunningDdevBinary() throws ExecutionException;

    /**
     * Translates a local host path under the project root to its container path under {@code /var/www/html}.
     * Returns {@code null} if {@code localPath} cannot be mapped.
     */
    @Nullable String translateToRemotePath(@Nullable String localPath);

    /**
     * Translates a container path under {@code /var/www/html} back to a local host path.
     * Returns {@code null} if {@code remotePath} is not under {@code /var/www/html} or the project has no base path.
     */
    @Nullable String translateToLocalPath(@Nullable String remotePath);

    /**
     * Builds a {@link GeneralCommandLine} that invokes {@code ddev exec} in raw, non-interactive mode.
     */
    @NotNull GeneralCommandLine createExecCommandLine(
            @NotNull String service,
            @Nullable String remoteWorkDir,
            @NotNull Map<String, String> environment,
            @NotNull String executable,
            @NotNull List<String> arguments
    ) throws ExecutionException;

    /**
     * Starts a process inside the running DDEV container via {@code ddev exec}.
     */
    @NotNull Process startExecProcess(
            @NotNull String service,
            @Nullable String remoteWorkDir,
            @NotNull Map<String, String> environment,
            @NotNull String executable,
            @NotNull List<String> arguments
    ) throws ExecutionException;

    /**
     * Opens a stdio-to-TCP tunnel to {@code 127.0.0.1:<targetPort>} inside the running container,
     * skipping DDEV exec hooks so raw TCP traffic is not corrupted.
     */
    @NotNull Process openTcpTunnel(@NotNull String service, int targetPort) throws ExecutionException;

    /**
     * Executes a command inside the running DDEV container and captures its output.
     */
    @NotNull ProcessOutput executeAndCapture(
            @NotNull String service,
            @Nullable String remoteWorkDir,
            @NotNull Map<String, String> environment,
            @NotNull String executable,
            @NotNull List<String> arguments
    ) throws ExecutionException;

    /**
     * Uploads a local directory into {@code remoteDir} inside the running container via tar-over-stdin.
     * Repeated uploads for the same {@code cacheKey} are skipped until the cache is cleared.
     */
    void uploadDirectory(@NotNull String service, @NotNull Path localDir, @NotNull String remoteDir, @Nullable String cacheKey) throws ExecutionException, IOException;

    /**
     * Uploads a single file's bytes to {@code remotePath} inside the running container.
     */
    void uploadFile(@NotNull String service, byte @NotNull [] content, @NotNull String remotePath) throws ExecutionException, IOException;

    /**
     * Downloads a single file's bytes from {@code remotePath} inside the running container.
     */
    byte @NotNull [] downloadFile(@NotNull String service, @NotNull String remotePath) throws ExecutionException, IOException;

    /**
     * Downloads a remote directory from {@code remoteDir} into {@code localDir} via tar-over-stdout.
     */
    void downloadDirectory(@NotNull String service, @NotNull String remoteDir, @NotNull Path localDir) throws ExecutionException, IOException;

    /**
     * Removes a file or directory inside the running container.
     */
    void deleteRemotePath(@NotNull String service, @NotNull String remotePath) throws ExecutionException;

    /**
     * Clears the in-memory cache of uploaded directories (e.g. when the DDEV container restarts).
     */
    void clearUploadCache();
}
