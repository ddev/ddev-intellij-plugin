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
    private static final Pattern OMIT_KEY = Pattern.compile("omit_containers\\s*+:(?:\\s++(.*+))?");
    private static final Pattern CONTAINER_NAME = Pattern.compile("[a-zA-Z0-9._-]++");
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
            if (project.isDisposed()) {
                return;
            }
            final String root = DdevProjectRoot.of(project);
            final Runner runner = Runner.getInstance(project);
            final String title = DdevIntegrationBundle.message("ddev.run.freeUpDiskSpace");
            final Runnable restartProjects = () -> {
                if (restart.isEmpty()) {
                    this.updateDescription(project);
                    return;
                }
                runner.run(command(binary, CMD_START, root).withParameters(restart), title,
                        () -> this.updateDescription(project));
            };
            runner.runOnSuccess(command(binary, "poweroff", root), title,
                    () -> runner.run(command(binary, CMD_DELETE, root).withParameters("images", FLAG_YES),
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
        return DdevProjectName.isValid(name);
    }

    @Override
    public void renameProject(@NotNull Project project, @Nullable String workingDirectory,
                              @NotNull String currentName, @NotNull String newName,
                              @Nullable Runnable afterCompletion) {
        if (!isValidProjectName(newName)) {
            renameError(project, DdevIntegrationBundle.message("renameProject.invalidName", newName));
            return;
        }
        final String binary = DdevStateManager.getInstance(project).getState().getDdevBinary();
        if (binary == null) {
            return;
        }

        final String targetDir = workingDirectory != null ? workingDirectory : DdevProjectRoot.of(project);
        ApplicationManager.getApplication().executeOnPooledThread(() ->
                this.inspectRename(project, binary, targetDir, currentName, newName, afterCompletion));
    }

    private void inspectRename(Project project, String binary, @Nullable String targetDir, String currentName,
                               String newName, @Nullable Runnable afterCompletion) {
        try {
            final RenameTarget target = new RenameTarget(binary, targetDir, currentName, newName,
                    targetDir == null ? null : DdevProjectFiles.identity(Path.of(targetDir)));
            final Description description = Ddev.getInstance().describeProject(binary, project, currentName);
            final boolean hasDatabase = hasDatabase(description, targetDir);
            final List<DdevProject> registry = Ddev.getInstance().listProjects(binary, project);
            if (registry.stream().anyMatch(item -> newName.equalsIgnoreCase(item.getName()))) {
                renameError(project, DdevIntegrationBundle.message("renameProject.nameInUse", newName));
                return;
            }
            if (hasDatabase && !Ddev.getInstance().supportsSeedSnapshot(binary, project, targetDir)) {
                renameError(project, DdevIntegrationBundle.message("renameProject.seedUnsupported"));
                return;
            }
            if (!currentName.equals(description.getName()) || !target.matches(registry)
                    || !target.configUnchanged()) {
                throw new CommandFailedException("Rename source no longer matches the registered project");
            }
            ApplicationManager.getApplication().invokeLater(() -> {
                if (!project.isDisposed()) {
                    this.runRenameProject(project, target, hasDatabase, afterCompletion);
                }
            }, project.getDisposed());
        } catch (CommandFailedException | IOException | java.nio.file.InvalidPathException | java.nio.file.DirectoryIteratorException exception) {
            renameError(project, DdevIntegrationBundle.message("renameProject.inspectFailed", currentName));
        }
    }

    private static void renameError(Project project, String message) {
        ApplicationManager.getApplication().invokeLater(() -> Messages.showErrorDialog(project, message,
                DdevIntegrationBundle.message(KEY_RENAME_TITLE)), project.getDisposed());
    }

    private record RenameTarget(String binary, String root, String source, String destination,
                                DdevProjectFiles.ConfigIdentity config) {
        boolean matches(List<DdevProject> registry) throws IOException {
            if (config == null || !DdevProjectName.isValid(source)) {
                return false;
            }
            final List<DdevProject> matches = registry.stream()
                    .filter(item -> source.equalsIgnoreCase(item.getName()) || destination.equalsIgnoreCase(item.getName()))
                    .toList();
            if (matches.size() != 1 || !source.equals(matches.getFirst().getName())) {
                return false;
            }
            final DdevProject entry = matches.getFirst();
            return (entry.getStatus() == Description.Status.RUNNING || entry.getStatus() == Description.Status.STOPPED)
                    && entry.getAppRoot() != null && !entry.getAppRoot().isBlank()
                    && Files.isSameFile(config.realRoot(), Path.of(entry.getAppRoot()));
        }

        boolean stillRegistered(Project project) throws CommandFailedException, IOException {
            return matches(Ddev.getInstance().listProjects(binary, project)) && configUnchanged();
        }

        boolean configUnchanged() throws IOException {
            return config != null && config.equals(DdevProjectFiles.identity(Path.of(root)));
        }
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
        try (var overrides = Files.newDirectoryStream(config.getParent(), "config.*.yaml")) {
            // An override may re-enable db. In doubt require a verified snapshot.
            if (overrides.iterator().hasNext()) {
                return false;
            }
            return explicitlyOmitsDatabase(Files.readAllLines(config, StandardCharsets.UTF_8));
        } catch (IOException ignored) {
            return false;
        }
    }

    // Only a simple, unambiguous list can opt a stopped project out of the backup.
    private static boolean explicitlyOmitsDatabase(List<String> lines) {
        final List<String> content = lines.stream().map(DdevRunnerImpl::withoutComment)
                .filter(line -> !line.isBlank()).toList();
        List<String> entries = null;
        for (int i = 0; i < content.size(); i++) {
            final var key = OMIT_KEY.matcher(content.get(i));
            if (key.matches()) {
                if (entries != null) {
                    return false;
                }
                entries = key.group(1) == null ? blockContainers(content, i + 1) : inlineContainers(key.group(1));
            }
        }
        return entries != null && containsDatabase(entries);
    }

    private static List<String> blockContainers(List<String> lines, int start) {
        final List<String> entries = new java.util.ArrayList<>();
        for (int i = start; i < lines.size(); i++) {
            final String content = lines.get(i).stripLeading();
            if (!content.startsWith("- ")) {
                break;
            }
            entries.add(content.substring(2));
        }
        return entries;
    }

    private static String withoutComment(String line) {
        final int comment = line.indexOf('#');
        if (comment == 0 || (comment > 0 && Character.isWhitespace(line.charAt(comment - 1)))) {
            return line.substring(0, comment).stripTrailing();
        }
        return line.stripTrailing();
    }

    private static List<String> inlineContainers(String value) {
        if (value.startsWith("[") && value.endsWith("]")) {
            return List.of(value.substring(1, value.length() - 1).split(","));
        }
        return List.of();
    }

    private static boolean containsDatabase(List<String> entries) {
        boolean database = false;
        for (String entry : entries) {
            String name = entry.strip();
            if (name.length() >= 2 && (name.startsWith("'") || name.startsWith("\""))
                    && name.charAt(0) == name.charAt(name.length() - 1)) {
                name = name.substring(1, name.length() - 1);
            }
            if (!CONTAINER_NAME.matcher(name).matches()) {
                return false;
            }
            database |= "db".equals(name);
        }
        return database;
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

    static @Nullable List<String> listRunningProjects(@NotNull String binary, @NotNull Project project) {
        try {
            final List<String> restart = new java.util.ArrayList<>();
            for (DdevProject entry : Ddev.getInstance().listProjects(binary, project)) {
                if (entry == null || !DdevProjectName.isValid(entry.getName())
                        || (entry.getStatus() != Description.Status.STOPPED && !entry.isRunning())) {
                    return null;
                }
                if (entry.isRunning()) {
                    if (entry.getAppRoot() == null || entry.getAppRoot().isBlank()) {
                        return null;
                    }
                    restart.add(entry.getName());
                }
            }
            return restart;
        } catch (CommandFailedException exception) {
            return null;
        }
    }

    private void runRenameProject(@NotNull Project project, @NotNull RenameTarget target, boolean hasDatabase,
                                  @Nullable Runnable afterCompletion) {
        final String workingDirectory = target.root();
        final String currentName = target.source();
        final String newName = target.destination();
        final String binary = target.binary();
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
        final GeneralCommandLine start = command(binary, CMD_START, workingDirectory);
        if (hasDatabase) {
            // An unlisted project can still own the destination volume. Only seed a new one.
            start.withParameters("--seed-snapshot=" + snapshotName);
        }
        final Runnable stopOldProject = () -> runner.runWithOutcome(
                command(binary, CMD_STOP, workingDirectory).withParameters("--unlist", currentName),
                DdevIntegrationBundle.message("ddev.run.renameProject.stop", currentName),
                () -> runner.runWithOutcome(command(binary, CMD_CONFIG, workingDirectory)
                                .withParameters("--project-name=" + newName),
                        DdevIntegrationBundle.message("ddev.run.renameProject", newName),
                        () -> runner.runWithOutcome(start, DdevIntegrationBundle.message(KEY_RUN_START),
                                () -> this.finishRename(project, target, hasDatabase, snapshotName, afterCompletion),
                                notifyAfterConfig),
                        notifyAfterSnapshot),
                notifyAfterSnapshot);

        if (hasDatabase) {
            runner.runWithOutcome(command(binary, CMD_SNAPSHOT, workingDirectory)
                            .withParameters("--name", snapshotName),
                    DdevIntegrationBundle.message("ddev.run.renameProject.snapshot"),
                    () -> verifyRenameSnapshot(project, target, snapshotName, stopOldProject), notifyFailed);
        } else {
            stopOldProject.run();
        }
    }

    private void finishRename(Project project, RenameTarget target, boolean hasDatabase, String snapshotName,
                              @Nullable Runnable afterCompletion) {
        if (hasDatabase) {
            ApplicationManager.getApplication().executeOnPooledThread(
                    () -> deleteTemporarySnapshot(Path.of(target.root()), snapshotName));
        }
        if (targetsIdeProject(project, target.root())) {
            this.updateConfiguration(project);
        }
        if (afterCompletion != null) {
            afterCompletion.run();
        }
    }

    // DDEV can report a failed snapshot as a warning and exit successfully.
    private static void verifyRenameSnapshot(@NotNull Project project, @NotNull RenameTarget target,
                                             @NotNull String name,
                                             @NotNull Runnable onVerified) {
        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            if (project.isDisposed()) {
                return;
            }
            try {
                if (Ddev.getInstance().listSnapshots(target.binary(), project, target.root()).stream()
                        .filter(snapshot -> snapshot != null && name.equals(snapshot.getName())).count() == 1
                        && target.stillRegistered(project)) {
                    ApplicationManager.getApplication().invokeLater(onVerified, project.getDisposed());
                    return;
                }
            } catch (CommandFailedException | IOException | java.nio.file.InvalidPathException | java.nio.file.DirectoryIteratorException exception) {
                LOG.warn("Cannot verify the database snapshot before renaming", exception);
            }
            ApplicationManager.getApplication().invokeLater(() -> Messages.showErrorDialog(project,
                    DdevIntegrationBundle.message("renameProject.snapshotUnverified", name),
                    DdevIntegrationBundle.message(KEY_RENAME_TITLE)), project.getDisposed());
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

        return command(Objects.requireNonNull(state.getDdevBinary()), ddevAction,
                workingDirectory != null ? workingDirectory : DdevProjectRoot.of(project));
    }

    private static GeneralCommandLine command(String binary, String action, @Nullable String directory) {
        return new PtyCommandLine(List.of(binary, action))
                .withInitialRows(30)
                .withInitialColumns(120)
                .withWorkDirectory(directory)
                .withCharset(StandardCharsets.UTF_8)
                .withEnvironment("DDEV_NONINTERACTIVE", "true");
    }
}
