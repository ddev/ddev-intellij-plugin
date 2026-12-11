package de.php_perfect.intellij.ddev.remote;

import com.intellij.icons.AllIcons;
import com.intellij.openapi.project.Project;
import com.intellij.remote.RemoteSdkAdditionalData;
import com.intellij.remote.ext.PathMappingProviderEx;
import com.intellij.remote.ext.PathMappingType;
import com.intellij.util.PathMappingSettings;
import de.php_perfect.intellij.ddev.DdevIntegrationBundle;
import de.php_perfect.intellij.ddev.util.DdevProjectRoot;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

public final class DdevPathMappingsProvider extends PathMappingProviderEx {
    public static final @NotNull String CONTAINER_PROJECT_ROOT = "/var/www/html";

    private static final @NotNull PathMappingType DDEV_MAPPING_TYPE = new PathMappingType(
            AllIcons.Ide.Readonly,
            () -> DdevIntegrationBundle.message("remote.pathMappings.tooltip")
    );

    @Override
    public @NotNull PathMappingType getMappingType() {
        return DDEV_MAPPING_TYPE;
    }

    @Override
    public @NotNull String getProviderPresentableName(@NotNull RemoteSdkAdditionalData data) {
        return DdevCredentialsType.NAME;
    }

    @Override
    public boolean accepts(@Nullable RemoteSdkAdditionalData data) {
        return data != null && data.getRemoteConnectionType() instanceof DdevCredentialsType;
    }

    @Override
    public @NotNull PathMappingSettings getPathMappingSettings(@NotNull Project project, @NotNull RemoteSdkAdditionalData data) {
        return withProjectRoot(DdevProjectRoot.of(project));
    }

    /** Replace only DDEV's project mapping, retaining extra mounts in priority order. */
    public static @NotNull PathMappingSettings withProjectRoot(@Nullable String root, PathMappingSettings... sources) {
        final PathMappingSettings settings = new PathMappingSettings();
        final boolean hasRoot = root != null && !root.isBlank();
        if (hasRoot) {
            settings.addMapping(root, CONTAINER_PROJECT_ROOT);
        }
        for (PathMappingSettings source : sources) {
            if (source == null) {
                continue;
            }
            for (var mapping : source.getPathMappings()) {
                if (hasRoot && CONTAINER_PROJECT_ROOT.equals(mapping.getRemoteRoot())) {
                    continue;
                }
                if (!settings.getPathMappings().contains(mapping)) {
                    settings.add(mapping);
                }
            }
        }
        return settings;
    }
}
