package de.php_perfect.intellij.ddev.run;

import com.intellij.execution.RunManager;
import com.intellij.execution.RunnerAndConfigurationSettings;
import com.intellij.execution.configurations.ConfigurationFactory;
import com.intellij.openapi.project.Project;
import de.php_perfect.intellij.ddev.settings.DdevSettingsState;
import de.php_perfect.intellij.ddev.state.State;
import org.jetbrains.annotations.NotNull;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Keeps IntelliJ Run Configurations synchronized with custom DDEV commands under
 * {@code .ddev/commands/<container>/}, while leaving user-created configurations untouched.
 */
public final class DdevRunConfigurationManagerImpl implements DdevRunConfigurationManager {
    static final String FOLDER_NAME = "DDEV";
    static final String NAME_PREFIX = "DDEV: ";

    private final @NotNull Project project;

    public DdevRunConfigurationManagerImpl(@NotNull Project project) {
        this.project = project;
    }

    @Override
    public void sync(@NotNull State state) {
        if (this.project.isDisposed() || !DdevSettingsState.getInstance(this.project).autoConfigureRunConfigurations) {
            return;
        }

        if (!state.isConfigured()) {
            return;
        }

        final String projectRoot = this.project.getBasePath();
        if (projectRoot == null || projectRoot.isBlank()) {
            return;
        }

        final Path rootPath = Path.of(projectRoot);
        final String projectType = DdevCustomCommands.readProjectType(rootPath);
        final List<DdevCustomCommand> discovered = DdevCustomCommands.discover(rootPath, projectType);
        this.syncRunManager(discovered);
    }

    private void syncRunManager(@NotNull List<DdevCustomCommand> discovered) {
        final RunManager runManager = RunManager.getInstance(this.project);
        final DdevCommandConfigurationType configurationType = DdevCommandConfigurationType.getInstance();
        final ConfigurationFactory factory = configurationType.getConfigurationFactories()[0];

        final Map<String, RunnerAndConfigurationSettings> managedByCommand = new HashMap<>();
        final Set<String> userCommands = new HashSet<>();

        for (final RunnerAndConfigurationSettings settings : runManager.getConfigurationSettingsList(configurationType)) {
            if (settings.getConfiguration() instanceof DdevCommandRunConfiguration config) {
                final String cmd = config.getCommand().trim();
                if (config.isManaged()) {
                    managedByCommand.put(cmd, settings);
                } else {
                    userCommands.add(cmd);
                }
            }
        }

        final Set<String> activeCommands = new HashSet<>();
        for (final DdevCustomCommand command : discovered) {
            activeCommands.add(command.name());
            final RunnerAndConfigurationSettings existing = managedByCommand.get(command.name());
            if (existing != null) {
                final DdevCommandRunConfiguration config = (DdevCommandRunConfiguration) existing.getConfiguration();
                config.setContainer(command.container());
            } else if (!userCommands.contains(command.name())) {
                createManagedConfiguration(runManager, factory, command);
            }
        }

        for (final Map.Entry<String, RunnerAndConfigurationSettings> entry : managedByCommand.entrySet()) {
            if (!activeCommands.contains(entry.getKey())) {
                runManager.removeConfiguration(entry.getValue());
            }
        }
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
        runManager.addConfiguration(created);
    }
}
