package de.php_perfect.intellij.ddev.cmd;

import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.execution.configurations.PtyCommandLine;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.extensions.ExtensionPointName;
import com.intellij.openapi.fileEditor.OpenFileDescriptor;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.io.FileUtil;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import de.php_perfect.intellij.ddev.DdevConfigArgumentProvider;
import de.php_perfect.intellij.ddev.DdevIntegrationBundle;
import de.php_perfect.intellij.ddev.cmd.wsl.WslAware;
import de.php_perfect.intellij.ddev.notification.DdevNotifier;
import de.php_perfect.intellij.ddev.settings.DdevSettingsState;
import de.php_perfect.intellij.ddev.state.DdevConfigLoader;
import de.php_perfect.intellij.ddev.state.DdevStateManager;
import de.php_perfect.intellij.ddev.state.State;
import de.php_perfect.intellij.ddev.util.DdevProjectRoot;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;

public final class DdevRunnerImpl implements DdevRunner {
    private static final Logger LOG = Logger.getInstance(DdevRunnerImpl.class);
    private static final ExtensionPointName<DdevConfigArgumentProvider> CONFIG_ARGUMENT_PROVIDER_EP = ExtensionPointName.create("de.php_perfect.intellij.ddev.ddevConfigArgumentProvider");
    private static final String CMD_SNAPSHOT = "snapshot";
    private static final String CMD_DELETE = "delete";
    private static final String CMD_RESTART = "restart";
    private static final String FLAG_YES = "--yes";
    private static final String FLAG_CLEANUP = "--cleanup";
    private static final String FLAG_OMIT_SNAPSHOT = "--omit-snapshot";

    @Override
    public void start(@NotNull Project project) {
        final String title = DdevIntegrationBundle.message("ddev.run.start");
        final Runner runner = Runner.getInstance(project);
        runner.run(this.createCommandLine("start", project), title, () -> this.updateDescription(project));
    }

    @Override
    public void restart(@NotNull Project project) {
        final String title = DdevIntegrationBundle.message("ddev.run.restart");
        final Runner runner = Runner.getInstance(project);
        runner.run(this.createCommandLine(CMD_RESTART, project), title, () -> this.updateDescription(project));
    }

    @Override
    public void stop(@NotNull Project project) {
        final String title = DdevIntegrationBundle.message("ddev.run.stop");
        final Runner runner = Runner.getInstance(project);
        final GeneralCommandLine commandLine = this.createCommandLine("stop", project);

        if (DdevSettingsState.getInstance(project).createSnapshotOnStop) {
            commandLine.addParameters("--snapshot");
        }

        runner.run(commandLine, title, () -> this.updateDescription(project));
    }

    @Override
    public void powerOff(@NotNull Project project) {
        final String title = DdevIntegrationBundle.message("ddev.run.powerOff");
        final Runner runner = Runner.getInstance(project);
        runner.run(this.createCommandLine("poweroff", project), title, () -> this.updateDescription(project));
    }

    @Override
    public void delete(@NotNull Project project, @NotNull String root) {
        // Without a local config DDEV would walk upward and could delete the parent.
        if (!java.nio.file.Files.isRegularFile(Path.of(root, ".ddev", "config.yaml"))) {
            com.intellij.openapi.ui.Messages.showErrorDialog(project,
                    DdevIntegrationBundle.message("deleteProject.targetChanged", root),
                    DdevIntegrationBundle.message("ddev.run.delete"));
            return;
        }
        final String title = DdevIntegrationBundle.message("ddev.run.delete");
        final Runner runner = Runner.getInstance(project);
        final GeneralCommandLine commandLine = this.createCommandLine(CMD_DELETE, project, root).withParameters(FLAG_YES);

        final DdevSettingsState settings = DdevSettingsState.getInstance(project);
        commandLine.addParameter(deleteSnapshotFlag(settings));

        final boolean deleteDdevFolder = settings.deleteDdevFolderOnDelete;
        final DdevProjectFiles.ConfigIdentity original = deleteDdevFolder ? configIdentity(root) : null;
        runner.runOnSuccess(commandLine, title, () -> ApplicationManager.getApplication().executeOnPooledThread(() -> {
            if (deleteDdevFolder) {
                this.deleteDdevFolder(project, root, original);
                if (!project.isDisposed()) {
                    DdevStateManager.getInstance(project).updateConfiguration();
                }
            } else if (!project.isDisposed()) {
                DdevStateManager.getInstance(project).updateDescription();
            }
        }));
    }

