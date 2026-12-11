package de.php_perfect.intellij.ddev.php;

import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.project.Project;
import com.intellij.remote.RemoteMappingsManager;
import com.intellij.util.PathMappingSettings;
import com.jetbrains.php.composer.ComposerDataService;
import com.jetbrains.php.composer.execution.ComposerExecution;
import com.jetbrains.php.composer.execution.UnknownComposerExecution;
import com.jetbrains.php.composer.execution.executable.ExecutableComposerExecution;
import com.jetbrains.php.config.PhpProjectConfigurationFacade;
import com.jetbrains.php.config.interpreters.PhpInterpreter;
import com.jetbrains.php.config.interpreters.PhpInterpretersManagerImpl;
import com.jetbrains.php.config.interpreters.PhpInterpretersPhpInfoCacheImpl;
import com.jetbrains.php.config.phpInfo.PhpInfo;
import com.jetbrains.php.config.phpInfo.PhpInfoUtil;
import com.jetbrains.php.remote.composer.ComposerRemoteInterpreterExecution;
import com.jetbrains.php.remote.interpreter.PhpRemoteSdkAdditionalData;
import com.jetbrains.php.run.remote.PhpRemoteInterpreterManager;
import de.php_perfect.intellij.ddev.index.IndexEntry;
import de.php_perfect.intellij.ddev.index.ManagedConfigurationIndex;
import de.php_perfect.intellij.ddev.notification.DdevNotifier;
import de.php_perfect.intellij.ddev.php.remote.DdevPhpSdkHelpersManager;
import de.php_perfect.intellij.ddev.remote.DdevCredentialsHolder;
import de.php_perfect.intellij.ddev.remote.DdevCredentialsType;
import de.php_perfect.intellij.ddev.remote.DdevPathMappingsProvider;
import de.php_perfect.intellij.ddev.util.DdevProjectRoot;
import org.jdom.Element;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;

public final class PhpInterpreterProviderImpl implements PhpInterpreterProvider {
    private static final String LEGACY_INTERPRETER_NAME = "DDEV";
    private static final String DEFAULT_COMPOSER_PATH = "composer";
    private static final @NotNull Logger LOG = Logger.getInstance(PhpInterpreterProviderImpl.class);
    private final @NotNull Project project;

    public PhpInterpreterProviderImpl(final @NotNull Project project) {
        this.project = project;
    }

    public void registerInterpreter(final @NotNull DdevInterpreterConfig interpreterConfig) {
        final int hash = interpreterConfig.hashCode();
        final String name = interpreterConfig.name();
        final PhpInterpretersManagerImpl interpretersManager = PhpInterpretersManagerImpl.getInstance(this.project);
        final ManagedConfigurationIndex managedConfigurationIndex = ManagedConfigurationIndex.getInstance(this.project);
        final IndexEntry indexEntry = managedConfigurationIndex.get(DdevInterpreterConfig.class);

        PhpInterpreter interpreter = null;
        if (indexEntry != null
                && (interpreter = interpretersManager.findInterpreterById(indexEntry.id())) != null
                && indexEntry.hashEquals(hash)
                && isDdevCredentials(interpreter)) {
            LOG.debug(String.format("PHP interpreter configuration %s is up to date", name));
            // The indexed name/version is unchanged when an enclosing DDEV root moves.
            this.updateRemoteMapping(interpreter);
            this.updateComposerInterpreterIfNeeded(interpreter, null);
            return;
        }

        LOG.debug(String.format("Updating PHP interpreter configuration %s", name));

        if (interpreter == null) {
            interpreter = interpretersManager.findInterpreter(LEGACY_INTERPRETER_NAME);
        }

        final String previousName = interpreter != null ? interpreter.getName() : null;

        if (interpreter == null) {
            interpreter = new PhpInterpreter();
            interpreter.setIsProjectLevel(true);
            List<PhpInterpreter> interpreters = interpretersManager.getInterpreters();
            interpreters.add(interpreter);
            interpretersManager.setInterpreters(interpreters);
        }

        this.updateInterpreter(interpreter, interpreterConfig);
        this.loadPhpInfo(interpreter);
        this.setDefaultIfNotSet(interpreter, previousName);
        this.updateComposerInterpreterIfNeeded(interpreter, previousName);
        this.updateRemoteMapping(interpreter);

        managedConfigurationIndex.set(interpreter.getId(), DdevInterpreterConfig.class, hash);
        DdevNotifier.getInstance(project).notifyPhpInterpreterUpdated(interpreterConfig.phpVersion());
    }

    private static boolean isDdevCredentials(@NotNull PhpInterpreter interpreter) {
        return interpreter.getPhpSdkAdditionalData() instanceof PhpRemoteSdkAdditionalData remoteData
                && remoteData.getRemoteConnectionType() instanceof DdevCredentialsType;
    }

    private void updateRemoteMapping(@NotNull PhpInterpreter interpreter) {
        final String root = DdevProjectRoot.of(this.project);
        if (root == null) {
            return;
        }
        if (interpreter.getPhpSdkAdditionalData() instanceof PhpRemoteSdkAdditionalData sdk) {
            final var updated = DdevPathMappingsProvider.withProjectRoot(root, sdk.getPathMappings());
            if (!updated.equals(sdk.getPathMappings())) {
                sdk.setPathMappings(updated);
            }
        }

        // PhpStorm uses both stores. An up-to-date server entry does not imply a current SDK.
        final var manager = RemoteMappingsManager.getInstance(this.project);
        final var current = manager.getForServer("php", interpreter.getId());
        final var settings = DdevPathMappingsProvider.withProjectRoot(root,
                current == null ? null : new PathMappingSettings(current.getSettings()));
        if (current != null && settings.getPathMappings().equals(current.getSettings())) {
            return;
        }
        final var mappings = new RemoteMappingsManager.Mappings();
        mappings.setServerId("php", interpreter.getId());
        mappings.setSettings(settings.getPathMappings());
        manager.setForServer(mappings);
    }

