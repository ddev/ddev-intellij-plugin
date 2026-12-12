package de.php_perfect.intellij.ddev.run;

import com.intellij.execution.RunManager;
import com.intellij.execution.RunManagerListener;
import com.intellij.execution.RunnerAndConfigurationSettings;
import com.intellij.execution.configurations.ConfigurationFactory;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.components.PersistentStateComponent;
import com.intellij.openapi.components.State;
import com.intellij.openapi.components.Storage;
import com.intellij.openapi.components.StoragePathMacros;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.io.FileUtil;
import com.intellij.openapi.vfs.VirtualFileManager;
import com.intellij.openapi.vfs.newvfs.BulkFileListener;
import com.intellij.openapi.vfs.newvfs.events.VFileEvent;
import com.intellij.openapi.vfs.newvfs.events.VFileMoveEvent;
import com.intellij.openapi.vfs.newvfs.events.VFilePropertyChangeEvent;
import com.intellij.util.concurrency.AppExecutorUtil;
import com.intellij.util.xmlb.XmlSerializerUtil;
import de.php_perfect.intellij.ddev.cmd.CommandFailedException;
import de.php_perfect.intellij.ddev.cmd.CommandHelp;
import de.php_perfect.intellij.ddev.settings.DdevSettingsState;
import de.php_perfect.intellij.ddev.state.DdevStateManager;
import de.php_perfect.intellij.ddev.util.DdevProjectRoot;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Keeps IntelliJ Run Configurations synchronized with custom DDEV commands under
 * {@code .ddev/commands/<container>/}, while leaving user-created, copied, deleted, and
 * retargeted configurations untouched.
 */
