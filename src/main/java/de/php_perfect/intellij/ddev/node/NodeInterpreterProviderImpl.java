package de.php_perfect.intellij.ddev.node;

import com.intellij.execution.ExecutionException;
import com.intellij.execution.process.ProcessOutput;
import com.intellij.javascript.nodejs.interpreter.NodeJsInterpreterManager;
import com.intellij.javascript.nodejs.interpreter.NodeJsInterpreterRef;
import com.intellij.javascript.nodejs.interpreter.local.NodeJsLocalInterpreterType;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.text.StringUtil;
import com.intellij.util.PathMappingSettings;
import com.jetbrains.nodejs.remote.NodeJSRemoteInterpreterManager;
import com.jetbrains.nodejs.remote.NodeJSRemoteSdkAdditionalData;
import com.jetbrains.nodejs.remote.NodeRemoteInterpreters;
import de.php_perfect.intellij.ddev.index.IndexEntry;
import de.php_perfect.intellij.ddev.index.ManagedConfigurationIndex;
import de.php_perfect.intellij.ddev.remote.DdevContainerExecutor;
import de.php_perfect.intellij.ddev.remote.DdevCredentialsHolder;
import de.php_perfect.intellij.ddev.remote.DdevCredentialsType;
import de.php_perfect.intellij.ddev.remote.DdevPathMappingsProvider;
import de.php_perfect.intellij.ddev.util.DdevProjectRoot;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;

public final class NodeInterpreterProviderImpl implements NodeInterpreterProvider {
    public static final @NotNull String NODEJS_HELPERS_PATH = ".webstorm_nodejs_helpers";
    private static final @NotNull Logger LOG = Logger.getInstance(NodeInterpreterProviderImpl.class);
    private final @NotNull Project project;

    public NodeInterpreterProviderImpl(final @NotNull Project project) {
        this.project = project;
    }

    @Override
    public void configureNodeInterpreter(final @NotNull NodeInterpreterConfig nodeInterpreterConfig) {
        final int hash = nodeInterpreterConfig.hashCode();
        final NodeRemoteInterpreters nodeRemoteInterpreters = NodeRemoteInterpreters.getInstance();
        final ManagedConfigurationIndex managedConfigurationIndex = ManagedConfigurationIndex.getInstance(this.project);
        final IndexEntry indexEntry = managedConfigurationIndex.get(NodeInterpreterConfig.class);

        final DdevCredentialsHolder credentials = new DdevCredentialsHolder(nodeInterpreterConfig.name());
        final NodeJSRemoteSdkAdditionalData newSdkData = this.buildNodeJSRemoteSdkAdditionalData(credentials, nodeInterpreterConfig.binaryPath());
        final String targetSdkId = newSdkData.getSdkId();

        final NodeJsInterpreterManager interpreterManager = NodeJsInterpreterManager.getInstance(this.project);
        final NodeJSRemoteSdkAdditionalData existingManaged = indexEntry != null
                ? findInterpreterById(nodeRemoteInterpreters, indexEntry.id())
                : null;
        if (existingManaged != null && existingManaged.getRemoteConnectionType() instanceof DdevCredentialsType) {
            newSdkData.setPathMappings(DdevPathMappingsProvider.withProjectRoot(DdevProjectRoot.of(this.project),
                    existingManaged.getPathMappings(), newSdkData.getPathMappings()));
        }
        if (indexEntry != null
                && existingManaged != null
                && indexEntry.hashEquals(hash)
                && targetSdkId.equals(existingManaged.getSdkId())
                && existingManaged.getRemoteConnectionType() instanceof DdevCredentialsType) {
            // A project may have acquired a new enclosing config without changing SDK identity.
            existingManaged.setPathMappings(newSdkData.getPathMappings());
            if (isUnsetOrBroken(interpreterManager)) {
                interpreterManager.setInterpreterRef(NodeJsInterpreterRef.create(targetSdkId));
            }
            LOG.debug(String.format("Node.js interpreter configuration %s is up to date", nodeInterpreterConfig.name()));
            return;
        }

        LOG.debug(String.format("Updating Node.js interpreter configuration %s", nodeInterpreterConfig.name()));

        if (existingManaged != null) {
            nodeRemoteInterpreters.delete(existingManaged.getSdkId());
        }
        final NodeJSRemoteSdkAdditionalData duplicateById = findInterpreterById(nodeRemoteInterpreters, targetSdkId);
        if (duplicateById != null) {
            nodeRemoteInterpreters.delete(duplicateById.getSdkId());
        }

        final String detectedVersion = this.detectNodeVersion(credentials.getServiceName(), nodeInterpreterConfig.binaryPath());
        if (detectedVersion != null) {
            newSdkData.setVersionString(detectedVersion);
        }

        nodeRemoteInterpreters.add(newSdkData);

        final NodeJsInterpreterRef currentRef = interpreterManager.getInterpreterRef();
        final String currentRefName = currentRef.getReferenceName();
        final boolean shouldSelect = indexEntry == null
                || isUnsetOrBroken(interpreterManager)
                || indexEntry.id().equals(currentRefName)
                || isLegacyDdevRef(currentRefName);
        if (shouldSelect) {
            interpreterManager.setInterpreterRef(NodeJsInterpreterRef.create(targetSdkId));
        }

        managedConfigurationIndex.set(targetSdkId, NodeInterpreterConfig.class, hash);
    }

