package de.php_perfect.intellij.ddev.cmd;

import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.execution.configurations.PtyCommandLine;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.extensions.ExtensionPointName;
import com.intellij.openapi.fileEditor.OpenFileDescriptor;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import de.php_perfect.intellij.ddev.DdevConfigArgumentProvider;
import de.php_perfect.intellij.ddev.DdevIntegrationBundle;
import de.php_perfect.intellij.ddev.state.DdevConfigLoader;
import de.php_perfect.intellij.ddev.state.DdevStateManager;
import de.php_perfect.intellij.ddev.state.State;
import de.php_perfect.intellij.ddev.util.DdevProjectRoot;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

public final class DdevRunnerImpl implements DdevRunner {
    private static final ExtensionPointName<DdevConfigArgumentProvider> CONFIG_ARGUMENT_PROVIDER_EP = ExtensionPointName.create("de.php_perfect.intellij.ddev.ddevConfigArgumentProvider");
    private static final String CMD_SNAPSHOT = "snapshot";
    private static final String FLAG_YES = "--yes";
    private static final String FLAG_CLEANUP = "--cleanup";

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
        runner.run(this.createCommandLine("stop", project), title, () -> this.updateDescription(project));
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
        runner.run(this.createCommandLine("delete", project), title, () -> this.updateDescription(project));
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
        final String title = DdevIntegrationBundle.message("ddev.run.restoreSnapshot");
        Runner.getInstance(project).run(
                this.createCommandLine(CMD_SNAPSHOT, project).withParameters("restore", snapshotName),
                title,
                () -> this.updateDescription(project)
        );
    }

    @Override
    public void deleteSnapshot(@NotNull Project project, @NotNull String snapshotName) {
        final String title = DdevIntegrationBundle.message("ddev.run.deleteSnapshot");
        Runner.getInstance(project).run(
                this.createCommandLine(CMD_SNAPSHOT, project).withParameters(FLAG_CLEANUP, "--name=" + snapshotName, FLAG_YES),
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
        Runner.getInstance(project).run(
                this.createCommandLine("import-db", project).withParameters("--file=" + filePath),
                title,
                () -> this.updateDescription(project)
        );
    }

    @Override
    public void exportDatabase(@NotNull Project project, @NotNull String filePath) {
        final String title = DdevIntegrationBundle.message("ddev.run.exportDatabase");
        final GeneralCommandLine commandLine = this.createCommandLine("export-db", project);
        final String compressionFlag = exportCompressionFlag(filePath);
        if (compressionFlag != null) {
            commandLine.addParameters(compressionFlag);
        }
        commandLine.addParameters("--file=" + filePath);
        Runner.getInstance(project).run(commandLine, title);
    }

    private static @Nullable String exportCompressionFlag(@NotNull String filePath) {
        final String lower = filePath.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".sql") || lower.endsWith(".mysql")) {
            return "--gzip=false";
        }
        if (lower.endsWith(".bz2")) {
            return "--bzip2";
        }
        if (lower.endsWith(".xz")) {
            return "--xz";
        }
        return null;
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