@State(
        name = "de.php_perfect.intellij.ddev.run.DdevRunConfigurationManager",
        storages = @Storage(StoragePathMacros.WORKSPACE_FILE)
)
public final class DdevRunConfigurationManagerImpl
        implements DdevRunConfigurationManager, PersistentStateComponent<DdevRunConfigurationManagerImpl.SyncState>, Disposable {
    private static final Logger LOG = Logger.getInstance(DdevRunConfigurationManagerImpl.class);
    static final String FOLDER_NAME = "DDEV";
    static final String NAME_PREFIX = "DDEV: ";

    public static final class SyncState {
        public @NotNull List<String> dismissedCommands = new ArrayList<>();
    }

    private final @NotNull Project project;
    private final @NotNull Object syncLock = new Object();
    // Leaf lock guarding syncState only; never held across RunManager calls.
    private final @NotNull Object stateLock = new Object();
    private final @NotNull SyncState syncState = new SyncState();
    private final @NotNull ThreadLocal<Boolean> removingManaged = ThreadLocal.withInitial(() -> Boolean.FALSE);

    private volatile @Nullable String watchedDirectory;
    private @Nullable ScheduledFuture<?> pendingScan;

    public DdevRunConfigurationManagerImpl(@NotNull Project project) {
        this.project = project;
        ApplicationManager.getApplication().getMessageBus().connect(this)
                .subscribe(VirtualFileManager.VFS_CHANGES, new BulkFileListener() {
                    @Override
                    public void after(@NotNull List<? extends VFileEvent> events) {
                        final String directory = watchedDirectory;
                        if (directory != null && events.stream().anyMatch(event -> affectsCommands(directory, event))) {
                            scheduleScan();
                        }
                    }
                });
        project.getMessageBus().connect(this).subscribe(RunManagerListener.TOPIC, new RunManagerListener() {
            @Override
            public void runConfigurationRemoved(@NotNull RunnerAndConfigurationSettings settings) {
                DdevRunConfigurationManagerImpl.this.onConfigurationRemoved(settings);
            }

            @Override
            public void runConfigurationChanged(@NotNull RunnerAndConfigurationSettings settings) {
                DdevRunConfigurationManagerImpl.this.onConfigurationChanged(settings);
            }
        });
    }

    @Override
    public @NotNull SyncState getState() {
        synchronized (this.stateLock) {
            final SyncState snapshot = new SyncState();
            snapshot.dismissedCommands = new ArrayList<>(this.syncState.dismissedCommands);
            return snapshot;
        }
    }

    @Override
    public void loadState(@NotNull SyncState state) {
        synchronized (this.stateLock) {
            XmlSerializerUtil.copyBean(state, this.syncState);
        }
    }

    private static boolean affectsCommands(String directory, VFileEvent event) {
        if (event instanceof VFileMoveEvent move) {
            return isCommandPath(directory, move.getOldPath()) || isCommandPath(directory, move.getNewPath());
        }
        if (event instanceof VFilePropertyChangeEvent change) {
            return isCommandPath(directory, change.getOldPath()) || isCommandPath(directory, change.getNewPath());
        }
        return isCommandPath(directory, event.getPath());
    }

    static boolean isCommandPath(String directory, String path) {
        final int slash = path.lastIndexOf('/');
        final boolean config = slash >= 0 && FileUtil.pathsEqual(directory, path.substring(0, slash))
                && path.startsWith("config.", slash + 1) && path.endsWith(".yaml");
        return FileUtil.pathsEqual(directory, path) || config
                || FileUtil.isAncestor(directory + "/commands", path, false);
    }

    // VFS events run inside a write action. Coalesce bursts and do the scan on a worker.
    private synchronized void scheduleScan() {
        if (this.pendingScan != null) {
            this.pendingScan.cancel(false);
        }
        this.pendingScan = AppExecutorUtil.getAppScheduledExecutorService().schedule(() -> {
            if (!this.project.isDisposed()) {
                this.sync(DdevStateManager.getInstance(this.project).getState());
            }
        }, 200, TimeUnit.MILLISECONDS);
    }

    @Override
    public synchronized void dispose() {
        this.watchedDirectory = null;
        if (this.pendingScan != null) {
            this.pendingScan.cancel(false);
        }
    }

    void resetDismissedCommands() {
        synchronized (this.stateLock) {
            this.syncState.dismissedCommands.clear();
        }
    }

    @Override
    @SuppressWarnings("deprecation")
    public void sync(@NotNull de.php_perfect.intellij.ddev.state.State state) {
        if (this.project.isDisposed() || !com.intellij.ide.impl.TrustedProjects.isTrusted(this.project) || !state.isConfigured()
                || !DdevSettingsState.getInstance(this.project).autoConfigureRunConfigurations) {
            this.watchedDirectory = null;
            return;
        }

        final String projectRoot = DdevProjectRoot.of(this.project);
        if (projectRoot == null || projectRoot.isBlank()) {
            this.watchedDirectory = null;
            return;
        }

        this.watchedDirectory = FileUtil.toSystemIndependentName(projectRoot) + "/.ddev";
        synchronized (this.syncLock) {
            this.scanAndSync(Path.of(projectRoot), state, state.getDdevBinary());
        }
    }

    private void scanAndSync(@NotNull Path rootPath, @NotNull de.php_perfect.intellij.ddev.state.State state,
                             @Nullable String binary) {
        final List<DdevCustomCommand> discovered;
        try {
            if (Files.notExists(rootPath.resolve(".ddev/commands"))) {
                discovered = List.of();
            } else if (binary == null || binary.isBlank()) {
                return;
            } else {
                final CommandHelp help = CommandHelp.load(binary, rootPath.toString());
                discovered = DdevCustomCommands.discover(rootPath, help);
            }
        } catch (IOException | CommandFailedException exception) {
            // Preserve existing managed configurations when scanning fails.
            LOG.warn("Could not scan DDEV custom commands under " + rootPath + "; keeping existing managed configurations", exception);
            return;
        }

        if (!this.project.isDisposed() && state.isConfigured() && java.util.Objects.equals(binary, state.getDdevBinary())
                && DdevSettingsState.getInstance(this.project).autoConfigureRunConfigurations
                && FileUtil.pathsEqual(this.watchedDirectory, FileUtil.toSystemIndependentName(rootPath.resolve(".ddev").toString()))) {
            this.syncRunManager(discovered);
        }
    }

    private void onConfigurationRemoved(@NotNull RunnerAndConfigurationSettings settings) {
        if (Boolean.TRUE.equals(this.removingManaged.get())) {
            return;
        }
        if (settings.getConfiguration() instanceof DdevCommandRunConfiguration config && config.isManaged()) {
            final String origin = originCommand(config);
            if (!origin.isEmpty() && settings.getName().equals(NAME_PREFIX + origin)) {
                this.markDismissed(origin);
            }
        }
    }

    private void onConfigurationChanged(@NotNull RunnerAndConfigurationSettings settings) {
        if (settings.getConfiguration() instanceof DdevCommandRunConfiguration config && config.isManaged()) {
            this.detachIfRetargeted(config);
        }
    }

    private void syncRunManager(@NotNull List<DdevCustomCommand> discovered) {
        final RunManager runManager = RunManager.getInstance(this.project);
        final DdevCommandConfigurationType configurationType = DdevCommandConfigurationType.getInstance();
        final ConfigurationFactory factory = configurationType.getConfigurationFactories()[0];

        final Map<String, RunnerAndConfigurationSettings> managedByCommand = new HashMap<>();
        final Set<String> userCommands = new HashSet<>();
        this.classifyExistingConfigurations(runManager, configurationType, managedByCommand, userCommands);

        final Set<String> activeCommands = new HashSet<>();
        for (final DdevCustomCommand command : discovered) {
            activeCommands.add(command.name());
            final RunnerAndConfigurationSettings existing = managedByCommand.get(command.name());
            if (existing != null) {
                final DdevCommandRunConfiguration config = (DdevCommandRunConfiguration) existing.getConfiguration();
                config.setContainer(command.container());
            } else if (!userCommands.contains(command.name())
                    && !this.isDismissed(command.name())
                    && runManager.findConfigurationByName(NAME_PREFIX + command.name()) == null) {
                createManagedConfiguration(runManager, factory, command);
            }
        }

        this.removeStaleManagedConfigurations(runManager, managedByCommand, activeCommands);
        this.retainDismissed(activeCommands);
    }

    private void classifyExistingConfigurations(@NotNull RunManager runManager,
                                                @NotNull DdevCommandConfigurationType configurationType,
                                                @NotNull Map<String, RunnerAndConfigurationSettings> managedByCommand,
                                                @NotNull Set<String> userCommands) {
        for (final RunnerAndConfigurationSettings settings : runManager.getConfigurationSettingsList(configurationType)) {
            this.classifyConfiguration(settings, managedByCommand, userCommands);
        }
    }

    private void classifyConfiguration(@NotNull RunnerAndConfigurationSettings settings,
                                       @NotNull Map<String, RunnerAndConfigurationSettings> managedByCommand,
                                       @NotNull Set<String> userCommands) {
        if (!(settings.getConfiguration() instanceof DdevCommandRunConfiguration config)) {
            return;
        }
        final String currentCommand = DdevCustomCommands.trimSpaces(config.getCommand());
        if (!config.isManaged() || this.detachIfRetargeted(config)) {
            userCommands.add(currentCommand);
            return;
        }
        final String origin = originCommand(config);
        if (!settings.getName().equals(NAME_PREFIX + origin) || managedByCommand.containsKey(origin)) {
            // Copies or renamed configurations belong to the user.
            unmarkManaged(config);
            userCommands.add(currentCommand);
            return;
        }
        if (config.getManagedCommand().isEmpty()) {
            config.setManagedCommand(origin);
        }
        managedByCommand.put(origin, settings);
    }

    private void removeStaleManagedConfigurations(@NotNull RunManager runManager,
                                                  @NotNull Map<String, RunnerAndConfigurationSettings> managedByCommand,
                                                  @NotNull Set<String> activeCommands) {
        this.removingManaged.set(Boolean.TRUE);
        try {
            for (final Map.Entry<String, RunnerAndConfigurationSettings> entry : managedByCommand.entrySet()) {
                if (!activeCommands.contains(entry.getKey())) {
                    runManager.removeConfiguration(entry.getValue());
                }
            }
        } finally {
            this.removingManaged.remove();
        }
    }

    private boolean detachIfRetargeted(@NotNull DdevCommandRunConfiguration config) {
        final String origin = DdevCustomCommands.trimSpaces(config.getManagedCommand());
        final String current = DdevCustomCommands.trimSpaces(config.getCommand());
        if (!origin.isEmpty() && !origin.equals(current)) {
            unmarkManaged(config);
            this.markDismissed(origin);
            return true;
        }
        return false;
    }

    private boolean isDismissed(@NotNull String commandName) {
        synchronized (this.stateLock) {
            return this.syncState.dismissedCommands.contains(commandName);
        }
    }

    private void markDismissed(@NotNull String commandName) {
        synchronized (this.stateLock) {
            if (!this.syncState.dismissedCommands.contains(commandName)) {
                this.syncState.dismissedCommands.add(commandName);
            }
        }
    }

    private void retainDismissed(@NotNull Set<String> activeCommands) {
        synchronized (this.stateLock) {
            this.syncState.dismissedCommands.retainAll(activeCommands);
        }
    }

    private static @NotNull String originCommand(@NotNull DdevCommandRunConfiguration config) {
        final String origin = DdevCustomCommands.trimSpaces(config.getManagedCommand());
        return origin.isEmpty() ? DdevCustomCommands.trimSpaces(config.getCommand()) : origin;
    }

    private static void unmarkManaged(@NotNull DdevCommandRunConfiguration config) {
        config.setManaged(false);
        config.setManagedCommand("");
    }

    private static void createManagedConfiguration(@NotNull RunManager runManager,
                                                   @NotNull ConfigurationFactory factory,
                                                   @NotNull DdevCustomCommand command) {
        final RunnerAndConfigurationSettings created = runManager.createConfiguration(
                NAME_PREFIX + command.name(), factory);
        created.setFolderName(FOLDER_NAME);
        final DdevCommandRunConfiguration config = (DdevCommandRunConfiguration) created.getConfiguration();
        config.setCommand(command.name());
        config.setContainer(command.container());
        config.setManaged(true);
        config.setManagedCommand(command.name());
        runManager.addConfiguration(created);
    }
}
