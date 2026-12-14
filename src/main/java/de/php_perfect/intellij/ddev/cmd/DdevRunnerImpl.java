package de.php_perfect.intellij.ddev.cmd;

import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.execution.configurations.PtyCommandLine;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.extensions.ExtensionPointName;
import com.intellij.openapi.fileEditor.OpenFileDescriptor;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.Messages;
import com.intellij.openapi.vfs.VirtualFile;
import de.php_perfect.intellij.ddev.DdevConfigArgumentProvider;
import de.php_perfect.intellij.ddev.DdevIntegrationBundle;
import de.php_perfect.intellij.ddev.cmd.wsl.WslAware;
import de.php_perfect.intellij.ddev.settings.DdevSettingsState;
import de.php_perfect.intellij.ddev.state.DdevConfigLoader;
import de.php_perfect.intellij.ddev.state.DdevStateManager;
import de.php_perfect.intellij.ddev.state.State;
import de.php_perfect.intellij.ddev.util.DdevProjectRoot;
import org.jetbrains.annotations.NotNull;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;
import java.util.function.BinaryOperator;
import java.util.function.Consumer;

public final class DdevRunnerImpl implements DdevRunner {
    private static final ExtensionPointName<DdevConfigArgumentProvider> CONFIG_ARGUMENT_PROVIDER_EP = ExtensionPointName.create("de.php_perfect.intellij.ddev.ddevConfigArgumentProvider");
    private static final String CMD_SNAPSHOT = "snapshot";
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
        runner.run(this.createCommandLine("restart", project), title, () -> this.updateDescription(project));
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
    public void delete(@NotNull Project project, @NotNull String projectName) {
        requireProjectName(projectName);
        final String title = DdevIntegrationBundle.message("ddev.run.delete");
        // Override DDEV's global omit_snapshot_on_delete so the command matches the confirmation message.
        final String snapshotFlag = DdevSettingsState.getInstance(project).omitSnapshotOnDelete
                ? FLAG_OMIT_SNAPSHOT
                : FLAG_OMIT_SNAPSHOT + "=false";
        final GeneralCommandLine commandLine = this.createCommandLine("delete", project)
                .withParameters(FLAG_YES, snapshotFlag, projectName);

        Runner.getInstance(project).run(commandLine, title, () -> this.updateDescription(project));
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
        requireRestoreTarget(snapshotName);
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
        final State state = DdevStateManager.getInstance(project).getState();
        if (!DatabaseDumpFormat.isSupportedImportFile(filePath, state.getDdevVersion())) {
            throw new IllegalArgumentException("Unsupported database import file: " + filePath);
        }
        final String title = DdevIntegrationBundle.message("ddev.run.importDatabase");
        resolveDatabaseFile(project, filePath, title, WslAware.isWslPath(project.getBasePath()), WslAware::toCommandPath,
                commandPath -> Runner.getInstance(project).run(
                        this.createCommandLine("import-db", project).withParameters("--file=" + commandPath),
                        title,
                        () -> this.updateDescription(project)
                ));
    }

    @Override
    public void exportDatabase(@NotNull Project project, @NotNull String filePath) {
        final State state = DdevStateManager.getInstance(project).getState();
        final String compressionFlag = DatabaseDumpFormat.exportCompressionFlag(filePath, state.getDdevVersion());
        if (compressionFlag == null) {
            throw new IllegalArgumentException("Unsupported database export file: " + filePath);
        }
        final String title = DdevIntegrationBundle.message("ddev.run.exportDatabase");
        resolveDatabaseFile(project, filePath, title, WslAware.isWslPath(project.getBasePath()), WslAware::toCommandPath,
                commandPath -> Runner.getInstance(project).run(
                        this.createCommandLine("export-db", project).withParameters(compressionFlag, "--file=" + commandPath),
                        title
                ));
    }

    private static void requireProjectName(@NotNull String projectName) {
        if (projectName.isBlank() || projectName.startsWith("-") || projectName.chars().anyMatch(Character::isWhitespace)) {
            throw new IllegalArgumentException("Unsafe DDEV project name: " + projectName);
        }
    }

    private static void requireSnapshotName(@NotNull String snapshotName) {
        if (!Snapshot.isSafeSnapshotName(snapshotName)) {
            throw new IllegalArgumentException("Unsafe snapshot name: " + snapshotName);
        }
    }

    private static void requireRestoreTarget(@NotNull String target) {
        if (!Snapshot.isSafeRestoreTarget(target)) {
            throw new IllegalArgumentException("Unsafe snapshot restore target: " + target);
        }
    }

    static void resolveDatabaseFile(@NotNull Project project, @NotNull String filePath,
                                    @NotNull String title, boolean wslProject,
                                    @NotNull BinaryOperator<String> pathMapper,
                                    @NotNull Consumer<String> onResolved) {
        if (!wslProject) {
            onResolved.accept(filePath);
            return;
        }
        WslAware.mapCommandPathAsync(filePath, project.getBasePath(), pathMapper, mappedPath -> {
            if (project.isDisposed()) {
                return;
            }
            if (mappedPath == null) {
                Messages.showErrorDialog(project, DdevIntegrationBundle.message("database.unmappedFile"), title);
                return;
            }
            onResolved.accept(mappedPath);
        });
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
