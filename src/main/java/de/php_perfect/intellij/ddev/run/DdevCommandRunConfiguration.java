package de.php_perfect.intellij.ddev.run;

import com.intellij.execution.ExecutionException;
import com.intellij.execution.Executor;
import com.intellij.execution.configurations.CommandLineState;
import com.intellij.execution.configurations.ConfigurationFactory;
import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.execution.configurations.RunConfiguration;
import com.intellij.execution.configurations.RunConfigurationBase;
import com.intellij.execution.configurations.RunProfileState;
import com.intellij.execution.configurations.RuntimeConfigurationError;
import com.intellij.execution.configurations.RuntimeConfigurationException;
import com.intellij.execution.configurations.RuntimeConfigurationWarning;
import com.intellij.execution.process.ColoredProcessHandler;
import com.intellij.execution.process.ProcessHandler;
import com.intellij.execution.process.ProcessTerminatedListener;
import com.intellij.execution.runners.ExecutionEnvironment;
import com.intellij.openapi.options.SettingsEditor;
import com.intellij.openapi.progress.EmptyProgressIndicator;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.project.Project;
import com.intellij.util.execution.ParametersListUtil;
import de.php_perfect.intellij.ddev.DdevIntegrationBundle;
import de.php_perfect.intellij.ddev.cmd.CommandFailedException;
import de.php_perfect.intellij.ddev.cmd.Ddev;
import de.php_perfect.intellij.ddev.cmd.wsl.WslAware;
import de.php_perfect.intellij.ddev.state.DdevStateManager;
import de.php_perfect.intellij.ddev.util.DdevProjectRoot;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

public final class DdevCommandRunConfiguration extends RunConfigurationBase<DdevCommandRunConfigurationOptions> {
    public DdevCommandRunConfiguration(@NotNull Project project, @NotNull ConfigurationFactory factory, @Nullable String name) {
        super(project, factory, name);
    }

    @Override
    protected @NotNull DdevCommandRunConfigurationOptions getOptions() {
        return (DdevCommandRunConfigurationOptions) super.getOptions();
    }

    public @NotNull String getCommand() {
        return this.getOptions().getCommand();
    }

    public void setCommand(@Nullable String command) {
        this.getOptions().setCommand(command);
    }

    public @NotNull String getArguments() {
        return this.getOptions().getArguments();
    }

    public void setArguments(@Nullable String arguments) {
        this.getOptions().setArguments(arguments);
    }

    public @NotNull String getWorkingDirectory() {
        return this.getOptions().getWorkingDirectory();
    }

    public void setWorkingDirectory(@Nullable String workingDirectory) {
        this.getOptions().setWorkingDirectory(workingDirectory);
    }

    public @NotNull String getContainer() {
        return this.getOptions().getContainer();
    }

    public void setContainer(@Nullable String container) {
        this.getOptions().setContainer(container);
    }

    public boolean isManaged() {
        return this.getOptions().isManaged();
    }

    public void setManaged(boolean managed) {
        this.getOptions().setManaged(managed);
    }

    public @NotNull String getManagedCommand() {
        return this.getOptions().getManagedCommand();
    }

    public void setManagedCommand(@Nullable String managedCommand) {
        this.getOptions().setManagedCommand(managedCommand);
    }

    @Override
    public @NotNull SettingsEditor<? extends RunConfiguration> getConfigurationEditor() {
        return new DdevCommandSettingsEditor(this.getProject());
    }

    @Override
    public void checkConfiguration() throws RuntimeConfigurationException {
        if (this.getCommand().isBlank()) {
            throw new RuntimeConfigurationError(
                    DdevIntegrationBundle.message("runConfiguration.ddevCommand.error.emptyCommand"));
        }
        final String ddevBinary = DdevStateManager.getInstance(this.getProject()).getState().getDdevBinary();
        if (ddevBinary == null || ddevBinary.isBlank()) {
            throw new RuntimeConfigurationWarning(
                    DdevIntegrationBundle.message("runConfiguration.ddevCommand.warning.noBinary"));
        }
    }

    @Override
    public @NotNull RunProfileState getState(@NotNull Executor executor, @NotNull ExecutionEnvironment environment) {
        return new CommandLineState(environment) {
            @Override
            protected @NotNull ProcessHandler startProcess() throws ExecutionException {
                final GeneralCommandLine commandLine = DdevCommandRunConfiguration.this.buildCommandLine();
                final ColoredProcessHandler handler = new ColoredProcessHandler(commandLine);
                ProcessTerminatedListener.attach(handler);
                return handler;
            }
        };
    }

    @NotNull GeneralCommandLine buildCommandLine() throws ExecutionException {
        final String ddevBinary = DdevStateManager.getInstance(this.getProject()).getState().getDdevBinary();
        if (ddevBinary == null || ddevBinary.isBlank()) {
            throw new ExecutionException(
                    DdevIntegrationBundle.message("runConfiguration.ddevCommand.warning.noBinary"));
        }

        final String command = this.getCommand().trim();
        if (command.isBlank()) {
            throw new ExecutionException(
                    DdevIntegrationBundle.message("runConfiguration.ddevCommand.error.emptyCommand"));
        }

        final List<String> parts = new ArrayList<>();
        parts.add(ddevBinary);
        parts.add(command);
        final String args = this.getArguments().trim();
        if (!args.isEmpty()) {
            parts.addAll(ParametersListUtil.parse(args));
        }

        final GeneralCommandLine commandLine = new GeneralCommandLine(parts)
                .withCharset(StandardCharsets.UTF_8)
                .withEnvironment("DDEV_NONINTERACTIVE", "true");

        final String workDir = this.getWorkingDirectory().isBlank()
                ? DdevProjectRoot.of(this.getProject())
                : this.getWorkingDirectory().trim();
        if (workDir != null && !workDir.isBlank()) {
            commandLine.withWorkDirectory(workDir);
        }

        // A managed script may have disappeared or lost its name to a built-in since the last scan.
        if (this.isManaged()) {
            try {
                if (workDir == null || workDir.isBlank() || !Ddev.getInstance()
                        .commandHelp(ddevBinary, this.getProject(), workDir).isProjectCommand(command, this.getContainer())) {
                    throw new ExecutionException(DdevIntegrationBundle.message("runConfiguration.ddevCommand.error.notLocal", command));
                }
            } catch (CommandFailedException exception) {
                throw new ExecutionException(DdevIntegrationBundle.message("runConfiguration.ddevCommand.error.notLocal", command), exception);
            }
        }

        final GeneralCommandLine[] patched = new GeneralCommandLine[1];
        ProgressManager.getInstance().runProcess(
                () -> patched[0] = WslAware.patchCommandLine(commandLine),
                new EmptyProgressIndicator()
        );
        return patched[0];
    }
}
