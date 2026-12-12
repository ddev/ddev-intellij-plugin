package de.php_perfect.intellij.ddev.run;

import com.intellij.execution.ExecutionException;
import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.execution.configurations.RuntimeConfigurationError;
import com.intellij.execution.configurations.RuntimeConfigurationWarning;
import com.intellij.execution.executors.DefaultRunExecutor;
import com.intellij.execution.process.ProcessOutput;
import com.intellij.execution.wsl.WslPath;
import com.intellij.execution.runners.ExecutionEnvironment;
import com.intellij.execution.runners.ExecutionEnvironmentBuilder;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.testFramework.ServiceContainerUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import de.php_perfect.intellij.ddev.cmd.MockProcessExecutor;
import de.php_perfect.intellij.ddev.cmd.ProcessExecutor;
import de.php_perfect.intellij.ddev.state.DdevStateManager;
import de.php_perfect.intellij.ddev.state.State;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

final class DdevCommandRunConfigurationTest extends BasePlatformTestCase {
    private State state;

    @Override
    @BeforeEach
    protected void setUp() throws Exception {
        super.setUp();
        final DdevStateManager stateManager = Mockito.mock(DdevStateManager.class);
        this.state = Mockito.mock(State.class);
        Mockito.when(stateManager.getState()).thenReturn(this.state);
        Mockito.when(this.state.getDdevBinary()).thenReturn("/usr/local/bin/ddev");
        ServiceContainerUtil.replaceService(this.getProject(), DdevStateManager.class, stateManager, this.getTestRootDisposable());
    }

    @Override
    @AfterEach
    protected void tearDown() throws Exception {
        super.tearDown();
    }

    private void helpFor(String name, String description) {
        final MockProcessExecutor executor = (MockProcessExecutor) ProcessExecutor.getInstance();
        executor.addProcessOutput("/usr/local/bin/ddev help --json-output", new ProcessOutput("""
                {"raw":{"Commands":[{"Name":"%s","Description":"%s"}]}}
                """.formatted(name, description), "", 0, false, false));
    }

    @Test
    void refusesToLaunchAStaleManagedCommandThatNowResolvesToABuiltIn() {
        final DdevCommandRunConfiguration config = createConfig();
        config.setCommand("stop");
        config.setContainer("host");
        config.setManaged(true);
        helpFor("stop", "Stop a project");
        assertThatThrownBy(config::buildCommandLine).isInstanceOf(ExecutionException.class).hasMessageContaining("local DDEV command");
        config.setManaged(false);
        assertThatCode(config::buildCommandLine).doesNotThrowAnyException();
    }

    @Test
    void refusesToGuessWhenHelpIsUnavailable() {
        final DdevCommandRunConfiguration config = createConfig();
        config.setCommand("deploy");
        config.setContainer("host");
        config.setManaged(true);
        final MockProcessExecutor executor = (MockProcessExecutor) ProcessExecutor.getInstance();
        for (ProcessOutput output : java.util.List.of(new ProcessOutput(1),
                new ProcessOutput("{\"raw\":{}}", "", 0, false, false),
                new ProcessOutput("", "", 0, true, false))) {
            executor.addProcessOutput("/usr/local/bin/ddev help --json-output", output);
            assertThatThrownBy(config::buildCommandLine).isInstanceOf(ExecutionException.class)
                    .hasMessageContaining("local DDEV command");
        }
    }

    @Test
    void buildsCommandLineWithArgumentsAndWorkingDirectory() throws Exception {
        final DdevCommandRunConfiguration config = createConfig();
        config.setCommand("deploy");
        config.setArguments("--env production \"my tag\"");
        config.setWorkingDirectory("/tmp/custom-work");
        config.setContainer("host");
        config.setManaged(true);
        helpFor("deploy", "deploy (shell host container command)");

        final GeneralCommandLine cmd = config.buildCommandLine();

        assertThat(cmd.getExePath()).isEqualTo("/usr/local/bin/ddev");
        assertThat(cmd.getParametersList().getList()).containsExactly("deploy", "--env", "production", "my tag");
        assertThat(cmd.getWorkDirectory().getPath()).endsWith("custom-work");
        assertThat(cmd.getEnvironment()).containsEntry("DDEV_NONINTERACTIVE", "true");
        assertThat(config.getContainer()).isEqualTo("host");
        assertThat(config.isManaged()).isTrue();
    }

