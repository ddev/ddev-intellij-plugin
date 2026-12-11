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
import de.php_perfect.intellij.ddev.util.DdevProjectRoot;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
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
    // Valid DDEV project name: valid DNS hostname chars, no leading/trailing hyphen or dot.
    private static final Pattern VALID_PROJECT_NAME = Pattern.compile("^[A-Za-z0-9](?:[A-Za-z0-9.-]*[A-Za-z0-9])?$");
    private static final Pattern OMIT_DB_LIST_ITEM_PATTERN = Pattern.compile("^\\s+-\\s*[\"']?db[\"']?(?:\\s+#.*)?\\s*$");
    private static final Pattern OMIT_DB_INLINE_PATTERN = Pattern.compile("^omit_containers\\s*:\\s*\\[[^\\]]*\\bdb\\b[^\\]]*\\](?:\\s+#.*)?\\s*$");
    private static final String FLAG_YES = "--yes";
    private static final String KEY_RUN_START = "ddev.run.start";
    private static final String KEY_RUN_RESTART = "ddev.run.restart";
    private static final String KEY_RUN_CONFIG = "ddev.run.config";
    private static final String KEY_RENAME_TITLE = "renameProject.title";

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
            if (restart == null) {
                ApplicationManager.getApplication().invokeLater(() -> {
                    if (!project.isDisposed()) {
                        Messages.showErrorDialog(project,
                                DdevIntegrationBundle.message("freeUpDiskSpace.listFailed"),
                                DdevIntegrationBundle.message("ddev.run.freeUpDiskSpace"));
                    }
                }, project.getDisposed());
                return;
            }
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
        runner.runOnSuccess(this.createCommandLine(CMD_ADD_ON, project, workingDirectory).withParameters("get", addOnName), title,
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

    public static boolean isValidProjectName(@Nullable String name) {
        return name != null && !name.contains("..") && VALID_PROJECT_NAME.matcher(name).matches();
    }

    @Override
    public void renameProject(@NotNull Project project, @Nullable String workingDirectory,
                              @NotNull String currentName, @NotNull String newName,
                              @Nullable Runnable afterCompletion) {
        if (!isValidProjectName(newName)) {
            ApplicationManager.getApplication().invokeLater(() -> {
                if (!project.isDisposed()) {
                    Messages.showErrorDialog(project,
                            DdevIntegrationBundle.message("renameProject.invalidName", newName),
                            DdevIntegrationBundle.message(KEY_RENAME_TITLE));
                }
            }, project.getDisposed());
            return;
        }
        final String binary = DdevStateManager.getInstance(project).getState().getDdevBinary();
        if (binary == null) {
            return;
        }

        final String targetDir = workingDirectory != null ? workingDirectory : DdevProjectRoot.of(project);
        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            try {
                final Description description = Ddev.getInstance().describeProject(binary, project, currentName);
                final boolean hasDatabase = hasDatabase(description, targetDir);
                ApplicationManager.getApplication().invokeLater(() -> {
                    if (!project.isDisposed()) {
                        this.runRenameProject(project, binary, targetDir, currentName, newName, hasDatabase, afterCompletion);
                    }
                }, project.getDisposed());
            } catch (CommandFailedException exception) {
                ApplicationManager.getApplication().invokeLater(() -> {
                    if (!project.isDisposed()) {
                        Messages.showErrorDialog(project,
                                DdevIntegrationBundle.message("renameProject.inspectFailed", currentName),
                                DdevIntegrationBundle.message(KEY_RENAME_TITLE));
                    }
                }, project.getDisposed());
            }
        });
    }

    static boolean hasDatabase(@NotNull Description description, @Nullable String workingDirectory) {
        if (description.getDatabaseInfo() != null) {
            return true;
        }
        // Stopped projects omit dbinfo from `ddev describe -j`, so snapshot unless `db` is explicitly omitted.
        if (description.getStatus() == Description.Status.RUNNING) {
            return false;
        }
        return !isDatabaseOmitted(workingDirectory);
    }

    private static boolean isDatabaseOmitted(@Nullable String workingDirectory) {
        if (workingDirectory == null) {
            return false;
        }
        final Path config = Path.of(workingDirectory, ".ddev", "config.yaml");
        if (!Files.isRegularFile(config)) {
            return false;
        }
        try {
            boolean inOmitContainersBlock = false;
            for (String line : Files.readAllLines(config, StandardCharsets.UTF_8)) {
                final String trimmed = line.trim();
                if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                    continue;
                }
                final boolean isTopLevel = !line.startsWith(" ") && !line.startsWith("\t");
                if (isTopLevel) {
                    if (OMIT_DB_INLINE_PATTERN.matcher(line).matches()) {
                        return true;
                    }
                    inOmitContainersBlock = line.matches("^omit_containers\\s*:\\s*(?:#.*)?$");
                } else if (inOmitContainersBlock && OMIT_DB_LIST_ITEM_PATTERN.matcher(line).matches()) {
                    return true;
                }
            }
            return false;
        } catch (IOException ignored) {
            return false;
        }
    }

    @Override
    public void updateConfig(@NotNull Project project, @NotNull String... configArguments) {
        this.updateConfig(project, null, null, configArguments);
    }

    @Override
    public void updateConfig(@NotNull Project project, @Nullable String workingDirectory, @Nullable Runnable afterCompletion,
                             @NotNull String... configArguments) {
        if (targetsIdeProject(project, workingDirectory)) {
            final Description description = DdevStateManager.getInstance(project).getState().getDescription();
            final boolean wasRunning = description != null && description.getStatus() == Description.Status.RUNNING;
            this.runUpdateConfig(project, workingDirectory, wasRunning, afterCompletion, configArguments);
            return;
        }
        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            final boolean wasRunning = isExternalProjectRunning(project, workingDirectory);
            this.runUpdateConfig(project, workingDirectory, wasRunning, afterCompletion, configArguments);
        });
    }

    private void runUpdateConfig(@NotNull Project project, @Nullable String workingDirectory, boolean wasRunning,
                                 @Nullable Runnable afterCompletion, @NotNull String... configArguments) {
        final String title = DdevIntegrationBundle.message(KEY_RUN_CONFIG);
        final Runner runner = Runner.getInstance(project);
        runner.runOnSuccess(this.createCommandLine(CMD_CONFIG, project, workingDirectory).withParameters(configArguments), title, () -> {
            if (targetsIdeProject(project, workingDirectory)) {
                this.updateConfiguration(project);
            }

            if (!wasRunning) {
                if (afterCompletion != null) {
                    afterCompletion.run();
                }
                return;
            }

            final String restartTitle = DdevIntegrationBundle.message(KEY_RUN_RESTART);
            runner.runOnSuccess(this.createCommandLine(CMD_RESTART, project, workingDirectory), restartTitle,
                    () -> this.runAfterTargetCommand(project, workingDirectory, afterCompletion));
        });
    }

    private static boolean isExternalProjectRunning(@NotNull Project project, @Nullable String workingDirectory) {
        final String binary = DdevStateManager.getInstance(project).getState().getDdevBinary();
        if (binary == null || workingDirectory == null) {
            return false;
        }
        try {
            return Ddev.getInstance().listProjects(binary, project).stream()
                    .anyMatch(item -> item.isRunning() && FileUtil.pathsEqual(workingDirectory, item.getAppRoot()));
        } catch (CommandFailedException exception) {
            return false;
        }
    }

    private static @Nullable List<String> listRunningProjects(@NotNull String binary, @NotNull Project project) {
        try {
            return Ddev.getInstance().listProjects(binary, project).stream()
                    .filter(DdevProject::isRunning)
                    .map(DdevProject::getName)
                    .filter(Objects::nonNull)
                    .toList();
        } catch (CommandFailedException exception) {
            return null;
        }
    }

    private void runRenameProject(@NotNull Project project, @NotNull String binary, @Nullable String workingDirectory,
                                  @NotNull String currentName, @NotNull String newName, boolean hasDatabase,
                                  @Nullable Runnable afterCompletion) {
        final Runner runner = Runner.getInstance(project);
        final String snapshotName = "rename__" + UUID.randomUUID();
        final Runnable notifyFailed = () -> {
            if (!project.isDisposed()) {
                Messages.showErrorDialog(project,
                        DdevIntegrationBundle.message("renameProject.failed", newName),
                        DdevIntegrationBundle.message(KEY_RENAME_TITLE));
            }
        };
        final Runnable notifyAfterSnapshot = hasDatabase ? () -> {
            if (!project.isDisposed()) {
                Messages.showErrorDialog(project,
                        DdevIntegrationBundle.message("renameProject.failedWithSnapshot", newName, snapshotName),
                        DdevIntegrationBundle.message(KEY_RENAME_TITLE));
            }
        } : notifyFailed;
        final Runnable notifyAfterConfig = () -> {
            if (targetsIdeProject(project, workingDirectory)) {
                this.updateConfiguration(project);
            }
            notifyAfterSnapshot.run();
        };
        final Runnable stopOldProject = () -> runner.runWithOutcome(
                this.createCommandLine(CMD_STOP, project).withParameters("--unlist", currentName),
                DdevIntegrationBundle.message("ddev.run.renameProject.stop", currentName),
                () -> runner.runWithOutcome(this.createCommandLine(CMD_CONFIG, project, workingDirectory)
                                .withParameters("--project-name=" + newName),
                        DdevIntegrationBundle.message("ddev.run.renameProject", newName),
                        () -> runner.runWithOutcome(this.createCommandLine(CMD_START, project, workingDirectory),
                                DdevIntegrationBundle.message(KEY_RUN_START),
                                () -> finishRenameProject(project, workingDirectory, newName, snapshotName, hasDatabase,
                                        afterCompletion),
                                notifyAfterConfig),
                        notifyAfterSnapshot),
                notifyAfterSnapshot);

        if (hasDatabase) {
            runner.runWithOutcome(this.createCommandLine(CMD_SNAPSHOT, project, workingDirectory)
                            .withParameters("--name", snapshotName),
                    DdevIntegrationBundle.message("ddev.run.renameProject.snapshot"),
                    () -> verifyRenameSnapshot(project, binary, workingDirectory, snapshotName, stopOldProject), notifyFailed);
        } else {
            stopOldProject.run();
        }
    }

    // DDEV can report a failed snapshot as a warning and exit successfully.
    private static void verifyRenameSnapshot(@NotNull Project project, @NotNull String binary,
                                             @Nullable String workingDirectory, @NotNull String name,
                                             @NotNull Runnable onVerified) {
        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            if (project.isDisposed()) {
                return;
            }
            try {
                if (Ddev.getInstance().listSnapshots(binary, project, workingDirectory).stream()
                        .anyMatch(snapshot -> snapshot != null && name.equals(snapshot.getName()))) {
                    ApplicationManager.getApplication().invokeLater(onVerified, project.getDisposed());
                    return;
                }
            } catch (CommandFailedException exception) {
                LOG.warn("Cannot verify the database snapshot before renaming", exception);
            }
            ApplicationManager.getApplication().invokeLater(() -> Messages.showErrorDialog(project,
                    DdevIntegrationBundle.message("renameProject.snapshotUnverified", name),
                    DdevIntegrationBundle.message(KEY_RENAME_TITLE)), project.getDisposed());
        });
    }

    private void finishRenameProject(@NotNull Project project, @Nullable String workingDirectory,
                                     @NotNull String newName, @NotNull String snapshotName, boolean hasDatabase,
                                     @Nullable Runnable afterCompletion) {
        final Runnable complete = () -> {
            if (targetsIdeProject(project, workingDirectory)) {
                this.updateConfiguration(project);
            }
            if (afterCompletion != null) {
                afterCompletion.run();
            }
        };

        if (!hasDatabase) {
            complete.run();
            return;
        }

        Runner.getInstance(project).runWithOutcome(
                this.createCommandLine(CMD_SNAPSHOT, project, workingDirectory).withParameters("restore", snapshotName),
                DdevIntegrationBundle.message("ddev.run.renameProject.restore"),
                () -> {
                    final String projectRoot = workingDirectory != null ? workingDirectory : DdevProjectRoot.of(project);
                    if (projectRoot != null) {
                        ApplicationManager.getApplication().executeOnPooledThread(
                                () -> deleteTemporarySnapshot(Path.of(projectRoot), snapshotName));
                    }
                    complete.run();
                },
                () -> {
                    // Keep the temporary snapshot so the user can restore it manually, but refresh state for the rename.
                    complete.run();
                    if (!project.isDisposed()) {
                        Messages.showErrorDialog(project,
                                DdevIntegrationBundle.message("renameProject.restoreFailed", newName, snapshotName),
                                DdevIntegrationBundle.message(KEY_RENAME_TITLE));
                    }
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
                .withWorkDirectory(workingDirectory != null ? workingDirectory : DdevProjectRoot.of(project))
                .withCharset(StandardCharsets.UTF_8)
                .withEnvironment("DDEV_NONINTERACTIVE", "true");
    }
}
