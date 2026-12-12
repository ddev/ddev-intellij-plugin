package de.php_perfect.intellij.ddev.run;

import com.intellij.execution.RunManager;
import com.intellij.execution.RunnerAndConfigurationSettings;
import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.execution.process.ProcessOutput;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.testFramework.ServiceContainerUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import de.php_perfect.intellij.ddev.actions.DdevStateStub;
import de.php_perfect.intellij.ddev.cmd.ProcessExecutor;
import de.php_perfect.intellij.ddev.settings.DdevSettingsState;
import de.php_perfect.intellij.ddev.state.State;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.mockito.Mockito;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.List;
import java.util.Objects;

import static org.assertj.core.api.Assertions.assertThat;

final class DdevRunConfigurationManagerTest extends BasePlatformTestCase {
    private boolean originalAutoConfigure;
    private Path commandsDir;

    @Override
    @BeforeEach
    protected void setUp() throws Exception {
        super.setUp();
        final DdevSettingsState settings = DdevSettingsState.getInstance(this.getProject());
        this.originalAutoConfigure = settings.autoConfigureRunConfigurations;
        settings.autoConfigureRunConfigurations = true;

        final Path basePath = Path.of(Objects.requireNonNull(this.getProject().getBasePath()));
        this.commandsDir = basePath.resolve(".ddev/commands");
        final ProcessExecutor executor = Mockito.mock(ProcessExecutor.class);
        Mockito.when(executor.executeCommandLine(Mockito.any(), Mockito.anyInt(), Mockito.eq(false)))
                .thenAnswer(invocation -> {
                    final GeneralCommandLine command = invocation.getArgument(0);
                    assertThat(command.getCommandLineString()).isEqualTo("ddev help --json-output");
                    assertThat(command.getWorkDirectory().toPath()).isEqualTo(basePath);
                    return new ProcessOutput("""
                            {"raw":{"Commands":[{"Name":"lint","Description":"lint (shell web container command)"},{"Name":"deploy","Description":"deploy (shell host container command)"},{"Name":"pretty-name","Description":"first (shell host container command)"},{"Name":"second","Description":"second (shell host container command)"}]}}
                            """, "", 0, false, false);
                });
        ServiceContainerUtil.replaceService(ApplicationManager.getApplication(), ProcessExecutor.class, executor, getTestRootDisposable());
        cleanUpRunConfigurations();
        resetDismissedCommands();
    }

    @Override
    @AfterEach
    protected void tearDown() throws Exception {
        try {
            cleanUpRunConfigurations();
            resetDismissedCommands();
            deleteRecursively(this.commandsDir);
            Files.deleteIfExists(this.commandsDir.getParent().resolve("config.yaml"));
            DdevSettingsState.getInstance(this.getProject()).autoConfigureRunConfigurations = this.originalAutoConfigure;
        } finally {
            super.tearDown();
        }
    }

