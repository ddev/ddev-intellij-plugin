package de.php_perfect.intellij.ddev.php;

import com.intellij.execution.configuration.EnvironmentVariablesData;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.text.StringUtil;
import com.intellij.remote.RemoteMappingsManager;
import com.intellij.util.PathMappingSettings;
import com.intellij.util.PathUtil;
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

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Pattern;

public final class PhpInterpreterProviderImpl implements PhpInterpreterProvider {
    private static final String LEGACY_INTERPRETER_NAME = "DDEV";
    private static final String DEFAULT_COMPOSER_PATH = "composer";
    private static final String DOCKER_COMPOSE_PREFIX = "docker-compose://";
    private static final String COMPOSE_PROJECT_NAME_ENV = "COMPOSE_PROJECT_NAME";
    private static final String LEGACY_COMPOSE_PROJECT_PREFIX = "ddev-";
    private static final Path LEGACY_COMPOSE_PATH = Path.of(".ddev", ".ddev-docker-compose-full.yaml");
    private static final Path PROJECT_DIR_COMPOSE_PATH = Path.of("$PROJECT_DIR$").resolve(LEGACY_COMPOSE_PATH);
    private static final Pattern LEGACY_PLACEHOLDER_NAME =
            Pattern.compile("^" + Pattern.quote(LEGACY_INTERPRETER_NAME) + "(?: \\(project level\\)(?: \\([1-9]\\d*\\))?)?$");
    private static final Pattern GENERATED_DDEV_SUFFIX = Pattern.compile(" \\(DDEV\\)(?: [2-9]\\d*| 1\\d+)?$");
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

        final PhpInterpreter indexed = indexEntry == null ? null : interpretersManager.findInterpreterById(indexEntry.id());
        if (indexEntry != null && indexed != null && indexEntry.hashEquals(hash) && isDdevCredentials(indexed)) {
            LOG.debug(String.format("PHP interpreter configuration %s is up to date", name));
            this.refreshSelection(interpretersManager, indexed, name);
            return;
        }

        LOG.debug(String.format("Updating PHP interpreter configuration %s", name));
        final ResolvedInterpreter resolved = this.resolveInterpreter(interpretersManager, indexed, name);
        PhpInterpreter interpreter = resolved.interpreter();

        final String previousName = shouldFollowSelection(interpretersManager, interpreter, indexed)
                ? interpreter.getName()
                : null;
        final boolean isFirstTimeSetup = indexEntry == null && interpreter == null && !resolved.ambiguous();

        final boolean isNew = interpreter == null;
        if (isNew) {
            interpreter = new PhpInterpreter();
            interpreter.setIsProjectLevel(true);
        }

        this.updateInterpreter(interpreter, interpreterConfig, displayName(interpretersManager, interpreter, name));
        if (isNew) {
            List<PhpInterpreter> interpreters = interpretersManager.getInterpreters();
            interpreters.add(interpreter);
            interpretersManager.setInterpreters(interpreters);
        }

