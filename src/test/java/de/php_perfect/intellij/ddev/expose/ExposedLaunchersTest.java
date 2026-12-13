package de.php_perfect.intellij.ddev.expose;

import com.intellij.execution.ExecutionException;
import com.intellij.execution.process.ProcessOutput;
import com.intellij.execution.wsl.WSLDistribution;
import com.intellij.execution.wsl.WslPath;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import de.php_perfect.intellij.ddev.actions.DdevStateStub;
import de.php_perfect.intellij.ddev.cmd.Description;
import de.php_perfect.intellij.ddev.cmd.MockProcessExecutor;
import de.php_perfect.intellij.ddev.cmd.ProcessExecutor;
import de.php_perfect.intellij.ddev.settings.DdevApplicationSettings;
import de.php_perfect.intellij.ddev.settings.DdevWorkspaceSettings;
import de.php_perfect.intellij.ddev.state.DdevConfigLoader;
import de.php_perfect.intellij.ddev.state.MockDdevConfigLoader;
import de.php_perfect.intellij.ddev.state.State;
import de.php_perfect.intellij.ddev.version.Version;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

final class ExposedLaunchersTest extends BasePlatformTestCase {
    @Override
    @BeforeEach
    protected void setUp() throws Exception {
        super.setUp();
        DdevWorkspaceSettings.getInstance(getProject()).exposedCommands = new ArrayList<>();
        DdevApplicationSettings.getInstance().exposedCommands = new ArrayList<>();
        ((MockDdevConfigLoader) DdevConfigLoader.getInstance(getProject())).setExists(false);
    }

    @Override
    @AfterEach
    protected void tearDown() throws Exception {
        DdevWorkspaceSettings.getInstance(getProject()).exposedCommands = new ArrayList<>();
        DdevApplicationSettings.getInstance().exposedCommands = new ArrayList<>();
        ((MockDdevConfigLoader) DdevConfigLoader.getInstance(getProject())).setExists(false);
        super.tearDown();
    }

    @Test
    void returnsNullWhenNothingIsExposed() {
        DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, null);

