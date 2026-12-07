package de.php_perfect.intellij.ddev.php.remote;

import com.intellij.execution.ExecutionException;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.text.StringUtil;
import com.intellij.openapi.vfs.VirtualFile;
import com.jetbrains.php.config.interpreters.PhpSdkHelpersManager;
import com.jetbrains.php.remote.PhpRemoteTransfer;
import com.jetbrains.php.remote.interpreter.PhpRemoteSdkAdditionalData;
import de.php_perfect.intellij.ddev.remote.DdevContainerExecutor;
import de.php_perfect.intellij.ddev.remote.DdevCredentialsHolder;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.JComponent;
import java.io.IOException;
import java.nio.file.Path;

public final class DdevPhpSdkHelpersManager extends PhpSdkHelpersManager {
    public static final @NotNull String DEFAULT_HELPERS_DIR = "/tmp/.phpstorm_helpers";

    private final @NotNull PhpRemoteSdkAdditionalData sdkData;

    public DdevPhpSdkHelpersManager(@NotNull PhpRemoteSdkAdditionalData sdkData) {
        this.sdkData = sdkData;
    }

    @Override
    protected @NotNull String getHelperScript(@NotNull String scriptName, @Nullable Class<?> helperClass) {
        return resolveHelpersDir(this.sdkData) + "/" + scriptName;
    }

    @Override
    public void update(@NotNull Project project, @Nullable JComponent component) throws ExecutionException {
        final String service = DdevPhpRemoteProcessManager.resolveServiceName(this.sdkData);
        final String remoteHelpersDir = resolveHelpersDir(this.sdkData);
        try {
            final VirtualFile helpersRoot = PhpRemoteTransfer.getHelpersRoot();
            if (helpersRoot == null) {
                throw new ExecutionException("PhpStorm helpers root directory could not be located");
            }
            DdevContainerExecutor.getInstance(project).uploadDirectory(
                    service,
                    Path.of(helpersRoot.getPath()),
                    remoteHelpersDir,
                    "phpstorm-helpers:" + helpersRoot.getPath()
            );
        } catch (IOException e) {
            throw new ExecutionException("Failed to upload PhpStorm helpers to DDEV container: " + e.getMessage(), e);
        }
    }

    static @NotNull String resolveHelpersDir(@NotNull PhpRemoteSdkAdditionalData sdkData) {
        final String configured = sdkData.getHelpersPath();
        return StringUtil.isEmptyOrSpaces(configured) ? DEFAULT_HELPERS_DIR : configured;
    }
}