        this.loadPhpInfo(interpreter);
        this.setDefaultIfNeeded(interpreter, previousName, isFirstTimeSetup, true);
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
        this.setDefaultIfNeeded(interpreter, previousName, false, false);
        this.updateComposerInterpreterIfNeeded(interpreter, previousName, false);
    }

    private record ResolvedInterpreter(@Nullable PhpInterpreter interpreter, boolean ambiguous) {
    }

    private ResolvedInterpreter resolveInterpreter(
            PhpInterpretersManagerImpl manager,
            @Nullable PhpInterpreter indexed,
            String projectName
    ) {
        if (indexed != null && this.canManageIndexed(indexed)) {
            return new ResolvedInterpreter(indexed, false);
        }

        final List<PhpInterpreter> interpreters = manager.getInterpreters();

        final ResolvedInterpreter nativeMatch = findUniqueMatch(
                interpreters,
                candidate -> candidate.isProjectLevel() && matchesDdevCredentials(candidate, projectName)
        );
        if (nativeMatch.interpreter() != null || nativeMatch.ambiguous()) {
            return nativeMatch;
        }

        final ResolvedInterpreter composeMatch = findUniqueMatch(
                interpreters,
                candidate -> this.isLegacyDdevDockerCompose(candidate, projectName)
        );
        if (composeMatch.interpreter() != null || composeMatch.ambiguous()) {
            return composeMatch;
        }

        return findUniqueMatch(
                interpreters,
                candidate -> candidate.isProjectLevel()
                        && LEGACY_PLACEHOLDER_NAME.matcher(candidate.getName()).matches()
                        && isEmptyPlaceholder(candidate)
        );
    }

    private static ResolvedInterpreter findUniqueMatch(
            List<PhpInterpreter> interpreters,
            Predicate<PhpInterpreter> predicate
    ) {
        PhpInterpreter match = null;
        for (PhpInterpreter candidate : interpreters) {
            if (!predicate.test(candidate)) {
                continue;
            }
            if (match != null) {
                return new ResolvedInterpreter(null, true);
            }
            match = candidate;
        }
        return new ResolvedInterpreter(match, false);
    }

    private boolean canManageIndexed(PhpInterpreter interpreter) {
        return isDdevCredentials(interpreter)
                || this.isLegacyDdevDockerCompose(interpreter, null)
                || isEmptyPlaceholder(interpreter);
    }

    // Only repair an empty placeholder. A local executable can reuse either the name or the ID.
    private static boolean isEmptyPlaceholder(PhpInterpreter interpreter) {
        return !(interpreter.getPhpSdkAdditionalData() instanceof PhpRemoteSdkAdditionalData)
                && StringUtil.isEmptyOrSpaces(interpreter.getHomePath());
    }

    private static boolean matchesDdevCredentials(PhpInterpreter interpreter, String projectName) {
        return interpreter.getPhpSdkAdditionalData() instanceof PhpRemoteSdkAdditionalData remoteData
                && remoteData.getRemoteConnectionType() instanceof DdevCredentialsType
                && new DdevCredentialsHolder(projectName).equals(remoteData.connectionCredentials().getCredentials());
    }

    private boolean isLegacyDdevDockerCompose(PhpInterpreter interpreter, @Nullable String expectedProjectName) {
        if (!interpreter.isProjectLevel()) {
            return false;
        }
        if (!(interpreter.getPhpSdkAdditionalData() instanceof PhpRemoteSdkAdditionalData remoteData)) {
            return false;
        }
        final String sdkId = remoteData.getSdkId();
        if (sdkId == null || !sdkId.startsWith(DOCKER_COMPOSE_PREFIX)) {
            return false;
        }

        final Element saved = new Element("remote_data");
        remoteData.connectionCredentials().save(saved);
        if (!DdevCredentialsHolder.DEFAULT_SERVICE.equals(saved.getAttributeValue("DOCKER_COMPOSE_SERVICE_NAME"))) {
            return false;
        }

        final List<String> composePaths = extractComposeFilePaths(saved);
        return composePaths.size() == 1
                && this.matchesLegacyComposePath(composePaths.get(0), expectedProjectName != null)
                && matchesLegacyComposeProjectName(saved, expectedProjectName);
    }

    private static boolean matchesLegacyComposeProjectName(Element saved, @Nullable String expectedProjectName) {
        final String composeProjectName = EnvironmentVariablesData.readExternal(saved)
                .getEnvs()
                .get(COMPOSE_PROJECT_NAME_ENV);
        if (StringUtil.isEmptyOrSpaces(composeProjectName)) {
            return true;
        }
        final String trimmed = composeProjectName.trim();
        if (expectedProjectName == null) {
            return StringUtil.startsWithIgnoreCase(trimmed, LEGACY_COMPOSE_PROJECT_PREFIX)
                    && trimmed.length() > LEGACY_COMPOSE_PROJECT_PREFIX.length();
        }
        final String legacyRaw = LEGACY_COMPOSE_PROJECT_PREFIX + expectedProjectName;
        final String legacyNormalized = LEGACY_COMPOSE_PROJECT_PREFIX + expectedProjectName.replace(".", "");
        return legacyRaw.equalsIgnoreCase(trimmed) || legacyNormalized.equalsIgnoreCase(trimmed);
    }

    private static boolean shouldFollowSelection(
            PhpInterpretersManagerImpl manager,
            @Nullable PhpInterpreter interpreter,
            @Nullable PhpInterpreter indexed
    ) {
        if (interpreter == null) {
            return false;
        }
        final boolean isIndexedRemote = interpreter == indexed && !isEmptyPlaceholder(interpreter);
        return isIndexedRemote || resolvesTo(manager, interpreter);
    }

    private static boolean resolvesTo(PhpInterpretersManagerImpl manager, @NotNull PhpInterpreter interpreter) {
        final PhpInterpreter resolvedByName = manager.findInterpreter(interpreter.getName());
        return resolvedByName != null && interpreter.getId().equals(resolvedByName.getId());
    }

    private static List<String> extractComposeFilePaths(Element saved) {
        final List<String> paths = new ArrayList<>();
        final Element pathsElement = saved.getChild("dockerComposeConfigurationPaths");
        if (pathsElement != null) {
            for (Element item : pathsElement.getChildren("item")) {
                final String value = item.getAttributeValue("value");
                if (!StringUtil.isEmptyOrSpaces(value)) {
                    paths.add(value);
                }
            }
        }
        if (paths.isEmpty()) {
            final String singlePath = saved.getAttributeValue("DOCKER_COMPOSE_FILE_PATH");
            if (!StringUtil.isEmptyOrSpaces(singlePath)) {
                paths.add(singlePath);
            }
        }
        return paths;
    }

    private boolean matchesLegacyComposePath(String rawPath, boolean requireProjectOwnership) {
        final Path normalized = tryNormalizePath(rawPath);
        if (normalized == null || !normalized.endsWith(LEGACY_COMPOSE_PATH)) {
            return false;
        }
        if (!requireProjectOwnership) {
            return true;
        }
        if (normalized.equals(LEGACY_COMPOSE_PATH) || normalized.equals(PROJECT_DIR_COMPOSE_PATH)) {
            return true;
        }
        if (!normalized.isAbsolute()) {
            return false;
        }
        final String basePath = this.project.getBasePath();
        if (StringUtil.isEmptyOrSpaces(basePath)) {
            return false;
        }
        final Path normalizedBase = tryNormalizePath(basePath);
        if (normalizedBase == null) {
            return false;
        }
        final Path expected = normalizedBase.resolve(LEGACY_COMPOSE_PATH);
        if (expected.equals(normalized) || isSameFile(expected, normalized)) {
            return true;
        }
        final Path composeDir = normalized.getParent();
        final Path composeRoot = composeDir != null ? composeDir.getParent() : null;
        return composeRoot != null && isSameFile(normalizedBase, composeRoot);
    }

    private static boolean isSameFile(Path first, Path second) {
        try {
            return Files.isSameFile(first, second);
        } catch (IOException | SecurityException e) {
            return false;
        }
    }

    private static @Nullable Path tryNormalizePath(String rawPath) {
        try {
            return Path.of(PathUtil.toSystemIndependentName(rawPath.trim())).normalize();
        } catch (InvalidPathException e) {
            return null;
        }
    }

    // Both the project interpreter and Composer resolve by display name. Credentials must
    // retain the actual DDEV project name, even when a local or global interpreter has it.
    private static String displayName(PhpInterpretersManagerImpl manager, PhpInterpreter managed, String preferred) {
        final Set<String> occupied = new HashSet<>();
        for (PhpInterpreter other : manager.getInterpreters()) {
            if (!managed.getId().equals(other.getId())) {
                occupied.add(other.getName());
            }
        }
        if (!occupied.contains(preferred)) {
            return preferred;
        }
        final String stripped = GENERATED_DDEV_SUFFIX.matcher(preferred).replaceFirst("");
        final String root = stripped.isBlank() ? preferred : stripped;
        final String base = root + " (DDEV)";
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
            final boolean isFirstTimeSetup,
            final boolean replaceNullSelection
    ) {
        final var phpConfigurationFacade = PhpProjectConfigurationFacade.getInstance(this.project);
        final var phpConfiguration = phpConfigurationFacade.getProjectConfiguration();
        final String currentInterpreterName = phpConfiguration.getInterpreterName();

        final boolean isNullAndReplaceable = replaceNullSelection && currentInterpreterName == null;
        final boolean isBlankNonNull = currentInterpreterName != null && currentInterpreterName.isBlank();
        final boolean matchesPrevious = previousName != null && previousName.equals(currentInterpreterName);

        if (isFirstTimeSetup || isNullAndReplaceable || isBlankNonNull || matchesPrevious) {
            phpConfiguration.setInterpreterName(interpreter.getName());
        }
    }
}
