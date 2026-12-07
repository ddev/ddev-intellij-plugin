package de.php_perfect.intellij.ddev.php.remote;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.text.StringUtil;
import com.jetbrains.php.config.interpreters.PhpSdkFileTransfer;
import com.jetbrains.php.config.interpreters.PhpSdkHelpersManager;
import com.jetbrains.php.debug.PhpDebugErrorDetector;
import com.jetbrains.php.phpunit.coverage.PhpCoverageResultManager;
import com.jetbrains.php.remote.PhpRemoteProcessManager;
import com.jetbrains.php.remote.PhpRemoteProcessRunner;
import com.jetbrains.php.remote.interpreter.PhpRemoteSdkAdditionalData;
import de.php_perfect.intellij.ddev.remote.DdevCredentialsHolder;
import de.php_perfect.intellij.ddev.remote.DdevCredentialsType;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.Map;

public final class DdevPhpRemoteProcessManager extends PhpRemoteProcessManager {
    private static final @NotNull String DEFAULT_REMOTE_HOST = "host.docker.internal";

    @Override
    public boolean accepts(@NotNull PhpRemoteSdkAdditionalData sdkData) {
        return sdkData.getRemoteConnectionType() instanceof DdevCredentialsType;
    }

    @Override
    public @NotNull PhpRemoteProcessRunner getRemoteProcessRunner(@NotNull PhpRemoteSdkAdditionalData sdkData) {
        return DdevPhpRemoteProcessRunner.getInstance();
    }

    @Override
    public @NotNull PhpSdkHelpersManager getSdkHelpersManager(@NotNull PhpRemoteSdkAdditionalData sdkData) {
        return new DdevPhpSdkHelpersManager(sdkData);
    }

    @Override
    public @NotNull PhpCoverageResultManager getCoverageResultManager(@NotNull PhpRemoteSdkAdditionalData sdkData) {
        return new DdevPhpCoverageResultManager(sdkData);
    }

    @Override
    public @NotNull PhpSdkFileTransfer getSdkFileTransfer(@NotNull PhpRemoteSdkAdditionalData sdkData) {
        return new DdevPhpSdkFileTransfer(sdkData);
    }

    @Override
    public @Nullable PhpDebugErrorDetector newErrorDetector(@NotNull Project project, @NotNull PhpRemoteSdkAdditionalData sdkData) {
        return null;
    }

    @Override
    public @NotNull Map<String, String> getSdkProperties(@NotNull PhpRemoteSdkAdditionalData sdkData) {
        final Map<String, String> props = new LinkedHashMap<>();
        final DdevCredentialsHolder credentials = extractCredentials(sdkData);
        if (credentials != null) {
            props.put("ddev.project", credentials.getProjectName());
            props.put("ddev.service", credentials.getServiceName());
        }
        return props;
    }

    @Override
    public @NotNull String getRemoteHost(@NotNull Project project, @NotNull String host, @NotNull PhpRemoteSdkAdditionalData sdkData) {
        return DEFAULT_REMOTE_HOST;
    }

    static @Nullable DdevCredentialsHolder extractCredentials(@NotNull PhpRemoteSdkAdditionalData sdkData) {
        final Object raw = sdkData.connectionCredentials().getCredentials();
        if (raw instanceof DdevCredentialsHolder holder) {
            return holder;
        }
        return null;
    }

    static @NotNull String resolveServiceName(@NotNull PhpRemoteSdkAdditionalData sdkData) {
        final DdevCredentialsHolder holder = extractCredentials(sdkData);
        if (holder != null && !StringUtil.isEmptyOrSpaces(holder.getServiceName())) {
            return holder.getServiceName();
        }
        return DdevCredentialsHolder.DEFAULT_SERVICE;
    }
}