        assertThat(ExposedLaunchers.prepare(getProject())).isNull();
    }

    @Test
    void returnsNullWhenProjectIsNotConfigured() {
        DdevWorkspaceSettings.getInstance(getProject()).exposedCommands = new ArrayList<>(List.of("wp"));
        DdevStateStub.install(getProject(), getTestRootDisposable(), true, false, null);

        assertThat(ExposedLaunchers.prepare(getProject())).isNull();
    }

    @Test
    void returnsNullWhenDdevBinaryIsMissingAfterInitialization() {
        DdevWorkspaceSettings.getInstance(getProject()).exposedCommands = new ArrayList<>(List.of("wp"));
        final State state = DdevStateStub.install(getProject(), getTestRootDisposable(), false, true, null).getState();
        Mockito.when(state.isBinaryConfigured()).thenReturn(false);
        Mockito.when(state.getDdevBinary()).thenReturn("");

        assertThat(ExposedLaunchers.prepare(getProject())).isNull();
    }

    @Test
    void preparesLaunchersDuringColdStartBeforeStateInitializes() throws Exception {
        DdevWorkspaceSettings.getInstance(getProject()).exposedCommands = new ArrayList<>(List.of("wp"));
        ((MockDdevConfigLoader) DdevConfigLoader.getInstance(getProject())).setExists(true);
        final State state = DdevStateStub.install(getProject(), getTestRootDisposable(), false, false, null).getState();
        Mockito.when(state.isBinaryConfigured()).thenReturn(false);
        Mockito.when(state.getDdevBinary()).thenReturn(null);

        final String dir = ExposedLaunchers.prepare(getProject());

        assertThat(dir).isNotNull();
        final Path launcher = Path.of(dir, "wp");
        assertThat(launcher).exists();
        final String content = Files.readString(launcher);
        assertThat(content).contains("ddev='ddev'").doesNotContain("project=''");
    }

    @Test
    void preparesLaunchersWithQuietFlagForModernDdev() throws Exception {
        DdevWorkspaceSettings.getInstance(getProject()).exposedCommands = new ArrayList<>(List.of("wp"));
        final Description description = Description.builder().name("my-site").build();
        final State state = DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.RUNNING).getState();
        Mockito.when(state.getDescription()).thenReturn(description);
        Mockito.when(state.getDdevBinary()).thenReturn("/usr/local/bin/ddev");
        Mockito.when(state.getDdevVersion()).thenReturn(new Version("1.24.7"));

        final String dir = ExposedLaunchers.prepare(getProject());

        assertThat(dir).isNotNull();
        final Path launcher = Path.of(dir, "wp");
        assertThat(launcher).exists();
        assertThat(Files.readString(launcher))
                .contains("project='my-site'", "exec --quiet --raw", "ddev='/usr/local/bin/ddev'");

        // Clearing all exposed commands removes stale launchers from disk.
        DdevWorkspaceSettings.getInstance(getProject()).exposedCommands = new ArrayList<>();
        assertThat(ExposedLaunchers.prepare(getProject())).isNull();
        assertThat(launcher).doesNotExist();
    }

    @Test
    void resolvesWslLauncherDirectoryUnderUserHomeCacheNotTmp() {
        final WSLDistribution distribution = Mockito.mock(WSLDistribution.class);
        Mockito.when(distribution.getUserHome()).thenReturn("/home/alice");
        final String expectedLinuxDir = "/home/alice/.cache/ddev-intellij-plugin/exposed/" + getProject().getLocationHash();
        Mockito.when(distribution.getWindowsPath(expectedLinuxDir))
                .thenReturn("\\\\wsl.localhost\\Ubuntu\\home\\alice\\.cache\\ddev-intellij-plugin\\exposed\\" + getProject().getLocationHash());
        final WslPath wslProject = Mockito.mock(WslPath.class);
        Mockito.when(wslProject.getDistribution()).thenReturn(distribution);

        final String dir = ExposedLaunchers.resolveLauncherDirectory(getProject(), wslProject);

        assertThat(dir).isNotNull().doesNotContain("\\tmp\\").contains("\\.cache\\ddev-intellij-plugin\\exposed\\");
    }

    @Test
    void readsProjectNameFromDdevConfigAndOverrides(@TempDir Path root) throws Exception {
        final Path ddevDir = Files.createDirectories(root.resolve(".ddev"));
        Files.writeString(ddevDir.resolve("config.yaml"), "name: base-site # comment\ntype: php\n");
        Files.writeString(ddevDir.resolve("config.local.yaml"), "name: \"override-site\"\n");

        assertThat(ExposedLaunchers.readProjectNameFromConfig(root.toString())).isEqualTo("override-site");
    }

    @Test
    void handlesProjectNameFallbacksAndWslHomeEdgeCases(@TempDir Path root) throws Exception {
        assertThat(ExposedLaunchers.readProjectNameFromConfig(root.toString())).isNull();
        assertThat(ExposedLaunchers.readProjectNameFromConfig("bad\0path")).isNull();

        final Path ddevDir = Files.createDirectories(root.resolve(".ddev"));
        Files.writeString(ddevDir.resolve("config.yaml"), "  name: indented\nname: # commented\nname: 'single-site'\n");
        final State emptyState = Mockito.mock(State.class);
        assertThat(ExposedLaunchers.resolveProjectName(emptyState, root.toString())).isEqualTo("single-site");
        assertThat(ExposedLaunchers.resolveProjectName(emptyState, "bad\0path")).isEmpty();

        final Path emptyQuotedRoot = Files.createDirectories(root.resolve("empty-quoted"));
        final Path emptyQuotedDdev = Files.createDirectories(emptyQuotedRoot.resolve(".ddev"));
        Files.writeString(emptyQuotedDdev.resolve("config.yaml"), "name: \"\"\n");
        assertThat(ExposedLaunchers.readProjectNameFromConfig(emptyQuotedRoot.toString())).isNull();
        assertThat(ExposedLaunchers.resolveProjectName(emptyState, emptyQuotedRoot.toString())).isEqualTo("empty-quoted");

        Files.writeString(emptyQuotedDdev.resolve("config.yaml"), "name: ''\n");
        assertThat(ExposedLaunchers.readProjectNameFromConfig(emptyQuotedRoot.toString())).isNull();

        final WSLDistribution nullHomeDist = Mockito.mock(WSLDistribution.class);
        Mockito.when(nullHomeDist.getUserHome()).thenReturn(null);
        final WslPath nullHomeWsl = Mockito.mock(WslPath.class);
        Mockito.when(nullHomeWsl.getDistribution()).thenReturn(nullHomeDist);
        assertThat(ExposedLaunchers.resolveLauncherDirectory(getProject(), nullHomeWsl)).isNull();

        final WSLDistribution trailingSlashDist = Mockito.mock(WSLDistribution.class);
        Mockito.when(trailingSlashDist.getUserHome()).thenReturn("/home/bob/");
        final String expectedLinuxDir = "/home/bob/.cache/ddev-intellij-plugin/exposed/" + getProject().getLocationHash();
        Mockito.when(trailingSlashDist.getWindowsPath(expectedLinuxDir)).thenReturn("\\\\wsl$\\Ubuntu" + expectedLinuxDir.replace('/', '\\'));
        final WslPath trailingSlashWsl = Mockito.mock(WslPath.class);
        Mockito.when(trailingSlashWsl.getDistribution()).thenReturn(trailingSlashDist);
        assertThat(ExposedLaunchers.resolveLauncherDirectory(getProject(), trailingSlashWsl))
                .isEqualTo("\\\\wsl$\\Ubuntu" + expectedLinuxDir.replace('/', '\\'));
    }

    @Test
    void workspaceSettingsPersistsAndNormalizesExposedCommands() {
        final DdevWorkspaceSettings stored = new DdevWorkspaceSettings();
        stored.exposedCommands = new ArrayList<>(List.of("wp", "drush"));
        final DdevWorkspaceSettings loaded = new DdevWorkspaceSettings();
        loaded.loadState(stored);
        assertThat(loaded.getState()).isSameAs(loaded);
        assertThat(loaded.exposedCommands).containsExactly("wp", "drush");

        final DdevWorkspaceSettings withNull = new DdevWorkspaceSettings();
        withNull.exposedCommands = null;
        loaded.loadState(withNull);
        assertThat(loaded.exposedCommands).isEmpty();
    }

    @Test
    void preparesLaunchersWithoutQuietFlagForOlderDdev() throws Exception {
        DdevApplicationSettings.getInstance().exposedCommands = new ArrayList<>(List.of("drush"));
        final State state = DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, null).getState();
        Mockito.when(state.getDdevBinary()).thenReturn("/usr/local/bin/ddev");
        Mockito.when(state.getDdevVersion()).thenReturn(new Version("1.24.6"));

        final String dir = ExposedLaunchers.prepare(getProject());

        assertThat(dir).isNotNull();
        final Path launcher = Path.of(dir, "drush");
        assertThat(launcher).exists();
        assertThat(Files.readString(launcher))
                .doesNotContain("--quiet")
                .contains("command='drush'");
    }

    @Test
    void makeExecutableInWslRunsChmodAndHandlesFailures() {
        final MockProcessExecutor executor = (MockProcessExecutor) ApplicationManager.getApplication().getService(ProcessExecutor.class);
        final String wslLauncher = "\\\\wsl.localhost\\Ubuntu\\tmp\\ddev-intellij-plugin\\exposed\\abc\\wp";

        ExposedLaunchers.makeExecutableInWsl("\\\\wsl.localhost\\Ubuntu\\home\\user\\site", List.of());

        try (MockedStatic<WslPath> wslPath = Mockito.mockStatic(WslPath.class)) {
            wslPath.when(() -> WslPath.parseWindowsUncPath(wslLauncher))
                    .thenReturn(new WslPath("\\\\wsl.localhost\\", "Ubuntu", "/tmp/ddev-intellij-plugin/exposed/abc/wp"));

            executor.addProcessOutput("chmod 700 /tmp/ddev-intellij-plugin/exposed/abc/wp",
                    new ProcessOutput("", "", 0, false, false));
            assertThat(ExposedLaunchers.makeExecutableInWsl(
                    "\\\\wsl.localhost\\Ubuntu\\home\\user\\site", List.of(Path.of(wslLauncher)))).isTrue();

            executor.addProcessOutput("chmod 700 /tmp/ddev-intellij-plugin/exposed/abc/wp",
                    new ProcessOutput("", "denied", 1, false, false));
            assertThat(ExposedLaunchers.makeExecutableInWsl(
                    "\\\\wsl.localhost\\Ubuntu\\home\\user\\site", List.of(Path.of(wslLauncher)))).isFalse();

            executor.addProcessFailure("chmod 700 /tmp/ddev-intellij-plugin/exposed/abc/wp",
                    new ExecutionException("chmod failed", new RuntimeException()));
            assertThat(ExposedLaunchers.makeExecutableInWsl(
                    "\\\\wsl.localhost\\Ubuntu\\home\\user\\site", List.of(Path.of(wslLauncher)))).isFalse();
            wslPath.verify(() -> WslPath.parseWindowsUncPath(wslLauncher), Mockito.times(3));
        }
    }

    @Test
    void applicationSettingsRoundTripsAndNormalizesNullState() {
        final DdevApplicationSettings settings = DdevApplicationSettings.getInstance();
        final DdevApplicationSettings loaded = new DdevApplicationSettings();
        loaded.exposedCommands = new ArrayList<>(List.of("wp", "drush"));

        settings.loadState(loaded);

        assertThat(settings.getState().exposedCommands).containsExactly("wp", "drush");

        final DdevApplicationSettings withNull = new DdevApplicationSettings();
        withNull.exposedCommands = null;
        settings.loadState(withNull);

        assertThat(settings.exposedCommands).isEmpty();
    }
}
