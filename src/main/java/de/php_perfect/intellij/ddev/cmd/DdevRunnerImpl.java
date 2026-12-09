package de.php_perfect.intellij.ddev.cmd;

import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.execution.configurations.PtyCommandLine;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.extensions.ExtensionPointName;
import com.intellij.openapi.fileEditor.OpenFileDescriptor;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.Messages;
import com.intellij.openapi.util.io.FileUtil;
import com.intellij.openapi.vfs.VirtualFile;
import de.php_perfect.intellij.ddev.DdevConfigArgumentProvider;
import de.php_perfect.intellij.ddev.DdevIntegrationBundle;
import de.php_perfect.intellij.ddev.state.DdevConfigLoader;
import de.php_perfect.intellij.ddev.state.DdevStateManager;
import de.php_perfect.intellij.ddev.state.State;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

public final class DdevRunnerImpl implements DdevRunner {
    private static final Logger LOG = Logger.getInstance(DdevRunnerImpl.class);
    private static final ExtensionPointName<DdevConfigArgumentProvider> CONFIG_ARGUMENT_PROVIDER_EP = ExtensionPointName.create("de.php_perfect.intellij.ddev.ddevConfigArgumentProvider");
    private static final String CMD_START = "start";
    private static final String CMD_RESTART = "restart";
    private static final String CMD_STOP = "stop";
    private static final String CMD_DELETE = "delete";
    private static final String CMD_CONFIG = "config";
    private static final String CMD_XDEBUG = "xdebug";
    private static final String CMD_ADD_ON = "add-on";
    private static final String CMD_SNAPSHOT = "snapshot";
    private static final String FLAG_YES = "--yes";
    private static final String KEY_RUN_START = "ddev.run.start";
    private static final String KEY_RUN_RESTART = "ddev.run.restart";
    private static final String KEY_RUN_CONFIG = "ddev.run.config";

    @Override
    public void start(@NotNull Project project) {
        final String title = DdevIntegrationBundle.message(KEY_RUN_START);
        final Runner runner = Runner.getInstance(project);
        runner.run(this.createCommandLine(CMD_START, project), title, () -> this.updateDescription(project));
    }

    @Override
    public void restart(@NotNull Project project) {
        final String title = DdevIntegrationBundle.message(KEY_RUN_RESTART);
        final Runner runner = Runner.getInstance(project);
        runner.run(this.createCommandLine(CMD_RESTART, project), title, () -> this.updateDescription(project));
    }

    @Override
    public void stop(@NotNull Project project) {
        final String title = DdevIntegrationBundle.message("ddev.run.stop");
        final Runner runner = Runner.getInstance(project);
        runner.run(this.createCommandLine(CMD_STOP, project), title, () -> this.updateDescription(project));
    }

    @Override
    public void powerOff(@NotNull Project project) {
        final String title = DdevIntegrationBundle.message("ddev.run.powerOff");
        final Runner runner = Runner.getInstance(project);
        runner.run(this.createCommandLine("poweroff", project), title, () -> this.updateDescription(project));
    }

    @Override
    public void delete(@NotNull Project project) {
        final String title = DdevIntegrationBundle.message("ddev.run.delete");
        final Runner runner = Runner.getInstance(project);
        runner.run(this.createCommandLine(CMD_DELETE, project), title, () -> this.updateDescription(project));
    }

    @Override
    public void share(@NotNull Project project) {
        final String title = DdevIntegrationBundle.message("ddev.run.share");
        final Runner runner = Runner.getInstance(project);
        runner.run(this.createCommandLine("share", project), title);
    }

    @Override
    public void config(@NotNull Project project) {
        final String title = DdevIntegrationBundle.message(KEY_RUN_CONFIG);
        final Runner runner = Runner.getInstance(project);
        runner.run(this.buildConfigCommandLine(project), title, () -> {
            this.updateConfiguration(project);
            this.openConfig(project);
        });
    }

    @Override
    public void enableXdebug(@NotNull Project project) {
        this.enableXdebug(project, null, null);
    }

    @Override
    public void enableXdebug(@NotNull Project project, @Nullable String workingDirectory, @Nullable Runnable afterCompletion) {
        final String title = DdevIntegrationBundle.message("ddev.run.enableXdebug");
        final Runner runner = Runner.getInstance(project);
        runner.run(this.createCommandLine(CMD_XDEBUG, project, workingDirectory).withParameters("on"), title,
                afterCompletion);
    }

    @Override
    public void disableXdebug(@NotNull Project project) {
        this.disableXdebug(project, null, null);
    }

    @Override
    public void disableXdebug(@NotNull Project project, @Nullable String workingDirectory, @Nullable Runnable afterCompletion) {
        final String title = DdevIntegrationBundle.message("ddev.run.disableXdebug");
        final Runner runner = Runner.getInstance(project);
        runner.run(this.createCommandLine(CMD_XDEBUG, project, workingDirectory).withParameters("off"), title,
                afterCompletion);
    }

