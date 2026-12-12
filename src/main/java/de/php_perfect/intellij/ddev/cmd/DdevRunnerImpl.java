package de.php_perfect.intellij.ddev.cmd;

import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.execution.configurations.PtyCommandLine;
import com.intellij.execution.process.ProcessHandler;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.extensions.ExtensionPointName;
import com.intellij.openapi.fileEditor.OpenFileDescriptor;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import de.php_perfect.intellij.ddev.DdevConfigArgumentProvider;
import de.php_perfect.intellij.ddev.DdevIntegrationBundle;
import de.php_perfect.intellij.ddev.settings.DdevSettingsState;
import de.php_perfect.intellij.ddev.state.DdevConfigLoader;
import de.php_perfect.intellij.ddev.state.DdevStateManager;
import de.php_perfect.intellij.ddev.util.DdevProjectRoot;
import de.php_perfect.intellij.ddev.version.Version;
import de.php_perfect.intellij.ddev.state.State;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;

public final class DdevRunnerImpl implements DdevRunner {
    // `ddev share --provider=<name>` was introduced in DDEV v1.25.0.
    public static final @NotNull Version SHARE_PROVIDER_MIN_VERSION = new Version("1.25.0");

    public static boolean supportsShareProvider(@NotNull Project project) {
        final Version version = DdevStateManager.getInstance(project).getState().getDdevVersion();
        return version != null && version.compareTo(SHARE_PROVIDER_MIN_VERSION) >= 0;
    }
    private static final ExtensionPointName<DdevConfigArgumentProvider> CONFIG_ARGUMENT_PROVIDER_EP = ExtensionPointName.create("de.php_perfect.intellij.ddev.ddevConfigArgumentProvider");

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
        this.share(project, null, null);
    }

    @Override
    public void share(@NotNull Project project, @Nullable String workingDirectory, @Nullable String provider) {
        final String title = DdevIntegrationBundle.message("ddev.run.share");
        final Runner runner = Runner.getInstance(project);
        final ShareManager shareManager = ShareManager.getInstance(project);
        final AtomicReference<ProcessHandler> shareProcess = new AtomicReference<>();
        final String configuredProvider = DdevSettingsState.getInstance(project).defaultShareProvider;
        final String effectiveProvider = resolveShareProvider(provider, configuredProvider);
        final String root = workingDirectory != null ? workingDirectory : DdevProjectRoot.of(project);
        final GeneralCommandLine commandLine = this.createCommandLine("share", project, root);
        if (effectiveProvider != null && supportsShareProvider(project)) {
            commandLine.addParameter("--provider=" + effectiveProvider);
        }
        runner.run(commandLine, title, () -> {
            final ProcessHandler processHandler = shareProcess.get();
            if (processHandler != null) {
                shareManager.stopSharing(processHandler);
            }
        }, processHandler -> {
            shareProcess.set(processHandler);
            shareManager.setShareProcessHandler(processHandler, root);
        });
    }

    @Override
    public void stopShare(@NotNull Project project) {
        ShareManager.getInstance(project).stopSharing();
    }

    private static @Nullable String resolveShareProvider(@Nullable String explicitProvider, @NotNull String configuredProvider) {
        if (explicitProvider != null) {
            return explicitProvider;
        }
        return configuredProvider.isBlank() ? null : configuredProvider;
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
