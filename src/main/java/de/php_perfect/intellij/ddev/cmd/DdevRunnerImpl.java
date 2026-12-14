package de.php_perfect.intellij.ddev.cmd;

import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.execution.configurations.PtyCommandLine;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.extensions.ExtensionPointName;
import com.intellij.openapi.fileEditor.OpenFileDescriptor;
import com.intellij.openapi.progress.EmptyProgressIndicator;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.Messages;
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
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.stream.Stream;

public final class DdevRunnerImpl implements DdevRunner {
    private static final Logger LOG = Logger.getInstance(DdevRunnerImpl.class);
    private static final ExtensionPointName<DdevConfigArgumentProvider> CONFIG_ARGUMENT_PROVIDER_EP = ExtensionPointName.create("de.php_perfect.intellij.ddev.ddevConfigArgumentProvider");
    private static final String CMD_SNAPSHOT = "snapshot";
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
    public void restart(@NotNull Project project, @Nullable Runnable afterSuccess) {
        final String title = DdevIntegrationBundle.message("ddev.run.restart");
        Runner.getInstance(project).runOnSuccess(this.createCommandLine(CMD_RESTART, project), title, () -> {
            if (project.isDisposed()) {
                return;
            }
            this.updateDescription(project);
            if (afterSuccess != null) {
                afterSuccess.run();
            }
        });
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
    public void delete(@NotNull Project project) {
        final String title = DdevIntegrationBundle.message("ddev.run.delete");
        final DdevSettingsState settings = DdevSettingsState.getInstance(project);
        final boolean deleteDdevFolder = settings.deleteDdevFolderOnDelete;
        // Override DDEV's global omit_snapshot_on_delete so the command matches the confirmation message.
        final String snapshotFlag = settings.omitSnapshotOnDelete || deleteDdevFolder
                ? FLAG_OMIT_SNAPSHOT
                : FLAG_OMIT_SNAPSHOT + "=false";
        final GeneralCommandLine commandLine = this.createCommandLine("delete", project)
                .withParameters(FLAG_YES, snapshotFlag);

        Runner.getInstance(project).runOnSuccess(commandLine, title, () ->
                ApplicationManager.getApplication().executeOnPooledThread(() -> {
                    if (deleteDdevFolder) {
                        final String basePath = project.getBasePath();
                        if (hasDdevFolder(basePath) && !deleteDdevFolder(basePath) && !project.isDisposed()) {
                            DdevNotifier.getInstance(project).notifyDeleteDdevFolderFailed();
                        }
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
        final String title = DdevIntegrationBundle.message("ddev.run.createSnapshot");
        Runner.getInstance(project).run(this.createCommandLine(CMD_SNAPSHOT, project), title);
    }

    @Override
    public void restoreSnapshot(@NotNull Project project, @NotNull String snapshotName) {
        requireSnapshotName(snapshotName);
        final String title = DdevIntegrationBundle.message("ddev.run.restoreSnapshot");
        Runner.getInstance(project).run(
                this.createCommandLine(CMD_SNAPSHOT, project).withParameters("restore", snapshotName),
                title,
                () -> this.updateDescription(project)
        );
    }

    @Override
    public void deleteSnapshot(@NotNull Project project, @NotNull String snapshotName) {
        requireSnapshotName(snapshotName);
        final String title = DdevIntegrationBundle.message("ddev.run.deleteSnapshot");
        Runner.getInstance(project).run(
                this.createCommandLine(CMD_SNAPSHOT, project).withParameters(FLAG_CLEANUP, "--name", snapshotName, FLAG_YES),
                title
        );
    }

    @Override
    public void clearSnapshots(@NotNull Project project) {
        final String title = DdevIntegrationBundle.message("ddev.run.clearSnapshots");
        Runner.getInstance(project).run(
                this.createCommandLine(CMD_SNAPSHOT, project).withParameters(FLAG_CLEANUP, FLAG_YES),
                title
        );
    }

    @Override
    public void importDatabase(@NotNull Project project, @NotNull String filePath) {
        final String title = DdevIntegrationBundle.message("ddev.run.importDatabase");
        resolveDatabaseFile(project, filePath, title, WslAware.isWslPath(project.getBasePath()), WslAware::toCommandPath,
                commandPath -> Runner.getInstance(project).runOnSuccess(
                        this.createCommandLine("import-db", project).withParameters("--file=" + commandPath),
                        title,
                        () -> this.updateDescription(project)
                ));
    }

    @Override
    public void exportDatabase(@NotNull Project project, @NotNull String filePath) {
        final String title = DdevIntegrationBundle.message("ddev.run.exportDatabase");
        resolveDatabaseFile(project, filePath, title, WslAware.isWslPath(project.getBasePath()), WslAware::toCommandPath,
                commandPath -> Runner.getInstance(project).run(
                        this.createCommandLine("export-db", project).withParameters("--file=" + commandPath),
                        title
                ));
    }

    @Override
    public void runHostCommand(@NotNull Project project, @NotNull String command) {
        final String title = DdevIntegrationBundle.message("ddev.run.hostCommand", command);
        Runner.getInstance(project).run(this.createCommandLine(command, project), title);
    }

    @Override
    public void installAddOn(@NotNull Project project, @NotNull String addOnName, @Nullable Runnable afterSuccess) {
        final String title = DdevIntegrationBundle.message("ddev.run.installAddOn", addOnName);
        Runner.getInstance(project).runOnSuccess(
                this.createCommandLine("add-on", project).withParameters("get", addOnName),
                title,
                () -> {
                    if (project.isDisposed()) {
                        return;
                    }
                    this.updateDescription(project);
                    if (afterSuccess != null) {
                        afterSuccess.run();
                    }
                }
        );
    }

    private static void requireSnapshotName(@NotNull String snapshotName) {
        if (snapshotName.isBlank() || snapshotName.startsWith("-")) {
            throw new IllegalArgumentException("Snapshot name must not be blank or start with '-': " + snapshotName);
        }
    }

    static void resolveDatabaseFile(@NotNull Project project, @NotNull String filePath,
                                    @NotNull String title, boolean wslProject,
                                    @NotNull BiFunction<String, String, @Nullable String> pathMapper,
                                    @NotNull Consumer<String> onResolved) {
        if (!wslProject) {
            onResolved.accept(filePath);
            return;
        }
        final String basePath = project.getBasePath();
        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            final String[] mappedPath = new String[1];
            ProgressManager.getInstance().runProcess(
                    () -> mappedPath[0] = pathMapper.apply(filePath, basePath),
                    new EmptyProgressIndicator()
            );
            if (project.isDisposed()) {
                return;
            }
            if (mappedPath[0] == null) {
                ApplicationManager.getApplication().invokeLater(() -> {
                    if (!project.isDisposed()) {
                        Messages.showErrorDialog(project, DdevIntegrationBundle.message("database.unmappedFile"), title);
                    }
                }, ModalityState.nonModal());
                return;
            }
            onResolved.accept(mappedPath[0]);
        });
    }

    private static boolean hasDdevFolder(@Nullable String basePath) {
        if (basePath == null || basePath.isBlank()) {
            return false;
        }
        return Files.isDirectory(Path.of(basePath).resolve(".ddev"), LinkOption.NOFOLLOW_LINKS);
    }

    static boolean deleteDdevFolder(@Nullable String basePath) {
        if (basePath == null || basePath.isBlank()) {
            return false;
        }
        final Path ddevDirectory = Path.of(basePath).resolve(".ddev");
        if (!Files.isDirectory(ddevDirectory, LinkOption.NOFOLLOW_LINKS)) {
            return false;
        }
        try (Stream<Path> paths = Files.walk(ddevDirectory)) {
            for (final Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(path);
            }
            return true;
        } catch (IOException exception) {
            LOG.warn("Unable to delete .ddev directory in " + basePath, exception);
            return false;
        } finally {
            LocalFileSystem.getInstance().refreshNioFiles(List.of(ddevDirectory), true, true, null);
        }
    }

    private void openConfig(@NotNull Project project) {
        VirtualFile ddevConfig = DdevConfigLoader.getInstance(project).load();

        if (ddevConfig != null && ddevConfig.exists()) {
            new OpenFileDescriptor(project, ddevConfig).navigate(true);
        }
    }

    private void updateDescription(Project project) {
        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            if (!project.isDisposed()) {
                DdevStateManager.getInstance(project).updateDescription();
            }
        });
    }

    private void updateConfiguration(Project project) {
        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            if (!project.isDisposed()) {
                DdevStateManager.getInstance(project).updateConfiguration();
            }
        });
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
        State state = DdevStateManager.getInstance(project).getState();

        return new PtyCommandLine(List.of(Objects.requireNonNull(state.getDdevBinary()), ddevAction))
                .withInitialRows(30)
                .withInitialColumns(120)
                .withWorkDirectory(DdevProjectRoot.of(project))
                .withCharset(StandardCharsets.UTF_8)
                .withEnvironment("DDEV_NONINTERACTIVE", "true");
    }
}