    @Override
    public void share(@NotNull Project project) {
        final String title = DdevIntegrationBundle.message("ddev.run.share");
        final Runner runner = Runner.getInstance(project);
        runner.run(this.createCommandLine("share", project), title);
    }

    @Override
    public void config(@NotNull Project project) {
        final String title = DdevIntegrationBundle.message("ddev.run.config");
        final Runner runner = Runner.getInstance(project);
        runner.run(this.buildConfigCommandLine(project), title, () -> {
            this.updateConfiguration(project);
            this.openConfig(project);
        });
    }

    @Override
    public void createSnapshot(@NotNull Project project) {
        this.createSnapshot(project, null);
    }

    @Override
    public void createSnapshot(@NotNull Project project, @Nullable String workingDirectory) {
        final String title = DdevIntegrationBundle.message("ddev.run.createSnapshot");
        final Runner runner = Runner.getInstance(project);
        runner.run(this.createCommandLine(CMD_SNAPSHOT, project, workingDirectory), title);
    }

    @Override
    public void restoreSnapshot(@NotNull Project project, @NotNull String snapshotName) {
        this.restoreSnapshot(project, null, snapshotName);
    }

    @Override
    public void restoreSnapshot(@NotNull Project project, @Nullable String workingDirectory, @NotNull String snapshotName) {
        if (snapshotName.isBlank()) {
            throw new IllegalArgumentException("A single snapshot operation requires a name");
        }
        final String title = DdevIntegrationBundle.message("ddev.run.restoreSnapshot");
        final Runner runner = Runner.getInstance(project);
        runner.run(this.createCommandLine(CMD_SNAPSHOT, project, workingDirectory).withParameters("restore", snapshotName),
                title, () -> this.runAfterTargetCommand(project, workingDirectory, null));
    }

    @Override
    public void deleteSnapshot(@NotNull Project project, @Nullable String workingDirectory, @NotNull String snapshotName) {
        if (snapshotName.isBlank()) {
            throw new IllegalArgumentException("A single snapshot operation requires a name");
        }
        final String title = DdevIntegrationBundle.message("ddev.run.deleteSnapshot");
        final Runner runner = Runner.getInstance(project);
        runner.run(this.createCommandLine(CMD_SNAPSHOT, project, workingDirectory)
                .withParameters(FLAG_CLEANUP, "--name", snapshotName, FLAG_YES), title);
    }

    @Override
    public void clearSnapshots(@NotNull Project project) {
        this.clearSnapshots(project, null, null);
    }

    @Override
    public void clearSnapshots(@NotNull Project project, @Nullable String workingDirectory, @Nullable Runnable afterCompletion) {
        final String title = DdevIntegrationBundle.message("ddev.run.clearSnapshots");
        final Runner runner = Runner.getInstance(project);
        runner.run(this.createCommandLine(CMD_SNAPSHOT, project, workingDirectory).withParameters(FLAG_CLEANUP, FLAG_YES),
                title, afterCompletion);
    }

    @Override
    public void importDatabase(@NotNull Project project, @NotNull String filePath) {
        final String workingDirectory = DdevProjectRoot.of(project);
        final Description description = DdevStateManager.getInstance(project).getState().getDescription();
        final String projectName = description != null ? description.getName() : null;
        final String projectType = description != null ? description.getType() : null;

        if (workingDirectory != null) {
            this.importDatabase(project, workingDirectory, filePath, projectName, projectType);
        }
    }

    @Override
    public void importDatabase(@NotNull Project project, @NotNull String workingDirectory,
                               @NotNull String filePath, @Nullable String projectName,
                               @Nullable String projectType) {
        final String title = DdevIntegrationBundle.message("ddev.run.importDatabase");
        final Runner runner = Runner.getInstance(project);
        runner.runOnSuccess(this.createCommandLine("import-db", project, workingDirectory)
                .withParameters("--file=" + WslAware.toCommandPath(filePath, workingDirectory)), title,
                () -> this.runAfterTargetCommand(project, workingDirectory, null));
    }

