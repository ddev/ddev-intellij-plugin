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
import org.jdom.Element;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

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

        PhpInterpreter interpreter = indexEntry == null ? null : interpretersManager.findInterpreterById(indexEntry.id());
        if (indexEntry != null && interpreter != null && indexEntry.hashEquals(hash) && isDdevCredentials(interpreter)) {
            LOG.debug(String.format("PHP interpreter configuration %s is up to date", name));
            this.refreshSelection(interpretersManager, interpreter, name);
            return;
        }

        LOG.debug(String.format("Updating PHP interpreter configuration %s", name));
        if (interpreter == null || !canManage(interpreter)) {
            interpreter = findLegacyInterpreter(interpretersManager);
        }

        final String previousName = interpreter != null ? interpreter.getName() : null;
        final boolean isFirstTimeSetup = indexEntry == null && previousName == null;

        if (interpreter == null) {
            interpreter = new PhpInterpreter();
            interpreter.setIsProjectLevel(true);
            List<PhpInterpreter> interpreters = interpretersManager.getInterpreters();
            interpreters.add(interpreter);
            interpretersManager.setInterpreters(interpreters);
        }

        this.updateInterpreter(interpreter, interpreterConfig, displayName(interpretersManager, interpreter, name));
        this.loadPhpInfo(interpreter);
        this.setDefaultIfNeeded(interpreter, previousName, isFirstTimeSetup);
        this.updateComposerInterpreterIfNeeded(interpreter, previousName, isFirstTimeSetup);
        this.updateRemoteMapping(interpreter);

        managedConfigurationIndex.set(interpreter.getId(), DdevInterpreterConfig.class, hash);
        DdevNotifier.getInstance(project).notifyPhpInterpreterUpdated(interpreterConfig.phpVersion());
    }

    private void refreshSelection(PhpInterpretersManagerImpl manager, PhpInterpreter interpreter, String projectName) {
        final String current = interpreter.getName();
        final String unique = displayName(manager, interpreter, current.isBlank() ? projectName : current);
        final boolean renamed = !unique.equals(current);
        if (renamed) {
            interpreter.setName(unique);
            this.loadPhpInfo(interpreter);
        }
        final String previousName = renamed ? current : null;
        this.setDefaultIfNeeded(interpreter, previousName, false);
        this.updateComposerInterpreterIfNeeded(interpreter, previousName, false);
    }

    private static @Nullable PhpInterpreter findLegacyInterpreter(PhpInterpretersManagerImpl manager) {
        final PhpInterpreter legacy = manager.findInterpreter(LEGACY_INTERPRETER_NAME);
        return legacy != null && legacy.isProjectLevel() && canManage(legacy) ? legacy : null;
    }

    // Only repair an empty placeholder. A local executable can reuse either the name or the ID.
    private static boolean canManage(PhpInterpreter interpreter) {
        final String home = interpreter.getHomePath();
        return isDdevCredentials(interpreter)
                || (!(interpreter.getPhpSdkAdditionalData() instanceof PhpRemoteSdkAdditionalData) && (home == null || home.isBlank()));
    }

    // Both the project interpreter and Composer resolve by display name. Credentials must
    // retain the actual DDEV project name, even when a local or global interpreter has it.
    private static @NotNull String displayName(@NotNull PhpInterpretersManagerImpl manager,
                                                @NotNull PhpInterpreter managed, @NotNull String preferred) {
        final Set<String> occupied = new HashSet<>();
        for (PhpInterpreter other : manager.getInterpreters()) {
            if (!managed.getId().equals(other.getId())) {
                occupied.add(other.getName());
            }
        }
        if (!occupied.contains(preferred)) {
            return preferred;
        }
        final String base = preferred + " (DDEV)";
        String candidate = base;
        for (int suffix = 2; occupied.contains(candidate); suffix++) {
            candidate = base + " " + suffix;
        }
        return candidate;
    }

    private static boolean isDdevCredentials(@NotNull PhpInterpreter interpreter) {
        return interpreter.getPhpSdkAdditionalData() instanceof PhpRemoteSdkAdditionalData remoteData
                && remoteData.getRemoteConnectionType() instanceof DdevCredentialsType;
    }

    private void updateRemoteMapping(@NotNull PhpInterpreter interpreter) {
        final var pathMapping = new PathMappingSettings.PathMapping(project.getBasePath(), DdevPathMappingsProvider.CONTAINER_PROJECT_ROOT);
        final var mappings = new RemoteMappingsManager.Mappings();
        mappings.setServerId("php", interpreter.getId());
        mappings.setSettings(List.of(pathMapping));

        RemoteMappingsManager.getInstance(project).setForServer(mappings);
    }

    private void updateComposerInterpreterIfNeeded(
            @NotNull PhpInterpreter interpreter,
            @Nullable String previousName,
            boolean isFirstTimeSetup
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

        if (isLegacyDdevComposer(current)
                || isUnconfiguredComposer(current)
                || (isFirstTimeSetup && current instanceof ExecutableComposerExecution)) {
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

    private void updateInterpreter(@NotNull PhpInterpreter interpreter, @NotNull DdevInterpreterConfig interpreterConfig,
                                   @NotNull String displayName) {
        final DdevCredentialsHolder credentials = new DdevCredentialsHolder(interpreterConfig.name());
        final PhpRemoteSdkAdditionalData sdkData = this.buildSdkAdditionalData(interpreter, interpreterConfig, credentials);
        interpreter.setName(displayName);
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
        sdkData.setPathMappings(this.loadPathMappings(sdkData));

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

    private void setDefaultIfNeeded(
            final @NotNull PhpInterpreter interpreter,
            final @Nullable String previousName,
            final boolean isFirstTimeSetup
    ) {
        final var phpConfigurationFacade = PhpProjectConfigurationFacade.getInstance(this.project);
        final var phpConfiguration = phpConfigurationFacade.getProjectConfiguration();
        final String currentInterpreterName = phpConfiguration.getInterpreterName();

        if (isFirstTimeSetup
                || currentInterpreterName == null
                || currentInterpreterName.isBlank()
                || (previousName != null && previousName.equals(currentInterpreterName))) {
            phpConfiguration.setInterpreterName(interpreter.getName());
        }
    }
}