    @Test
    void syncRegistersUpdatesAndRemovesManagedCustomCommandConfigurations() throws Exception {
        final Path hostDir = Files.createDirectories(this.commandsDir.resolve("host"));
        final Path webDir = Files.createDirectories(this.commandsDir.resolve("web"));
        Files.writeString(hostDir.resolve("deploy"), "#!/bin/bash\n");
        Files.writeString(webDir.resolve("lint"), "#!/bin/bash\n");

        // User-created unmanaged configuration with same command should not be overwritten or duplicated.
        final RunManager runManager = RunManager.getInstance(this.getProject());
        final DdevCommandConfigurationType type = DdevCommandConfigurationType.getInstance();
        final RunnerAndConfigurationSettings userSettings = runManager.createConfiguration("My Deploy", type.getConfigurationFactories()[0]);
        final DdevCommandRunConfiguration userConfig = (DdevCommandRunConfiguration) userSettings.getConfiguration();
        userConfig.setCommand("deploy");
        userConfig.setArguments("--custom");
        runManager.addConfiguration(userSettings);

        final State state = configuredState("php");
        final AutoConfigureRunConfigurationsListener listener = new AutoConfigureRunConfigurationsListener(this.getProject());
        listener.onStateInitialized(state);

        List<RunnerAndConfigurationSettings> configs = runManager.getConfigurationSettingsList(type);
        assertThat(configs).hasSize(2);
        final RunnerAndConfigurationSettings managedLint = configs.stream()
                .filter(s -> ((DdevCommandRunConfiguration) s.getConfiguration()).isManaged())
                .findFirst().orElseThrow();
        assertThat(managedLint.getName()).isEqualTo("DDEV: lint");
        assertThat(managedLint.getFolderName()).isEqualTo("DDEV");
        final DdevCommandRunConfiguration lintCfg = (DdevCommandRunConfiguration) managedLint.getConfiguration();
        assertThat(lintCfg.getCommand()).isEqualTo("lint");
        assertThat(lintCfg.getContainer()).isEqualTo("web");

        // User edits arguments on managed config -> preserved on re-sync.
        lintCfg.setArguments("--fix");
        listener.onDdevChanged(state);
        assertThat(lintCfg.getArguments()).isEqualTo("--fix");

        // Deleting the script removes the managed config while leaving the user config intact.
        Files.deleteIfExists(webDir.resolve("lint"));
        listener.onDdevChanged(state);

        configs = runManager.getConfigurationSettingsList(type);
        assertThat(configs).containsExactly(userSettings);
    }