    @Override
    public void exportDatabase(@NotNull Project project, @NotNull String filePath) {
        this.exportDatabase(project, null, filePath);
    }

    @Override
    public void exportDatabase(@NotNull Project project, @Nullable String workingDirectory, @NotNull String filePath) {
        final String title = DdevIntegrationBundle.message("ddev.run.exportDatabase");
        final Runner runner = Runner.getInstance(project);
        final String effectiveWorkingDirectory = workingDirectory != null ? workingDirectory : DdevProjectRoot.of(project);
        runner.run(this.createCommandLine("export-db", project, workingDirectory).withParameters("--file="
                + WslAware.toCommandPath(filePath, effectiveWorkingDirectory)), title);
    }

    @Override
    public void runHostCommand(@NotNull Project project, @Nullable String workingDirectory, @NotNull String command) {
        Runner.getInstance(project).run(this.createCommandLine(command, project, workingDirectory),
                DdevIntegrationBundle.message("ddev.run.hostCommand", command));
    }

    @Override
    public void installAddOn(@NotNull Project project, @Nullable String workingDirectory, @NotNull String addOnName,
                             @Nullable Runnable afterCompletion) {
        final String title = DdevIntegrationBundle.message("ddev.run.installAddOn", addOnName);
        final Runner runner = Runner.getInstance(project);
        runner.runOnSuccess(this.createCommandLine("add-on", project, workingDirectory).withParameters("get", addOnName), title,
                () -> this.runAfterTargetCommand(project, workingDirectory, afterCompletion));
    }

    @Override
    public void restartProject(@NotNull Project project, @NotNull String projectName, @Nullable Runnable afterCompletion) {
        final String title = DdevIntegrationBundle.message("ddev.run.restartProject", projectName);
        final Runner runner = Runner.getInstance(project);
        runner.runOnSuccess(this.createCommandLine(CMD_RESTART, project).withParameters(projectName), title,
                () -> this.runAfterProjectCommand(project, afterCompletion));
    }

    @Override
    public void deleteProject(@NotNull Project project, @NotNull String projectName, @Nullable String workingDirectory,
                              @Nullable Runnable afterCompletion) {
        final String title = DdevIntegrationBundle.message("ddev.run.deleteProject", projectName);
        final GeneralCommandLine commandLine = this.createCommandLine(CMD_DELETE, project).withParameters(projectName, FLAG_YES);

        final DdevSettingsState settings = DdevSettingsState.getInstance(project);
        commandLine.addParameter(deleteSnapshotFlag(settings));

        final boolean deleteDdevFolder = settings.deleteDdevFolderOnDelete;
        final DdevProjectFiles.ConfigIdentity original = deleteDdevFolder ? configIdentity(workingDirectory) : null;
        ProjectDeletion.run(project, projectName, workingDirectory, commandLine, title,
                () -> ApplicationManager.getApplication().executeOnPooledThread(() -> {
            if (deleteDdevFolder) {
                this.deleteDdevFolder(project, workingDirectory, original);
            }
            if (!project.isDisposed()) {
                if (deleteDdevFolder && targetsIdeProject(project, workingDirectory)) {
                    DdevStateManager.getInstance(project).updateConfiguration();
                } else {
                    DdevStateManager.getInstance(project).updateDescription();
                }
            }
            if (afterCompletion != null) {
                afterCompletion.run();
            }
        }));
    }

    private static @NotNull String deleteSnapshotFlag(@NotNull DdevSettingsState settings) {
        // Override DDEV's global omit_snapshot_on_delete when the confirmation promises a backup.
        return settings.omitSnapshotOnDelete || settings.deleteDdevFolderOnDelete
                ? FLAG_OMIT_SNAPSHOT : FLAG_OMIT_SNAPSHOT + "=false";
    }

