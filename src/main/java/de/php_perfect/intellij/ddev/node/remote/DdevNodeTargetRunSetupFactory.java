package de.php_perfect.intellij.ddev.node.remote;

import com.intellij.execution.target.TargetEnvironmentType;
import com.intellij.javascript.nodejs.execution.NodeTargetRunOptions;
import com.intellij.javascript.nodejs.interpreter.NodeTargetRunSetup;
import com.intellij.openapi.project.Project;
import com.intellij.remote.CredentialsType;
import com.intellij.util.PathMappingSettings;
import com.jetbrains.nodejs.remote.NodeJSRemoteSdkAdditionalData;
import com.jetbrains.nodejs.remote.NodeRemoteTargetRunSetup;
import com.jetbrains.nodejs.remote.NodeRemoteTargetRunSetupFactory;
import de.php_perfect.intellij.ddev.remote.DdevCredentialsHolder;
import de.php_perfect.intellij.ddev.remote.DdevCredentialsType;
import de.php_perfect.intellij.ddev.remote.DdevPathMappingsProvider;
import de.php_perfect.intellij.ddev.remote.target.DdevTargetEnvironmentConfiguration;
import de.php_perfect.intellij.ddev.remote.target.DdevTargetEnvironmentRequest;
import de.php_perfect.intellij.ddev.remote.target.DdevTargetEnvironmentType;
import de.php_perfect.intellij.ddev.util.DdevProjectRoot;
import org.jetbrains.annotations.NotNull;

public final class DdevNodeTargetRunSetupFactory implements NodeRemoteTargetRunSetupFactory<DdevCredentialsHolder> {

    @Override
    public @NotNull CredentialsType<DdevCredentialsHolder> credentialType() {
        return DdevCredentialsType.getInstance();
    }

    @Override
    public @NotNull TargetEnvironmentType<?> getTargetEnvironmentType() {
        return TargetEnvironmentType.Companion.findInstance(DdevTargetEnvironmentType.class);
    }

    @Override
    public @NotNull NodeTargetRunSetup createTargetRunSetup(
            @NotNull Project project,
            @NotNull NodeJSRemoteSdkAdditionalData data,
            @NotNull NodeTargetRunOptions options,
            @NotNull DdevCredentialsHolder credentials
    ) {
        final DdevTargetEnvironmentConfiguration config = new DdevTargetEnvironmentConfiguration(
                credentials.getProjectName(),
                credentials.getServiceName()
        );
        final DdevTargetEnvironmentRequest request = new DdevTargetEnvironmentRequest(project, config);

        final PathMappingSettings pathMappings = new PathMappingSettings();
        final String basePath = DdevProjectRoot.of(project);
        if (basePath != null && !basePath.isBlank()) {
            pathMappings.addMapping(basePath, DdevPathMappingsProvider.CONTAINER_PROJECT_ROOT);
        }
        pathMappings.addAll(data.getPathMappings());

        return new NodeRemoteTargetRunSetup(options, data, request, pathMappings);
    }
}
