package de.php_perfect.intellij.ddev.cmd;

import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.execution.configurations.PtyCommandLine;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.extensions.ExtensionPointName;
import com.intellij.openapi.fileEditor.OpenFileDescriptor;
import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.progress.Task;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.Messages;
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
    public void delete(@NotNull Project project, @NotNull DatabaseTarget target, @NotNull DatabaseTarget.DeleteOptions options) {
        final String title = DdevIntegrationBundle.message("ddev.run.delete");
        if (!target.verify(project, title)) {
            return;
        }
        final Runner runner = Runner.getInstance(project);
        final GeneralCommandLine commandLine = commandFor(CMD_DELETE, target)
                .withParameters(FLAG_YES, deleteSnapshotFlag(options));
        runner.runOnSuccess(commandLine, title, () -> ApplicationManager.getApplication().executeOnPooledThread(() -> {
            if (options.deleteFolder()) {
                this.deleteDdevFolder(project, target.root(), target.config());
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
        final DatabaseTarget target = DatabaseTarget.capture(project, workingDirectory);
        if (target == null) {
            DatabaseTarget.warn(project, title);
        } else if (target.verify(project, title)) {
            Runner.getInstance(project).run(commandFor(CMD_SNAPSHOT, target), title);
        }
    }

    @Override
    public void restoreSnapshot(@NotNull Project project, @NotNull DatabaseTarget target, @NotNull Snapshot snapshot) {
        this.runSnapshot(project, target, snapshot, true);
    }

    @Override
    public void deleteSnapshot(@NotNull Project project, @NotNull DatabaseTarget target, @NotNull Snapshot snapshot) {
        this.runSnapshot(project, target, snapshot, false);
    }

    private void runSnapshot(@NotNull Project project, @NotNull DatabaseTarget target, @NotNull Snapshot snapshot, boolean restore) {
        final String name = snapshot.getName();
        if (!snapshot.hasUsableName()) {
            throw new IllegalArgumentException("A single snapshot operation requires an unambiguous name");
        }
        final String title = DdevIntegrationBundle.message(restore ? "ddev.run.restoreSnapshot" : "ddev.run.deleteSnapshot");
        new Task.Backgroundable(project, DdevIntegrationBundle.message("snapshot.loading"), true) {
            private boolean verified;

            @Override
            public void run(@NotNull ProgressIndicator indicator) {
                this.verified = snapshotUnchanged(project, target, snapshot);
            }

            @Override
            public void onSuccess() {
                if (project.isDisposed() || !target.verify(project, title)) {
                    return;
                }
                if (!this.verified) {
                    Messages.showErrorDialog(project, DdevIntegrationBundle.message("snapshot.changed"), title);
                    return;
                }
                final Runner runner = Runner.getInstance(project);
                final GeneralCommandLine command = commandFor(CMD_SNAPSHOT, target);
                if (restore) {
                    runner.run(command.withParameters("restore", name), title,
                            () -> runAfterTargetCommand(project, target.root(), null));
                } else {
                    runner.run(command.withParameters(FLAG_CLEANUP, "--name", name, FLAG_YES), title);
                }
            }
        }.queue();
    }

    private static boolean snapshotUnchanged(Project project, DatabaseTarget target, Snapshot snapshot) {
        final String name = snapshot.getName();
        if (!target.unchanged(project)) {
            return false;
        }
        try {
            final List<Snapshot> matching = Ddev.getInstance().listSnapshots(target.binary(), project, target.root())
                    .stream().filter(item -> item != null && Objects.equals(name, item.getName())).toList();
            return matching.equals(List.of(snapshot));
        } catch (CommandFailedException exception) {
            LOG.info("Unable to recheck selected DDEV snapshot", exception);
            return false;
        }
    }

    @Override
    public void clearSnapshots(@NotNull Project project) {
        final DatabaseTarget target = DatabaseTarget.capture(project, null);
        if (target != null) {
            this.clearSnapshots(project, target, null);
        }
    }

    @Override
    public void clearSnapshots(@NotNull Project project, @NotNull DatabaseTarget target, @Nullable Runnable afterCompletion) {
        final String title = DdevIntegrationBundle.message("ddev.run.clearSnapshots");
        if (target.verify(project, title)) {
            Runner.getInstance(project).run(commandFor(CMD_SNAPSHOT, target).withParameters(FLAG_CLEANUP, FLAG_YES),
                    title, afterCompletion);
        }
    }

    @Override
    public void importDatabase(@NotNull Project project, @NotNull String filePath) {
        final DatabaseTarget target = DatabaseTarget.capture(project, null);
        if (target != null) {
            this.importDatabase(project, target, filePath);
        }
    }

    @Override
    public void importDatabase(@NotNull Project project, @NotNull DatabaseTarget target, @NotNull String filePath) {
        final String title = DdevIntegrationBundle.message("ddev.run.importDatabase");
        final String path = databaseFile(project, target, filePath, title);
        if (path != null) {
            Runner.getInstance(project).runOnSuccess(commandFor("import-db", target)
                    .withParameters("--file=" + path), title,
                    () -> this.runAfterTargetCommand(project, target.root(), null));
        }
    }

    @Override
    public void exportDatabase(@NotNull Project project, @NotNull DatabaseTarget target, @NotNull String filePath) {
        final String title = DdevIntegrationBundle.message("ddev.run.exportDatabase");
        final String path = databaseFile(project, target, filePath, title);
        if (path != null) {
            Runner.getInstance(project).run(commandFor("export-db", target)
                    .withParameters("--file=" + path), title);
        }
    }

    private static @Nullable String databaseFile(@NotNull Project project, @NotNull DatabaseTarget target,
                                                  @NotNull String filePath, @NotNull String title) {
        if (!target.verify(project, title)) {
            return null;
        }
        final String path = WslAware.toCommandPath(filePath, target.root());
        if (path == null) {
            Messages.showErrorDialog(project, DdevIntegrationBundle.message("database.unmappedFile"), title);
        }
        return path;
    }

    @Override
    public void runHostCommand(@NotNull Project project, @Nullable String workingDirectory, @NotNull String command) {
        final DatabaseTarget target = DatabaseTarget.capture(project, workingDirectory);
        final String title = DdevIntegrationBundle.message("ddev.run.hostCommand", command);
        if (target == null) {
            DatabaseTarget.warn(project, title);
        } else if (target.verify(project, title)) {
            Runner.getInstance(project).run(commandFor(command, target), title);
        }
    }

    @Override
    public void installAddOn(@NotNull Project project, @NotNull DatabaseTarget target, @NotNull String addOnName,
                             @Nullable Runnable afterCompletion) {
        final String title = DdevIntegrationBundle.message("ddev.run.installAddOn", addOnName);
        if (target.verify(project, title)) {
            Runner.getInstance(project).runOnSuccess(commandFor("add-on", target).withParameters("get", addOnName), title,
                    () -> this.runAfterTargetCommand(project, target.root(), afterCompletion));
        }
    }

    @Override
    public void restartDatabaseProject(@NotNull Project project, @NotNull DatabaseTarget target, @Nullable Runnable afterCompletion) {
        final String title = DdevIntegrationBundle.message("ddev.run.restartProject", target.root());
        if (target.verify(project, title)) {
            Runner.getInstance(project).runOnSuccess(commandFor(CMD_RESTART, target), title,
                    () -> this.runAfterTargetCommand(project, target.root(), afterCompletion));
        }
    }

    @Override
    public void deleteProject(@NotNull Project project, @NotNull String projectName, @Nullable String workingDirectory,
                              @Nullable Runnable afterCompletion) {
        final String title = DdevIntegrationBundle.message("ddev.run.deleteProject", projectName);
        final GeneralCommandLine commandLine = this.createCommandLine(CMD_DELETE, project).withParameters(projectName, FLAG_YES);

        final DatabaseTarget.DeleteOptions options = DatabaseTarget.DeleteOptions.from(project);
        commandLine.addParameter(deleteSnapshotFlag(options));

        final boolean deleteDdevFolder = options.deleteFolder();
        final DdevProjectFiles.ConfigIdentity original = deleteDdevFolder ? configIdentity(workingDirectory) : null;
        ProjectDeletion.run(project, projectName, workingDirectory, commandLine, title,
                () -> ApplicationManager.getApplication().executeOnPooledThread(() ->
                        this.finishDeletion(project, workingDirectory, deleteDdevFolder, original, afterCompletion)));
    }

    private void finishDeletion(@NotNull Project project, @Nullable String workingDirectory,
                                boolean deleteDdevFolder, @Nullable DdevProjectFiles.ConfigIdentity original,
                                @Nullable Runnable afterCompletion) {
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
    }

    private static @NotNull String deleteSnapshotFlag(@NotNull DatabaseTarget.DeleteOptions options) {
        // Override DDEV's global omit_snapshot_on_delete when the confirmation promises a backup.
        return options.omitSnapshot() || options.deleteFolder()
                ? FLAG_OMIT_SNAPSHOT : FLAG_OMIT_SNAPSHOT + "=false";
    }

    public static @NotNull String deleteConfirmationMessage(@NotNull Project project, @NotNull String projectName) {
        return deleteConfirmationMessage(DatabaseTarget.DeleteOptions.from(project), projectName);
    }

    public static @NotNull String deleteConfirmationMessage(@NotNull DatabaseTarget.DeleteOptions options, @NotNull String projectName) {
        if (options.deleteFolder()) {
            return DdevIntegrationBundle.message("toolWindow.projects.delete.confirm.message.deleteDdev", projectName);
        }
        if (options.omitSnapshot()) {
            return DdevIntegrationBundle.message("toolWindow.projects.delete.confirm.message.omitSnapshot", projectName);
        }
        return DdevIntegrationBundle.message("toolWindow.projects.delete.confirm.message", projectName);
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
        final State state = DdevStateManager.getInstance(project).getState();
        return commandFor(ddevAction, Objects.requireNonNull(state.getDdevBinary()),
                workingDirectory != null ? workingDirectory : DdevProjectRoot.of(project));
    }

    private static GeneralCommandLine commandFor(String action, DatabaseTarget target) {
        return commandFor(action, target.binary(), target.root());
    }

    private static GeneralCommandLine commandFor(String action, String binary, @Nullable String directory) {
        return new PtyCommandLine(List.of(binary, action))
                .withInitialRows(30)
                .withInitialColumns(120)
                .withWorkDirectory(directory)
                .withCharset(StandardCharsets.UTF_8)
                .withEnvironment("DDEV_NONINTERACTIVE", "true");
    }
}