    private static boolean isUnsetOrBroken(@NotNull NodeJsInterpreterManager interpreterManager) {
        final NodeJsInterpreterRef currentRef = interpreterManager.getInterpreterRef();
        final String currentRefName = currentRef.getReferenceName();
        return currentRefName.isEmpty()
                || "project".equals(currentRefName)
                || NodeJsLocalInterpreterType.isNodeFromPathRef(currentRef)
                || interpreterManager.getInterpreter() == null;
    }

    private @Nullable String detectNodeVersion(@NotNull String service, @NotNull String binaryPath) {
        try {
            final ProcessOutput output = DdevContainerExecutor.getInstance(this.project).executeAndCapture(
                    service,
                    DdevPathMappingsProvider.CONTAINER_PROJECT_ROOT,
                    Map.of(),
                    binaryPath,
                    List.of("-v")
            );
            if (output.getExitCode() == 0) {
                final String version = StringUtil.trimStart(output.getStdout().trim(), "v");
                if (!version.isEmpty()) {
                    return version;
                }
            }
        } catch (ExecutionException e) {
            LOG.debug("Could not detect Node.js version from DDEV container", e);
        }
        return null;
    }

    private static @Nullable NodeJSRemoteSdkAdditionalData findInterpreterById(
            @NotNull NodeRemoteInterpreters interpreters,
            @NotNull String sdkId
    ) {
        for (NodeJSRemoteSdkAdditionalData data : interpreters.getInterpreters()) {
            if (sdkId.equals(data.getSdkId())) {
                return data;
            }
        }
        return null;
    }

    private static boolean isLegacyDdevRef(@NotNull String currentRef) {
        return currentRef.contains(".ddev-docker-compose-full.yaml");
    }

    private @NotNull NodeJSRemoteSdkAdditionalData buildNodeJSRemoteSdkAdditionalData(
            @NotNull DdevCredentialsHolder credentials,
            @NotNull String binaryPath
    ) {
        final NodeJSRemoteSdkAdditionalData sdkData = new NodeJSRemoteSdkAdditionalData(binaryPath);
        sdkData.setCredentials(DdevCredentialsType.getInstance().getCredentialsKey(), credentials);
        sdkData.setHelpersPath(NODEJS_HELPERS_PATH);
        sdkData.setPathMappings(this.loadPathMappings(sdkData));

        return sdkData;
    }

    private @NotNull PathMappingSettings loadPathMappings(@NotNull NodeJSRemoteSdkAdditionalData sdkData) {
        final String root = DdevProjectRoot.of(this.project);
        final NodeJSRemoteInterpreterManager manager = NodeJSRemoteInterpreterManager.getInstance();
        try {
            return DdevPathMappingsProvider.withProjectRoot(root, manager.setupMappings(this.project, sdkData));
        } catch (ExecutionException ignored) {
            return DdevPathMappingsProvider.withProjectRoot(root);
        }
    }
}