    @Override
    public void mutagenReset(@NotNull Project project) {
        this.mutagenReset(project, null, null);
    }

    @Override
    public void mutagenReset(@NotNull Project project, @Nullable String workingDirectory, @Nullable Runnable afterCompletion) {
        final String title = DdevIntegrationBundle.message("ddev.run.mutagenReset");
        final Runner runner = Runner.getInstance(project);
        runner.run(this.createCommandLine("mutagen", project, workingDirectory).withParameters("reset"), title,
                () -> this.runAfterTargetCommand(project, workingDirectory, afterCompletion));
    }

    @Override
    public void deleteImages(@NotNull Project project) {
        final String title = DdevIntegrationBundle.message("ddev.run.deleteImages");
        final Runner runner = Runner.getInstance(project);
        runner.run(this.createCommandLine(CMD_DELETE, project).withParameters("images", "--all", FLAG_YES), title);
    }

    @Override
    public void freeUpDiskSpace(@NotNull Project project) {
        final String binary = DdevStateManager.getInstance(project).getState().getDdevBinary();

        if (binary == null) {
            return;
        }

        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            final List<String> restart = listRunningProjects(binary, project);
            final Runner runner = Runner.getInstance(project);
            final String title = DdevIntegrationBundle.message("ddev.run.freeUpDiskSpace");
            final Runnable restartProjects = () -> {
                if (restart.isEmpty()) {
                    this.updateDescription(project);
                    return;
                }
                runner.run(this.createCommandLine(CMD_START, project).withParameters(restart), title,
                        () -> this.updateDescription(project));
            };
            runner.runOnSuccess(this.createCommandLine("poweroff", project), title,
                    () -> runner.run(this.createCommandLine(CMD_DELETE, project).withParameters("images", FLAG_YES),
                            title, restartProjects));
        });
    }

    @Override
    public void installAddOn(@NotNull Project project, @NotNull String addOnName) {
        this.installAddOn(project, null, addOnName, null);
    }

    @Override
    public void installAddOn(@NotNull Project project, @Nullable String workingDirectory, @NotNull String addOnName,
                             @Nullable Runnable afterCompletion) {
        final String title = DdevIntegrationBundle.message("ddev.run.installAddOn", addOnName);
        final Runner runner = Runner.getInstance(project);
        runner.run(this.createCommandLine(CMD_ADD_ON, project, workingDirectory).withParameters("get", addOnName), title,
                () -> this.runAfterTargetCommand(project, workingDirectory, afterCompletion));
    }

    @Override
    public void removeAddOn(@NotNull Project project, @NotNull String addOnName) {
        this.removeAddOn(project, null, addOnName, null);
    }

    @Override
    public void removeAddOn(@NotNull Project project, @Nullable String workingDirectory, @NotNull String addOnName,
                            @Nullable Runnable afterCompletion) {
        final String title = DdevIntegrationBundle.message("ddev.run.removeAddOn", addOnName);
        final Runner runner = Runner.getInstance(project);
        runner.run(this.createCommandLine(CMD_ADD_ON, project, workingDirectory).withParameters("remove", addOnName), title,
                () -> this.runAfterTargetCommand(project, workingDirectory, afterCompletion));
    }

    @Override
    public void renameProject(@NotNull Project project, @Nullable String workingDirectory,
                              @NotNull String currentName, @NotNull String newName,
                              @Nullable Runnable afterCompletion) {
        final String binary = DdevStateManager.getInstance(project).getState().getDdevBinary();
        if (binary == null) {
            return;
        }

        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            try {
                final boolean hasDatabase = Ddev.getInstance().describeProject(binary, project, currentName)
                        .getDatabaseInfo() != null;
                ApplicationManager.getApplication().invokeLater(() -> this.runRenameProject(project,
                        workingDirectory, currentName, newName, hasDatabase, afterCompletion));
            } catch (CommandFailedException exception) {
                ApplicationManager.getApplication().invokeLater(() -> Messages.showErrorDialog(project,
                        DdevIntegrationBundle.message("renameProject.inspectFailed", currentName),
                        DdevIntegrationBundle.message("renameProject.title")));
            }
        });
    }

    @Override
    public void updateConfig(@NotNull Project project, @NotNull String... configArguments) {
        this.updateConfig(project, null, null, configArguments);
    }

    @Override
    public void updateConfig(@NotNull Project project, @Nullable String workingDirectory, @Nullable Runnable afterCompletion,
                             @NotNull String... configArguments) {
        final String title = DdevIntegrationBundle.message(KEY_RUN_CONFIG);
        final Runner runner = Runner.getInstance(project);
        runner.runOnSuccess(this.createCommandLine(CMD_CONFIG, project, workingDirectory).withParameters(configArguments), title, () -> {
            if (targetsIdeProject(project, workingDirectory)) {
                this.updateConfiguration(project);
            }

            final String restartTitle = DdevIntegrationBundle.message(KEY_RUN_RESTART);
            runner.runOnSuccess(this.createCommandLine(CMD_RESTART, project, workingDirectory), restartTitle,
                    () -> this.runAfterTargetCommand(project, workingDirectory, afterCompletion));
        });
    }

    private static @NotNull List<String> listRunningProjects(@NotNull String binary, @NotNull Project project) {
        try {
            return Ddev.getInstance().listProjects(binary, project).stream()
                    .filter(DdevProject::isRunning)
                    .map(DdevProject::getName)
                    .filter(Objects::nonNull)
                    .toList();
        } catch (CommandFailedException exception) {
            return List.of();
        }
    }

    private void runRenameProject(@NotNull Project project, @Nullable String workingDirectory,
                                  @NotNull String currentName, @NotNull String newName, boolean hasDatabase,
                                  @Nullable Runnable afterCompletion) {
        final Runner runner = Runner.getInstance(project);
        final String snapshotName = "rename__" + System.currentTimeMillis();
        final Runnable stopOldProject = () -> runner.runOnSuccess(
                this.createCommandLine(CMD_STOP, project).withParameters("--unlist", currentName),
                DdevIntegrationBundle.message("ddev.run.renameProject.stop", currentName),
                () -> runner.runOnSuccess(this.createCommandLine(CMD_CONFIG, project, workingDirectory)
                                .withParameters("--project-name=" + newName),
                        DdevIntegrationBundle.message("ddev.run.renameProject", newName),
                        () -> runner.runOnSuccess(this.createCommandLine(CMD_START, project, workingDirectory),
                                DdevIntegrationBundle.message(KEY_RUN_START),
                                () -> finishRenameProject(project, workingDirectory, snapshotName, hasDatabase,
                                        afterCompletion))));

        if (hasDatabase) {
            runner.runOnSuccess(this.createCommandLine(CMD_SNAPSHOT, project, workingDirectory)
                            .withParameters("--name", snapshotName),
                    DdevIntegrationBundle.message("ddev.run.renameProject.snapshot"), stopOldProject);
        } else {
            stopOldProject.run();
        }
    }

    private void finishRenameProject(@NotNull Project project, @Nullable String workingDirectory,
                                     @NotNull String snapshotName, boolean hasDatabase,
                                     @Nullable Runnable afterCompletion) {
        final Runnable complete = () -> {
            if (targetsIdeProject(project, workingDirectory)) {
                this.updateConfiguration(project);
            }
            this.runAfterTargetCommand(project, workingDirectory, afterCompletion);
        };

        if (!hasDatabase) {
            complete.run();
            return;
        }

        Runner.getInstance(project).runOnSuccess(this.createCommandLine(CMD_SNAPSHOT, project, workingDirectory)
                        .withParameters("restore", snapshotName),
                DdevIntegrationBundle.message("ddev.run.renameProject.restore"), () -> {
                    final String projectRoot = workingDirectory != null ? workingDirectory : project.getBasePath();
                    if (projectRoot != null) {
                        deleteTemporarySnapshot(Path.of(projectRoot), snapshotName);
                    }
                    complete.run();
                });
    }

    private static void deleteTemporarySnapshot(@NotNull Path projectRoot, @NotNull String snapshotName) {
        final Path snapshotDir = projectRoot.resolve(".ddev").resolve("db_snapshots");
        if (!Files.isDirectory(snapshotDir)) {
            return;
        }

        final Pattern filePattern = Pattern.compile(Pattern.quote(snapshotName) + "-(mysql|mariadb|postgres)_.+");
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(snapshotDir)) {
            for (final Path entry : entries) {
                if (Files.isRegularFile(entry) && filePattern.matcher(entry.getFileName().toString()).matches()) {
                    Files.delete(entry);
                }
            }
        } catch (IOException exception) {
            LOG.warn("Unable to remove temporary rename snapshot " + snapshotName, exception);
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
        return workingDirectory == null || FileUtil.pathsEqual(workingDirectory, project.getBasePath());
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

    private @NotNull GeneralCommandLine buildConfigCommandLine(@NotNull Project project) {
        final GeneralCommandLine commandLine = this.createCommandLine(CMD_CONFIG, project)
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
                .withWorkDirectory(workingDirectory != null ? workingDirectory : project.getBasePath())
                .withCharset(StandardCharsets.UTF_8)
                .withEnvironment("DDEV_NONINTERACTIVE", "true");
    }
}