    public static @NotNull String deleteConfirmationMessage(@NotNull Project project, @NotNull String projectName) {
        final DdevSettingsState settings = DdevSettingsState.getInstance(project);
        if (settings.deleteDdevFolderOnDelete) {
            return DdevIntegrationBundle.message("toolWindow.projects.delete.confirm.message.deleteDdev", projectName);
        }
        if (settings.omitSnapshotOnDelete) {
            return DdevIntegrationBundle.message("toolWindow.projects.delete.confirm.message.omitSnapshot", projectName);
        }
        return DdevIntegrationBundle.message("toolWindow.projects.delete.confirm.message", projectName);
    }

    private void runAfterProjectCommand(@NotNull Project project, @Nullable Runnable afterCompletion) {
        this.updateDescription(project);

        if (afterCompletion != null) {
            afterCompletion.run();
        }
    }

    private void runAfterTargetCommand(@NotNull Project project, @Nullable String workingDirectory,
                                       @Nullable Runnable afterCompletion) {
        if (targetsIdeProject(project, workingDirectory)) {
            this.updateDescription(project);
        }

        if (afterCompletion != null) {
            afterCompletion.run();
        }
    }

    private static boolean targetsIdeProject(@NotNull Project project, @Nullable String workingDirectory) {
        return workingDirectory == null || FileUtil.pathsEqual(workingDirectory, DdevProjectRoot.of(project));
    }

    private void openConfig(@NotNull Project project) {
        VirtualFile ddevConfig = DdevConfigLoader.getInstance(project).load();

        if (ddevConfig != null && ddevConfig.exists()) {
            new OpenFileDescriptor(project, ddevConfig).navigate(true);
        }
    }

    private void updateDescription(Project project) {
        ApplicationManager.getApplication().executeOnPooledThread(() -> DdevStateManager.getInstance(project).updateDescription());
    }

    private void updateConfiguration(Project project) {
        ApplicationManager.getApplication().executeOnPooledThread(() -> DdevStateManager.getInstance(project).updateConfiguration());
    }

    private static @Nullable DdevProjectFiles.ConfigIdentity configIdentity(@Nullable String directory) {
        if (directory == null) {
            return null;
        }
        try {
            return DdevProjectFiles.identity(Path.of(directory));
        } catch (IOException exception) {
            LOG.warn("Cannot verify .ddev configuration in " + directory, exception);
            return null;
        }
    }

    private void deleteDdevFolder(@NotNull Project project, @Nullable String workingDirectory,
                                  @Nullable DdevProjectFiles.ConfigIdentity original) {
        if (workingDirectory == null || original == null || !original.equals(configIdentity(workingDirectory))) {
            if (!project.isDisposed()) {
                DdevNotifier.getInstance(project).notifyDeleteCleanupSkipped();
            }
            return;
        }
        try {
            final Path root = Path.of(workingDirectory);
            if (DdevProjectFiles.deleteDdevConfig(root)) {
                LocalFileSystem.getInstance().refreshAndFindFileByNioFile(root);
            }
        } catch (IOException exception) {
            LOG.warn("Unable to delete .ddev directory in " + workingDirectory, exception);
        }
    }

    private @NotNull GeneralCommandLine buildConfigCommandLine(@NotNull Project project) {
        final GeneralCommandLine commandLine = this.createCommandLine("config", project)
                .withParameters("--auto");

        for (final DdevConfigArgumentProvider ddevConfigArgumentProvider : CONFIG_ARGUMENT_PROVIDER_EP.getExtensionList()) {
            commandLine.addParameters(ddevConfigArgumentProvider.getAdditionalArguments(project));
        }

        return commandLine;
    }

    private @NotNull GeneralCommandLine createCommandLine(@NotNull String ddevAction, @NotNull Project project) {
        return this.createCommandLine(ddevAction, project, null);
    }

    private @NotNull GeneralCommandLine createCommandLine(@NotNull String ddevAction, @NotNull Project project,
                                                          @Nullable String workingDirectory) {
        State state = DdevStateManager.getInstance(project).getState();

        return new PtyCommandLine(List.of(Objects.requireNonNull(state.getDdevBinary()), ddevAction))
                .withInitialRows(30)
                .withInitialColumns(120)
                .withWorkDirectory(workingDirectory != null ? workingDirectory : DdevProjectRoot.of(project))
                .withCharset(StandardCharsets.UTF_8)
                .withEnvironment("DDEV_NONINTERACTIVE", "true");
    }
}