    @Test
    void commandChangesRescanWithoutAStateChangeAndPreserveUserArguments() throws Exception {
        final State state = configuredState("php");
        DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, null);
        final DdevRunConfigurationManager manager = DdevRunConfigurationManager.getInstance(getProject());
        manager.sync(state);
        final RunManager runs = RunManager.getInstance(getProject());
        final Path dir = Files.createDirectories(this.commandsDir.resolve("host"));
        final VirtualFile commands = Objects.requireNonNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(dir));
        ReadAction.run(() -> commands.getChildren());
        final Path script = Files.writeString(dir.resolve("first"), "## Usage: pretty-name [args]\n");
        commands.refresh(false, false);
        Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> runs.findConfigurationByName("DDEV: pretty-name") != null);
        final RunnerAndConfigurationSettings original = Objects.requireNonNull(runs.findConfigurationByName("DDEV: pretty-name"));
        final DdevCommandRunConfiguration config = (DdevCommandRunConfiguration) original.getConfiguration();
        config.setArguments("--keep");
        Files.move(script, dir.resolve("renamed"));
        final Path other = Files.writeString(dir.resolve("second"), "#!/bin/bash\n");
        commands.refresh(false, false);
        Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> runs.findConfigurationByName("DDEV: second") != null);
        assertThat(runs.findConfigurationByName("DDEV: pretty-name")).isSameAs(original);
        assertThat(config.getArguments()).isEqualTo("--keep");

        Files.delete(other);
        commands.refresh(false, false);
        Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> runs.findConfigurationByName("DDEV: second") == null);
    }

    @Test
    void syncSkipsWhenDisabledOrUnconfigured() throws Exception {
        final Path webDir = Files.createDirectories(this.commandsDir.resolve("web"));
        Files.writeString(webDir.resolve("lint"), "#!/bin/bash\n");

        final DdevRunConfigurationManager manager = DdevRunConfigurationManager.getInstance(this.getProject());
        final State unconfigured = Mockito.mock(State.class);
        Mockito.when(unconfigured.isConfigured()).thenReturn(false);
        manager.sync(unconfigured);

        DdevSettingsState.getInstance(this.getProject()).autoConfigureRunConfigurations = false;
        manager.sync(configuredState("php"));

        final RunManager runManager = RunManager.getInstance(this.getProject());
        assertThat(runManager.getConfigurationSettingsList(DdevCommandConfigurationType.getInstance())).isEmpty();
    }

    @Test
    @DisabledOnOs(OS.WINDOWS)
    void syncPreservesManagedConfigurationsWhenScanFails() throws Exception {
        final Path webDir = Files.createDirectories(this.commandsDir.resolve("web"));
        Files.writeString(webDir.resolve("lint"), "#!/bin/bash\n");

        final State state = configuredState("php");
        final DdevRunConfigurationManager manager = DdevRunConfigurationManager.getInstance(this.getProject());
        manager.sync(state);

        final RunManager runManager = RunManager.getInstance(this.getProject());
        final DdevCommandConfigurationType type = DdevCommandConfigurationType.getInstance();
        assertThat(runManager.getConfigurationSettingsList(type)).hasSize(1);

        Files.setPosixFilePermissions(webDir, PosixFilePermissions.fromString("---------"));
        try {
            Assumptions.assumeFalse(Files.isReadable(webDir), "Running with elevated privileges that bypass chmod 000");
            manager.sync(state);
            assertThat(runManager.getConfigurationSettingsList(type))
                    .extracting(RunnerAndConfigurationSettings::getName)
                    .containsExactly("DDEV: lint");
        } finally {
            Files.setPosixFilePermissions(webDir, PosixFilePermissions.fromString("rwx------"));
        }
    }

    @Test
    void deletedManagedConfigurationIsNotRecreatedOnNextSync() throws Exception {
        final Path webDir = Files.createDirectories(this.commandsDir.resolve("web"));
        Files.writeString(webDir.resolve("lint"), "#!/bin/bash\n");

        final State state = configuredState("php");
        final DdevRunConfigurationManager manager = DdevRunConfigurationManager.getInstance(this.getProject());
        manager.sync(state);

        final RunManager runManager = RunManager.getInstance(this.getProject());
        final DdevCommandConfigurationType type = DdevCommandConfigurationType.getInstance();
        final RunnerAndConfigurationSettings managed = runManager.getConfigurationSettingsList(type).getFirst();
        runManager.removeConfiguration(managed);

        manager.sync(state);
        assertThat(runManager.getConfigurationSettingsList(type)).isEmpty();
    }

    @Test
    void userCopyOfManagedConfigurationIsPreservedAndUnmarked() throws Exception {
        final Path webDir = Files.createDirectories(this.commandsDir.resolve("web"));
        Files.writeString(webDir.resolve("lint"), "#!/bin/bash\n");

        final State state = configuredState("php");
        final DdevRunConfigurationManager manager = DdevRunConfigurationManager.getInstance(this.getProject());
        manager.sync(state);

        final RunManager runManager = RunManager.getInstance(this.getProject());
        final DdevCommandConfigurationType type = DdevCommandConfigurationType.getInstance();
        final RunnerAndConfigurationSettings copy = runManager.createConfiguration("DDEV: lint (1)",
                type.getConfigurationFactories()[0]);
        final DdevCommandRunConfiguration copyConfig = (DdevCommandRunConfiguration) copy.getConfiguration();
        copyConfig.setCommand("lint");
        copyConfig.setArguments("--verbose");
        copyConfig.setManaged(true);
        copyConfig.setManagedCommand("lint");
        runManager.addConfiguration(copy);

        manager.sync(state);
        assertThat(runManager.getConfigurationSettingsList(type))
                .extracting(RunnerAndConfigurationSettings::getName)
                .containsExactlyInAnyOrder("DDEV: lint", "DDEV: lint (1)");
        assertThat(copyConfig.isManaged()).isFalse();

        // Removing the script deletes only the managed config and keeps the user's copy.
        Files.deleteIfExists(webDir.resolve("lint"));
        manager.sync(state);
        assertThat(runManager.getConfigurationSettingsList(type))
                .extracting(RunnerAndConfigurationSettings::getName)
                .containsExactly("DDEV: lint (1)");
    }

    @Test
    void retargetedManagedConfigurationIsNotOverwrittenOrRemoved() throws Exception {
        final Path webDir = Files.createDirectories(this.commandsDir.resolve("web"));
        Files.writeString(webDir.resolve("lint"), "#!/bin/bash\n");

        final State state = configuredState("php");
        final DdevRunConfigurationManager manager = DdevRunConfigurationManager.getInstance(this.getProject());
        manager.sync(state);

        final RunManager runManager = RunManager.getInstance(this.getProject());
        final DdevCommandConfigurationType type = DdevCommandConfigurationType.getInstance();
        final RunnerAndConfigurationSettings settings = runManager.getConfigurationSettingsList(type).getFirst();
        final DdevCommandRunConfiguration config = (DdevCommandRunConfiguration) settings.getConfiguration();
        config.setCommand("phpstan");
        config.setArguments("analyse");

        manager.sync(state);
        assertThat(runManager.getConfigurationSettingsList(type)).containsExactly(settings);
        assertThat(config.getCommand()).isEqualTo("phpstan");
        assertThat(config.getArguments()).isEqualTo("analyse");
        assertThat(config.isManaged()).isFalse();
    }

    private State configuredState(String projectType) throws Exception {
        final Path configPath = this.commandsDir.getParent().resolve("config.yaml");
        Files.createDirectories(configPath.getParent());
        Files.writeString(configPath, "name: site\ntype: '" + projectType + "' # comment\n");
        final State state = Mockito.mock(State.class);
        Mockito.when(state.isConfigured()).thenReturn(true);
        Mockito.when(state.getDdevBinary()).thenReturn("ddev");
        return state;
    }

    private void cleanUpRunConfigurations() {
        final RunManager runManager = RunManager.getInstance(this.getProject());
        final DdevCommandConfigurationType type = DdevCommandConfigurationType.getInstance();
        for (final RunnerAndConfigurationSettings settings : List.copyOf(runManager.getConfigurationSettingsList(type))) {
            runManager.removeConfiguration(settings);
        }
    }

    private void resetDismissedCommands() {
        if (DdevRunConfigurationManager.getInstance(this.getProject()) instanceof DdevRunConfigurationManagerImpl impl) {
            impl.resetDismissedCommands();
        }
    }

    private static void deleteRecursively(Path root) throws Exception {
        if (root == null || !Files.exists(root)) {
            return;
        }
        try (var stream = Files.walk(root)) {
            for (final Path path : stream.sorted(java.util.Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        }
    }

    @Test
    void incompleteHelpNeverRemovesAnExistingRunConfiguration() throws Exception {
        final Path webDir = Files.createDirectories(this.commandsDir.resolve("web"));
        Files.writeString(webDir.resolve("lint"), "#!/bin/bash\n");
        final var manager = DdevRunConfigurationManager.getInstance(getProject());
        final var state = configuredState("php");
        manager.sync(state);
        final var runs = RunManager.getInstance(getProject());
        final var original = runs.findConfigurationByName("DDEV: lint");
        assertThat(original).isNotNull();
        final var executor = ProcessExecutor.getInstance();
        for (String entries : java.util.List.of("[]", "[null]", "[{\"Name\":\"lint\"}]")) {
            Mockito.doReturn(new ProcessOutput("{\"raw\":{\"Commands\":" + entries + "}}", "", 0, false, false))
                    .when(executor).executeCommandLine(Mockito.any(), Mockito.anyInt(), Mockito.eq(false));
            manager.sync(state);
            assertThat(runs.findConfigurationByName("DDEV: lint")).isSameAs(original);
        }
    }

    @Test
    void turningOffSyncWhileHelpRunsPreventsLateConfigurationChanges() throws Exception {
        final Path webDir = Files.createDirectories(this.commandsDir.resolve("web"));
        Files.writeString(webDir.resolve("lint"), "#!/bin/bash\n");
        Mockito.doAnswer(invocation -> {
            DdevSettingsState.getInstance(getProject()).autoConfigureRunConfigurations = false;
            return new ProcessOutput("""
                    {"raw":{"Commands":[{"Name":"lint","Description":"lint (shell web container command)"}]}}
                    """, "", 0, false, false);
        }).when(ProcessExecutor.getInstance()).executeCommandLine(Mockito.any(), Mockito.anyInt(), Mockito.eq(false));
        DdevRunConfigurationManager.getInstance(getProject()).sync(configuredState("php"));
        assertThat(RunManager.getInstance(getProject()).findConfigurationByName("DDEV: lint")).isNull();
    }
}