    private void updateComposerInterpreterIfNeeded(
            @NotNull PhpInterpreter interpreter,
            @Nullable String previousName
    ) {
        final ComposerDataService composerSettings = ComposerDataService.getInstance(this.project);
        final ComposerExecution current = composerSettings.getComposerExecution();

        if (current instanceof ComposerRemoteInterpreterExecution remoteExecution) {
            final String currentInterpreterName = remoteExecution.getInterpreterName();
            if (interpreter.getName().equals(currentInterpreterName)) {
                return;
            }
            final boolean matchesPrevious = previousName != null && previousName.equals(currentInterpreterName);
            final boolean isBrokenOrBlank = currentInterpreterName == null
                    || currentInterpreterName.isBlank()
                    || PhpInterpretersManagerImpl.getInstance(this.project).findInterpreter(currentInterpreterName) == null;
            if (matchesPrevious || isBrokenOrBlank) {
                final String composerPath = remoteExecution.getComposerPath();
                final String effectivePath = (composerPath != null && !composerPath.isBlank()) ? composerPath : DEFAULT_COMPOSER_PATH;
                composerSettings.setComposerExecution(new ComposerRemoteInterpreterExecution(interpreter.getName(), effectivePath));
            }
            return;
        }

        if (isLegacyDdevComposer(current) || isUnconfiguredComposer(current)) {
            composerSettings.setComposerExecution(new ComposerRemoteInterpreterExecution(interpreter.getName(), DEFAULT_COMPOSER_PATH));
        }
    }

    private static boolean isLegacyDdevComposer(@NotNull ComposerExecution execution) {
        if (execution instanceof UnknownComposerExecution unknown) {
            final Element saved = unknown.save();
            return "ddev".equals(saved.getName()) || saved.getChild("ddev") != null;
        }
        return false;
    }

    private static boolean isUnconfiguredComposer(@NotNull ComposerExecution execution) {
        return execution instanceof ExecutableComposerExecution exec
                && exec.getExecutablePath().isBlank();
    }

    private void updateInterpreter(@NotNull PhpInterpreter interpreter, @NotNull DdevInterpreterConfig interpreterConfig) {
        final DdevCredentialsHolder credentials = new DdevCredentialsHolder(interpreterConfig.name());
        final PhpRemoteSdkAdditionalData sdkData = this.buildSdkAdditionalData(interpreter, interpreterConfig, credentials);
        interpreter.setName(interpreterConfig.name());
        interpreter.setPhpSdkAdditionalData(sdkData);
        interpreter.setHomePath(sdkData.getSdkId());
    }

    private @NotNull PhpRemoteSdkAdditionalData buildSdkAdditionalData(
            @NotNull PhpInterpreter interpreter,
            @NotNull DdevInterpreterConfig interpreterConfig,
            @NotNull DdevCredentialsHolder credentials
    ) {
        final PhpRemoteSdkAdditionalData sdkData = new PhpRemoteSdkAdditionalData(interpreterConfig.phpVersion());
        sdkData.setInterpreterId(interpreter.getId());
        sdkData.setHelpersPath(DdevPhpSdkHelpersManager.DEFAULT_HELPERS_DIR);
        sdkData.setCredentials(DdevCredentialsType.getInstance().getCredentialsKey(), credentials);
        final PathMappingSettings existing = isDdevCredentials(interpreter)
                ? ((PhpRemoteSdkAdditionalData) interpreter.getPhpSdkAdditionalData()).getPathMappings() : null;
        sdkData.setPathMappings(DdevPathMappingsProvider.withProjectRoot(DdevProjectRoot.of(this.project),
                existing, this.loadPathMappings(sdkData)));

        return sdkData;
    }

    private PathMappingSettings loadPathMappings(PhpRemoteSdkAdditionalData sdkData) {
        final PhpRemoteInterpreterManager phpRemoteInterpreterManager = PhpRemoteInterpreterManager.getInstance();

        if (phpRemoteInterpreterManager != null) {
            return phpRemoteInterpreterManager.createPathMappings(this.project, sdkData);
        }

        return null;
    }

    private void loadPhpInfo(final PhpInterpreter interpreter) {
        final PhpInfo phpInfo = PhpInfoUtil.getPhpInfo(this.project, interpreter, null);
        PhpInterpretersPhpInfoCacheImpl.getInstance(this.project).setPhpInfo(interpreter.getName(), phpInfo);
    }

    private void setDefaultIfNotSet(final @NotNull PhpInterpreter interpreter, final @Nullable String previousName) {
        final var phpConfigurationFacade = PhpProjectConfigurationFacade.getInstance(this.project);
        final var phpConfiguration = phpConfigurationFacade.getProjectConfiguration();
        final String currentInterpreterName = phpConfiguration.getInterpreterName();

        if (currentInterpreterName == null || (previousName != null && previousName.equals(currentInterpreterName))) {
            phpConfiguration.setInterpreterName(interpreter.getName());
        }
    }
}
