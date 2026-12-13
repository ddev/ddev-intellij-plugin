package de.php_perfect.intellij.ddev.expose;

import com.intellij.execution.ExecutionException;
import com.intellij.execution.process.ProcessOutput;
import com.intellij.execution.wsl.WSLDistribution;
import com.intellij.execution.wsl.WslPath;
import com.intellij.ide.impl.TrustedProjects;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.project.Project;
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
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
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
        DdevWorkspaceSettings.getInstance(getProject()).ddevBinary = "";
        DdevWorkspaceSettings.getInstance(getProject()).exposedCommands = new ArrayList<>();
        DdevApplicationSettings.getInstance().exposedCommands = new ArrayList<>();
        ((MockDdevConfigLoader) DdevConfigLoader.getInstance(getProject())).setExists(false);
    }

    @Override
    @AfterEach
    protected void tearDown() throws Exception {
        DdevWorkspaceSettings.getInstance(getProject()).ddevBinary = "";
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
        assertThat(Files.readString(launcher)).contains("ddev='ddev'");
    }

    @Test
    void preparesLaunchersWithQuietFlagForModernDdev() throws Exception {
        DdevWorkspaceSettings.getInstance(getProject()).exposedCommands = new ArrayList<>(List.of("wp"));
        final State state = DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.RUNNING).getState();
        Mockito.when(state.getDdevBinary()).thenReturn("/usr/local/bin/ddev");
        Mockito.when(state.getDdevVersion()).thenReturn(new Version("1.24.7"));

        final String dir = ExposedLaunchers.prepare(getProject());

        assertThat(dir).isNotNull();
        final Path launcher = Path.of(dir, "wp");
        assertThat(launcher).exists();
        assertThat(Files.readString(launcher))
                .contains("exec --quiet --raw", "ddev='/usr/local/bin/ddev'");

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
    void handlesWslHomeEdgeCases() {
        final WSLDistribution nullHomeDist = Mockito.mock(WSLDistribution.class);
        Mockito.when(nullHomeDist.getUserHome()).thenReturn(null);
        final WslPath nullHomeWsl = Mockito.mock(WslPath.class);
        Mockito.when(nullHomeWsl.getDistribution()).thenReturn(nullHomeDist);
        assertThat(ExposedLaunchers.resolveLauncherDirectory(getProject(), nullHomeWsl)).isNull();

        final WSLDistribution blankHomeDist = Mockito.mock(WSLDistribution.class);
        Mockito.when(blankHomeDist.getUserHome()).thenReturn("   ");
        final WslPath blankHomeWsl = Mockito.mock(WslPath.class);
        Mockito.when(blankHomeWsl.getDistribution()).thenReturn(blankHomeDist);
        assertThat(ExposedLaunchers.resolveLauncherDirectory(getProject(), blankHomeWsl)).isNull();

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

    @Test
    @SuppressWarnings("deprecation")
    void returnsNullForUntrustedProjectOrMissingBasePath() {
        DdevWorkspaceSettings.getInstance(getProject()).exposedCommands = new ArrayList<>(List.of("wp"));
        DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.RUNNING);

        try (MockedStatic<TrustedProjects> trusted = Mockito.mockStatic(TrustedProjects.class)) {
            trusted.when(() -> TrustedProjects.isTrusted(getProject())).thenReturn(false);
            assertThat(ExposedLaunchers.prepare(getProject())).isNull();
        }

        final Project projectWithoutBasePath = Mockito.mock(Project.class);
        Mockito.when(projectWithoutBasePath.getBasePath()).thenReturn(null);
        try (MockedStatic<TrustedProjects> trusted = Mockito.mockStatic(TrustedProjects.class)) {
            trusted.when(() -> TrustedProjects.isTrusted(projectWithoutBasePath)).thenReturn(true);
            assertThat(ExposedLaunchers.prepare(projectWithoutBasePath)).isNull();
        }
    }

    @Test
    void coldStartPrefersConfiguredWorkspaceDdevBinary() throws Exception {
        DdevWorkspaceSettings.getInstance(getProject()).ddevBinary = " /opt/custom/ddev ";
        DdevWorkspaceSettings.getInstance(getProject()).exposedCommands = new ArrayList<>(List.of("wp"));
        ((MockDdevConfigLoader) DdevConfigLoader.getInstance(getProject())).setExists(true);
        final State state = DdevStateStub.install(getProject(), getTestRootDisposable(), false, false, null).getState();
        Mockito.when(state.getDdevBinary()).thenReturn(null);

        final String dir = ExposedLaunchers.prepare(getProject());

        assertThat(dir).isNotNull();
        assertThat(Files.readString(Path.of(dir, "wp"))).contains("ddev='/opt/custom/ddev'");
    }

    @Test
    void preparesWindowsAndWslLaunchersAndHandlesChmodLifecycle(@TempDir Path wslHostDir) throws Exception {
        final MockProcessExecutor executor = (MockProcessExecutor) ApplicationManager.getApplication().getService(ProcessExecutor.class);
        DdevWorkspaceSettings.getInstance(getProject()).exposedCommands = new ArrayList<>(List.of("wp"));
        final State state = DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.RUNNING).getState();
        Mockito.when(state.getDdevBinary()).thenReturn("/usr/bin/ddev");
        Mockito.when(state.getDdevVersion()).thenReturn(new Version("1.24.7"));

        // Windows target (non-WSL) produces cmd, ps1, and bash launchers.
        final String winDir = ExposedLaunchers.prepare(getProject(), "C:\\Users\\me\\site", null, true);
        assertThat(winDir).isNotNull();
        assertThat(Path.of(winDir, "wp.cmd")).exists();
        assertThat(Path.of(winDir, LauncherScripts.POWERSHELL_LAUNCHER)).exists();

        // WSL project with null home cannot resolve a launcher directory.
        final WSLDistribution nullHomeDist = Mockito.mock(WSLDistribution.class);
        Mockito.when(nullHomeDist.getUserHome()).thenReturn(null);
        final WslPath nullHomeWsl = Mockito.mock(WslPath.class);
        Mockito.when(nullHomeWsl.getDistribution()).thenReturn(nullHomeDist);
        assertThat(ExposedLaunchers.prepare(getProject(), "\\\\wsl$\\Ubuntu\\home\\alice\\site", nullHomeWsl, true)).isNull();

        // WSL project writes launchers and runs chmod on first write, skips chmod when unchanged,
        // and only chmods newly added launchers once the directory is verified.
        final Path wslLaunchers = wslHostDir.resolve("exposed");
        final WSLDistribution distribution = Mockito.mock(WSLDistribution.class);
        Mockito.when(distribution.getUserHome()).thenReturn("/home/alice");
        final String expectedLinuxDir = "/home/alice/.cache/ddev-intellij-plugin/exposed/" + getProject().getLocationHash();
        Mockito.when(distribution.getWindowsPath(expectedLinuxDir)).thenReturn(wslLaunchers.toString());
        final WslPath wslProject = Mockito.mock(WslPath.class);
        Mockito.when(wslProject.getDistribution()).thenReturn(distribution);
        Mockito.when(wslProject.getLinuxPath()).thenReturn("/home/alice/site");

        final String wpPath = wslLaunchers.resolve("wp").toString();
        final String drushPath = wslLaunchers.resolve("drush").toString();

        try (MockedStatic<WslPath> wslPath = Mockito.mockStatic(WslPath.class)) {
            wslPath.when(() -> WslPath.parseWindowsUncPath(wslLaunchers.toString()))
                    .thenReturn(new WslPath("\\\\wsl$\\", "Ubuntu", expectedLinuxDir));
            wslPath.when(() -> WslPath.parseWindowsUncPath(wpPath))
                    .thenReturn(new WslPath("\\\\wsl$\\", "Ubuntu", expectedLinuxDir + "/wp"));
            wslPath.when(() -> WslPath.parseWindowsUncPath(drushPath))
                    .thenReturn(new WslPath("\\\\wsl$\\", "Ubuntu", expectedLinuxDir + "/drush"));

            // First WSL prepare: directory not yet verified -> chmods directory + wp.
            executor.addProcessOutput("chmod 700 " + expectedLinuxDir + " " + expectedLinuxDir + "/wp",
                    new ProcessOutput("", "", 0, false, false));
            assertThat(ExposedLaunchers.prepare(getProject(), "\\\\wsl$\\Ubuntu\\home\\alice\\site", wslProject, true))
                    .isEqualTo(wslLaunchers.toString());

            // Second WSL prepare with unchanged launchers: verified + no written launchers -> skips chmod.
            assertThat(ExposedLaunchers.prepare(getProject(), "\\\\wsl$\\Ubuntu\\home\\alice\\site", wslProject, true))
                    .isEqualTo(wslLaunchers.toString());

            // Third WSL prepare with a new launcher when chmod fails: chmods only drush and clears verified state.
            DdevWorkspaceSettings.getInstance(getProject()).exposedCommands = new ArrayList<>(List.of("wp", "drush"));
            executor.addProcessOutput("chmod 700 " + expectedLinuxDir + "/drush",
                    new ProcessOutput("", "denied", 1, false, false));
            assertThat(ExposedLaunchers.prepare(getProject(), "\\\\wsl$\\Ubuntu\\home\\alice\\site", wslProject, true))
                    .isEqualTo(wslLaunchers.toString());
        }
    }

    @Test
    @DisabledOnOs(OS.WINDOWS)
    void returnsNullWhenWritingLaunchersThrowsIoExceptionOrClearingInvalidPath(@TempDir Path tempDir) throws Exception {
        DdevWorkspaceSettings.getInstance(getProject()).exposedCommands = new ArrayList<>(List.of("wp"));
        final State state = DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.RUNNING).getState();
        Mockito.when(state.getDdevBinary()).thenReturn("/usr/bin/ddev");

        final Path target = Files.createDirectory(tempDir.resolve("real"));
        final Path linked = Files.createSymbolicLink(tempDir.resolve("linked"), target);
        final WSLDistribution distribution = Mockito.mock(WSLDistribution.class);
        Mockito.when(distribution.getUserHome()).thenReturn("/home/alice");
        final String expectedLinuxDir = "/home/alice/.cache/ddev-intellij-plugin/exposed/" + getProject().getLocationHash();
        Mockito.when(distribution.getWindowsPath(expectedLinuxDir)).thenReturn(linked.toString());
        final WslPath wslProject = Mockito.mock(WslPath.class);
        Mockito.when(wslProject.getDistribution()).thenReturn(distribution);
        Mockito.when(wslProject.getLinuxPath()).thenReturn("/home/alice/site");

        assertThat(ExposedLaunchers.prepare(getProject(), "\\\\wsl$\\Ubuntu\\home\\alice\\site", wslProject, true))
                .isNull();

        // Clearing stale launchers swallows InvalidPathException when the resolved directory path is invalid.
        DdevWorkspaceSettings.getInstance(getProject()).exposedCommands = new ArrayList<>();
        Mockito.when(distribution.getWindowsPath(expectedLinuxDir)).thenReturn("invalid\0path");
        assertThat(ExposedLaunchers.prepare(getProject(), "\\\\wsl$\\Ubuntu\\home\\alice\\site", wslProject, true))
                .isNull();
    }

    @Test
    void makeExecutableInWslHandlesTimeoutCancellationAndUnparseablePaths() {
        final MockProcessExecutor executor = (MockProcessExecutor) ApplicationManager.getApplication().getService(ProcessExecutor.class);
        final String wslLauncher = "\\\\wsl.localhost\\Ubuntu\\tmp\\ddev-intellij-plugin\\exposed\\abc\\wp";
        final Path nonWslPath = Path.of("non-wsl-path");

        try (MockedStatic<WslPath> wslPath = Mockito.mockStatic(WslPath.class)) {
            wslPath.when(() -> WslPath.parseWindowsUncPath(wslLauncher))
                    .thenReturn(new WslPath("\\\\wsl.localhost\\", "Ubuntu", "/tmp/ddev-intellij-plugin/exposed/abc/wp"));
            wslPath.when(() -> WslPath.parseWindowsUncPath(nonWslPath.toString())).thenReturn(null);

            executor.addProcessOutput("chmod 700 /tmp/ddev-intellij-plugin/exposed/abc/wp",
                    new ProcessOutput("", "", 0, true, false));
            assertThat(ExposedLaunchers.makeExecutableInWsl(
                    "\\\\wsl.localhost\\Ubuntu\\home\\user\\site",
                    List.of(Path.of(wslLauncher), nonWslPath))).isFalse();

            executor.addProcessOutput("chmod 700 /tmp/ddev-intellij-plugin/exposed/abc/wp",
                    new ProcessOutput("", "", 0, false, true));
            assertThat(ExposedLaunchers.makeExecutableInWsl(
                    "\\\\wsl.localhost\\Ubuntu\\home\\user\\site",
                    List.of(Path.of(wslLauncher)))).isFalse();
        }
    }
}
