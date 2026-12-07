package de.php_perfect.intellij.ddev.php.remote;

import com.intellij.icons.AllIcons;
import com.intellij.ide.scratch.ScratchFileService;
import com.intellij.ide.scratch.ScratchRootType;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.text.StringUtil;
import com.intellij.remote.RemoteSdkAdditionalData;
import com.intellij.remote.ext.PathMappingProviderEx;
import com.intellij.remote.ext.PathMappingType;
import com.intellij.util.PathMappingSettings;
import com.jetbrains.php.remote.interpreter.PhpRemoteSdkAdditionalData;
import de.php_perfect.intellij.ddev.DdevIntegrationBundle;
import de.php_perfect.intellij.ddev.remote.DdevCredentialsType;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

public final class DdevPhpPathMappingsProvider extends PathMappingProviderEx {
    private static final @NotNull PathMappingType DDEV_PHP_MAPPING_TYPE = new PathMappingType(
            AllIcons.Ide.Readonly,
            () -> DdevIntegrationBundle.message("remote.pathMappings.tooltip")
    );

    @Override
    public @NotNull PathMappingType getMappingType() {
        return DDEV_PHP_MAPPING_TYPE;
    }

    @Override
    public @NotNull String getProviderPresentableName(@NotNull RemoteSdkAdditionalData data) {
        return DdevCredentialsType.NAME;
    }

    @Override
    public boolean accepts(@Nullable RemoteSdkAdditionalData data) {
        return data instanceof PhpRemoteSdkAdditionalData
                && data.getRemoteConnectionType() instanceof DdevCredentialsType;
    }

    @Override
    public @NotNull PathMappingSettings getPathMappingSettings(@NotNull Project project, @NotNull RemoteSdkAdditionalData data) {
        final PathMappingSettings settings = new PathMappingSettings();
        if (data instanceof PhpRemoteSdkAdditionalData phpData) {
            final String scratchesPath = phpData.getScratchesPath();
            if (!StringUtil.isEmptyOrSpaces(scratchesPath)) {
                final String localScratches = ScratchFileService.getInstance().getRootPath(ScratchRootType.getInstance());
                settings.addMapping(localScratches, scratchesPath);
            }
        }
        return settings;
    }
}