    @Test
    void validatesEmptyCommandAndMissingBinary() {
        final DdevCommandRunConfiguration config = createConfig();
        assertThatThrownBy(config::checkConfiguration).isInstanceOf(RuntimeConfigurationError.class);
        assertThatThrownBy(config::buildCommandLine).isInstanceOf(ExecutionException.class);

        config.setCommand("lint");
        assertThatCode(config::checkConfiguration).doesNotThrowAnyException();

        Mockito.when(this.state.getDdevBinary()).thenReturn(null);
        assertThatThrownBy(config::checkConfiguration).isInstanceOf(RuntimeConfigurationWarning.class);
        assertThatThrownBy(config::buildCommandLine).isInstanceOf(ExecutionException.class);
    }

    @Test
    void settingsEditorResetsAndAppliesConfiguration() {
        final DdevCommandRunConfiguration config = createConfig();
        config.setCommand("test-suite");
        config.setArguments("--verbose");
        config.setWorkingDirectory("/work/app");

        ApplicationManager.getApplication().invokeAndWait(() -> {
            final DdevCommandSettingsEditor editor = (DdevCommandSettingsEditor) config.getConfigurationEditor();
            try {
                assertThat(editor.getComponent()).isNotNull();
                editor.resetFrom(config);
                assertThat(editor.getCommandField().getText()).isEqualTo("test-suite");
                assertThat(editor.getArgumentsField().getText()).isEqualTo("--verbose");
                assertThat(editor.getWorkingDirectoryField().getText()).isEqualTo("/work/app");

                editor.getCommandField().setText("  lint  ");
                editor.getArgumentsField().setText("  --fix ");
                editor.getWorkingDirectoryField().setText(" /work/other ");
                editor.applyTo(config);
            } catch (Exception exception) {
                throw new RuntimeException(exception);
            } finally {
                com.intellij.openapi.util.Disposer.dispose(editor);
            }
        });

        assertThat(config.getCommand()).isEqualTo("lint");
        assertThat(config.getArguments()).isEqualTo("--fix");
        assertThat(config.getWorkingDirectory()).isEqualTo("/work/other");
    }

    @Test
    void getStateReturnsCommandLineState() {
        final DdevCommandRunConfiguration config = createConfig();
        config.setCommand("lint");
        final ExecutionEnvironment env = ExecutionEnvironmentBuilder
                .create(DefaultRunExecutor.getRunExecutorInstance(), config)
                .build();
        assertThat(config.getState(DefaultRunExecutor.getRunExecutorInstance(), env)).isNotNull();

        final DdevCommandRunConfigurationOptions optsA = new DdevCommandRunConfigurationOptions();
        optsA.setCommand("lint");
        final DdevCommandRunConfigurationOptions optsB = new DdevCommandRunConfigurationOptions();
        optsB.setCommand("lint");
        assertThat(optsA).isEqualTo(optsB).hasSameHashCodeAs(optsB);
    }

    private DdevCommandRunConfiguration createConfig() {
        final DdevCommandConfigurationType type = DdevCommandConfigurationType.getInstance();
        return (DdevCommandRunConfiguration) type.getConfigurationFactories()[0].createTemplateConfiguration(this.getProject());
    }

    @Test
    void neverLaunchesANativeCommandWhenTheDistributionIsUnavailable() {
        final var config = createConfig();
        config.setWorkingDirectory("\\\\wsl$\\Ubuntu\\home\\site");
        config.setCommand("lint");
        try (var path = org.mockito.Mockito.mockStatic(WslPath.class)) {
            path.when(() -> WslPath.parseWindowsUncPath(org.mockito.Mockito.anyString()))
                    .thenReturn(new WslPath("\\\\wsl$\\", "Ubuntu", "/home/site"));
            assertThatThrownBy(config::buildCommandLine).isInstanceOf(ExecutionException.class).hasMessageContaining("WSL");
        }
    }

    @Test
    void preservesRegisteredTabsWhenLaunchingManagedCommands() throws Exception {
        final var config = createConfig();
        config.setManaged(true);
        config.setContainer("host");
        config.setCommand("\ttab-test");
        helpFor("\\ttab-test", "helper (shell host container command)");
        assertThat(config.buildCommandLine().getParametersList().getList()).containsExactly("\ttab-test");
    }
}
