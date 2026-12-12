package de.php_perfect.intellij.ddev.state;

import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.execution.process.ProcessNotCreatedException;
import com.intellij.execution.process.ProcessOutput;
import com.intellij.execution.wsl.WSLDistribution;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.SystemInfo;
import com.intellij.testFramework.ServiceContainerUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.util.xmlb.XmlSerializer;
import de.php_perfect.intellij.ddev.cmd.Description;
import de.php_perfect.intellij.ddev.cmd.MockProcessExecutor;
import de.php_perfect.intellij.ddev.cmd.ProcessExecutor;
import de.php_perfect.intellij.ddev.notification.DdevNotifier;
import de.php_perfect.intellij.ddev.settings.DdevSettingsState;
import de.php_perfect.intellij.ddev.settings.DdevWorkspaceSettings;
import de.php_perfect.intellij.ddev.version.Version;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;

final class DdevStateManagerTest extends BasePlatformTestCase {
    @Override
    @BeforeEach
    protected void setUp() throws Exception {
        super.setUp();
    }

    @Test
    void testInitialize() {
        String expectedLookup = SystemInfo.isWindows ? "where $PATH:ddev" : "which ddev";

        final Project project = this.getProject();
        final MockDdevConfigLoader ddevConfigLoader = (MockDdevConfigLoader) DdevConfigLoader.getInstance(project);
        final MockProcessExecutor mockProcessExecutor = (MockProcessExecutor) ApplicationManager.getApplication().getService(ProcessExecutor.class);
        mockProcessExecutor.addProcessOutput(expectedLookup, new ProcessOutput("/foo/bar/bin/ddev", "", 0, false, false));

        ddevConfigLoader.setExists(true);
        this.prepareCommand("/foo/bar/bin/ddev --version", "ddev version v1.19.0");
        this.prepareCommandWithOutputFromFile("/foo/bar/bin/ddev describe --json-output", "src/test/resources/ddev_describe.json");

        DdevStateManager ddevStateManager = DdevStateManager.getInstance(project);
        ddevStateManager.initialize();

        StateImpl expectedState = new StateImpl();
        expectedState.setDdevBinary("/foo/bar/bin/ddev");
        expectedState.setConfigured(true);
        expectedState.setDdevVersion(new Version("v1.19.0"));
        expectedState.setDescription(Description.builder()
                .name("acol")
                .phpVersion("8.1")
                .status(Description.Status.STOPPED)
                .services(new HashMap<>())
                .primaryUrl("https://acol.ddev.site")
                .build());

        Assertions.assertEquals(expectedState, ddevStateManager.getState());
    }

    @Test
    void testReinitialize() {
        final Project project = this.getProject();

        final MockDdevConfigLoader ddevConfigLoader = (MockDdevConfigLoader) DdevConfigLoader.getInstance(project);
        ddevConfigLoader.setExists(true);

        final DdevStateManager ddevStateManager = DdevStateManager.getInstance(project);
        ddevStateManager.reinitialize();

        StateImpl expectedState = new StateImpl();
        expectedState.setDdevBinary("");
        expectedState.setConfigured(true);
        expectedState.setDdevVersion(null);
        expectedState.setDescription(null);

        Assertions.assertEquals(expectedState, ddevStateManager.getState());
    }

    @Test
    void testUpdateDescription() {
        String expectedLookup = SystemInfo.isWindows ? "where $PATH:ddev" : "which ddev";

        final Project project = this.getProject();
        final MockDdevConfigLoader ddevConfigLoader = (MockDdevConfigLoader) DdevConfigLoader.getInstance(project);
        MockProcessExecutor mockProcessExecutor = (MockProcessExecutor) ApplicationManager.getApplication().getService(ProcessExecutor.class);
        mockProcessExecutor.addProcessOutput(expectedLookup, new ProcessOutput("/foo/bar/bin/ddev", "", 0, false, false));

        ddevConfigLoader.setExists(true);
        this.prepareCommand("/foo/bar/bin/ddev --version", "ddev version v1.19.0");
        this.prepareCommandWithOutputFromFile("/foo/bar/bin/ddev describe --json-output", "src/test/resources/ddev_describe.json");

        DdevStateManager ddevStateManager = DdevStateManager.getInstance(this.getProject());
        ddevStateManager.initialize();

        StateImpl expectedState = new StateImpl();
        expectedState.setDdevBinary("/foo/bar/bin/ddev");
        expectedState.setConfigured(true);
        expectedState.setDdevVersion(new Version("v1.19.0"));
        expectedState.setDescription(Description.builder()
                .name("acol")
                .phpVersion("8.1")
                .status(Description.Status.STOPPED)
                .services(new HashMap<>())
                .primaryUrl("https://acol.ddev.site")
                .build());

        Assertions.assertEquals(expectedState, ddevStateManager.getState());

        this.prepareCommandWithOutputFromFile("/foo/bar/bin/ddev describe --json-output", "src/test/resources/ddev_describe2.json");

        ddevStateManager.updateDescription();

        expectedState.setDescription(Description.builder()
                .name("acol")
                .phpVersion("7.4")
                .status(Description.Status.STOPPED)
                .services(new HashMap<>())
                .primaryUrl("https://acol.ddev.site")
                .build());

        Assertions.assertEquals(expectedState, ddevStateManager.getState());
    }

    @Test
    void testFailingOverrideDoesNotFallBackToPath() {
        String expectedLookup = SystemInfo.isWindows ? "where $PATH:ddev" : "which ddev";

        final Project project = this.getProject();
        final DdevWorkspaceSettings settings = DdevWorkspaceSettings.getInstance(project);
        final String missingBinary = Path.of(System.getProperty("java.io.tmpdir"), "missing-ddev-" + System.nanoTime(), "ddev").toString();
        settings.ddevBinary = missingBinary;

        final DdevNotifier notifier = Mockito.mock(DdevNotifier.class);
        ServiceContainerUtil.replaceService(project, DdevNotifier.class, notifier, this.getTestRootDisposable());

        try {
            final MockProcessExecutor mockProcessExecutor = (MockProcessExecutor) ApplicationManager.getApplication().getService(ProcessExecutor.class);
            mockProcessExecutor.addProcessFailure(missingBinary + " --version",
                    new ProcessNotCreatedException("Cannot run program", new GeneralCommandLine(missingBinary, "--version")));
            mockProcessExecutor.addProcessOutput(expectedLookup, new ProcessOutput("/foo/bar/bin/ddev", "", 0, false, false));
            this.prepareCommand("/foo/bar/bin/ddev --version", "ddev version v1.19.0");

            final DdevStateManager ddevStateManager = DdevStateManager.getInstance(project);
            ddevStateManager.initialize();

            Assertions.assertEquals(missingBinary, ddevStateManager.getState().getDdevBinary());
            Assertions.assertEquals(missingBinary, settings.ddevBinary);
            Assertions.assertNull(ddevStateManager.getState().getDdevVersion());
            Mockito.verify(notifier).notifyDdevCommandFailed(Mockito.eq("--version"), Mockito.anyString());
        } finally {
            settings.ddevBinary = "";
        }
    }

    @Test
    void testLegacyBinaryMatchingPathResetsSilently() {
        String expectedLookup = SystemInfo.isWindows ? "where $PATH:ddev" : "which ddev";

        final Project project = this.getProject();
        final DdevSettingsState shared = DdevSettingsState.getInstance(project);
        final DdevWorkspaceSettings local = DdevWorkspaceSettings.getInstance(project);
        final DdevNotifier notifier = Mockito.mock(DdevNotifier.class);
        ServiceContainerUtil.replaceService(project, DdevNotifier.class, notifier, this.getTestRootDisposable());

        local.ddevBinary = "";
        local.legacyBinaryMigrated = false;
        shared.setDdevBinary("/foo/bar/bin/ddev");

        try {
            final MockProcessExecutor mockProcessExecutor = (MockProcessExecutor) ApplicationManager.getApplication().getService(ProcessExecutor.class);
            mockProcessExecutor.addProcessOutput(expectedLookup, new ProcessOutput("/foo/bar/bin/ddev", "", 0, false, false));
            this.prepareCommand("/foo/bar/bin/ddev --version", "ddev version v1.19.0");

            final DdevStateManager ddevStateManager = DdevStateManager.getInstance(project);
            ddevStateManager.initialize();

            Assertions.assertEquals("/foo/bar/bin/ddev", ddevStateManager.getState().getDdevBinary());
            Assertions.assertEquals("", local.ddevBinary);
            Assertions.assertTrue(local.legacyBinaryMigrated);
            Mockito.verify(notifier, Mockito.never()).notifyLegacyBinaryIgnored(Mockito.anyString());
        } finally {
            shared.clearLegacyDdevBinary();
            local.ddevBinary = "";
            local.legacyBinaryMigrated = false;
        }
    }

    @Test
    void testLegacyNonPathBinaryInSharedSettingsIsNotAutoExecuted() throws IOException {
        String expectedLookup = SystemInfo.isWindows ? "where $PATH:ddev" : "which ddev";

        final Project project = this.getProject();
        final DdevSettingsState shared = DdevSettingsState.getInstance(project);
        final DdevWorkspaceSettings local = DdevWorkspaceSettings.getInstance(project);
        final DdevNotifier notifier = Mockito.mock(DdevNotifier.class);
        ServiceContainerUtil.replaceService(project, DdevNotifier.class, notifier, this.getTestRootDisposable());

        final Path fakeCustomBinary = Files.createTempFile("custom-ddev-", "");
        local.ddevBinary = "";
        local.legacyBinaryMigrated = false;
        shared.setDdevBinary(fakeCustomBinary.toString());

        try {
            final MockProcessExecutor mockProcessExecutor = (MockProcessExecutor) ApplicationManager.getApplication().getService(ProcessExecutor.class);
            mockProcessExecutor.addProcessOutput(expectedLookup, new ProcessOutput("/foo/bar/bin/ddev", "", 0, false, false));
            this.prepareCommand("/foo/bar/bin/ddev --version", "ddev version v1.19.0");

            final DdevStateManager ddevStateManager = DdevStateManager.getInstance(project);
            ddevStateManager.initialize();

            Assertions.assertEquals("/foo/bar/bin/ddev", ddevStateManager.getState().getDdevBinary());
            Assertions.assertEquals("", local.ddevBinary);
            Assertions.assertFalse(local.legacyBinaryMigrated);
            Assertions.assertEquals(fakeCustomBinary.toString(), shared.getLegacyDdevBinary());
            Mockito.verify(notifier).notifyLegacyBinaryIgnored(fakeCustomBinary.toString());

            // A settings save removes the old shared value before the user answers the prompt.
            shared.loadState(XmlSerializer.deserialize(XmlSerializer.serialize(shared), DdevSettingsState.class));
            local.loadState(XmlSerializer.deserialize(XmlSerializer.serialize(local), DdevWorkspaceSettings.class));
            Assertions.assertEquals("", shared.getLegacyDdevBinary());
            Assertions.assertEquals(fakeCustomBinary.toString(), local.pendingLegacyBinary);
            Assertions.assertEquals("", DdevSettingsState.getConfiguredBinary(project));
            mockProcessExecutor.addProcessOutput(expectedLookup, new ProcessOutput("/foo/bar/bin/ddev", "", 0, false, false));
            this.prepareCommand("/foo/bar/bin/ddev --version", "ddev version v1.19.0");
            ddevStateManager.reinitialize();
            Mockito.verify(notifier, Mockito.times(2)).notifyLegacyBinaryIgnored(fakeCustomBinary.toString());
            Assertions.assertEquals("/foo/bar/bin/ddev", ddevStateManager.getState().getDdevBinary());
            DdevSettingsState.setConfiguredBinary(project, "/manual/ddev");
            Assertions.assertEquals("", local.pendingLegacyBinary);
            Assertions.assertTrue(local.legacyBinaryMigrated);
        } finally {
            Files.deleteIfExists(fakeCustomBinary);
            shared.clearLegacyDdevBinary();
            local.ddevBinary = "";
            local.legacyBinaryMigrated = false;
        }
    }

    @Test
    void testFailingDescribeLeavesDescriptionEmpty() {
        final Project project = this.getProject();
        final DdevWorkspaceSettings settings = DdevWorkspaceSettings.getInstance(project);
        settings.ddevBinary = "ddev";

        try {
            final MockDdevConfigLoader ddevConfigLoader = (MockDdevConfigLoader) DdevConfigLoader.getInstance(project);
            ddevConfigLoader.setExists(true);

            final MockProcessExecutor mockProcessExecutor = (MockProcessExecutor) ApplicationManager.getApplication().getService(ProcessExecutor.class);
            this.prepareCommand("ddev --version", "ddev version v1.19.0");
            mockProcessExecutor.addProcessOutput("ddev describe --json-output",
                    new ProcessOutput("", "{\"level\":\"fatal\",\"msg\":\"Failed to describe project(s)\"}", 1, false, false));

            final DdevStateManager ddevStateManager = DdevStateManager.getInstance(project);
            ddevStateManager.initialize();

            Assertions.assertEquals(new Version("v1.19.0"), ddevStateManager.getState().getDdevVersion());
            Assertions.assertNull(ddevStateManager.getState().getDescription());
        } finally {
            settings.ddevBinary = "";
        }
    }

    @Test
    void testRepeatedVersionFailureKeepsVersionEmpty() {
        final Project project = this.getProject();
        final DdevWorkspaceSettings settings = DdevWorkspaceSettings.getInstance(project);
        settings.ddevBinary = "ddev";

        try {
            final MockProcessExecutor mockProcessExecutor = (MockProcessExecutor) ApplicationManager.getApplication().getService(ProcessExecutor.class);
            final DdevStateManager ddevStateManager = DdevStateManager.getInstance(project);

            for (int attempt = 0; attempt < 2; attempt++) {
                mockProcessExecutor.addProcessOutput("ddev --version",
                        new ProcessOutput("", "{\"level\":\"fatal\",\"msg\":\"Docker is not running\"}", 1, false, false));

                ddevStateManager.initialize();

                Assertions.assertEquals("ddev", ddevStateManager.getState().getDdevBinary());
                Assertions.assertNull(ddevStateManager.getState().getDdevVersion());
            }
        } finally {
            settings.ddevBinary = "";
        }
    }

    @Test
    void testUnstartableOverrideIsNotReplacedByPathBinary() {
        String expectedLookup = SystemInfo.isWindows ? "where $PATH:ddev" : "which ddev";

        final Project project = this.getProject();
        final DdevWorkspaceSettings settings = DdevWorkspaceSettings.getInstance(project);
        settings.ddevBinary = "ddev-unstartable";

        try {
            final MockProcessExecutor mockProcessExecutor = (MockProcessExecutor) ApplicationManager.getApplication().getService(ProcessExecutor.class);
            mockProcessExecutor.addProcessFailure("ddev-unstartable --version",
                    new ProcessNotCreatedException("Cannot run program", new GeneralCommandLine("ddev-unstartable", "--version")));
            mockProcessExecutor.addProcessOutput(expectedLookup, new ProcessOutput("/foo/bar/bin/ddev", "", 0, false, false));
            this.prepareCommand("/foo/bar/bin/ddev --version", "ddev version v1.19.0");

            final DdevStateManager ddevStateManager = DdevStateManager.getInstance(project);
            ddevStateManager.initialize();

            Assertions.assertEquals("ddev-unstartable", ddevStateManager.getState().getDdevBinary());
            Assertions.assertEquals("ddev-unstartable", settings.ddevBinary);
            Assertions.assertNull(ddevStateManager.getState().getDdevVersion());
        } finally {
            settings.ddevBinary = "";
        }
    }

    @Test
    void testUnparsableBinaryPathIsKept() {
        final Project project = this.getProject();
        final DdevWorkspaceSettings settings = DdevWorkspaceSettings.getInstance(project);
        settings.ddevBinary = "dd\0ev";

        try {
            final DdevStateManager ddevStateManager = DdevStateManager.getInstance(project);
            ddevStateManager.initialize();

            Assertions.assertEquals("dd\0ev", ddevStateManager.getState().getDdevBinary());
            Assertions.assertNull(ddevStateManager.getState().getDdevVersion());
        } finally {
            settings.ddevBinary = "";
        }
    }

    @Test
    void testWslLegacyLinuxPathIsResolvedThroughDistribution() throws IOException {
        final Path fakeWslBinary = Files.createTempFile("wsl-ddev-", "");
        final WSLDistribution distribution = Mockito.mock(WSLDistribution.class);
        Mockito.when(distribution.getWindowsPath("/home/linuxbrew/.linuxbrew/bin/ddev"))
                .thenReturn(fakeWslBinary.toString());
        Mockito.when(distribution.getWindowsPath("/usr/local/bin/ddev"))
                .thenReturn(fakeWslBinary.toString());
        Mockito.when(distribution.getWindowsPath("/missing/ddev"))
                .thenReturn(fakeWslBinary.resolveSibling("missing-ddev-" + System.nanoTime()).toString());

        try {
            Assertions.assertTrue(DdevStateManagerImpl.isExistingBinary("/home/linuxbrew/.linuxbrew/bin/ddev", distribution));
            Assertions.assertTrue(DdevStateManagerImpl.matchesPathBinary(
                    "/home/linuxbrew/.linuxbrew/bin/ddev", "/usr/local/bin/ddev", distribution));
            Assertions.assertFalse(DdevStateManagerImpl.isExistingBinary("/missing/ddev", distribution));
        } finally {
            Files.deleteIfExists(fakeWslBinary);
        }
    }

    private void prepareCommand(String command, String output) {
        final MockProcessExecutor mockProcessExecutor = (MockProcessExecutor) ApplicationManager.getApplication().getService(ProcessExecutor.class);

        final ProcessOutput processOutput = new ProcessOutput(output, "", 0, false, false);
        mockProcessExecutor.addProcessOutput(command, processOutput);
    }

    private void prepareCommandWithOutputFromFile(String command, String file) {
        try {
            this.prepareCommand(command, Files.readString(Path.of(file)));
        } catch (IOException e) {
            Assertions.fail(e);
        }
    }

    @Override
    @AfterEach
    protected void tearDown() throws Exception {
        final MockDdevConfigLoader ddevConfigLoader = (MockDdevConfigLoader) DdevConfigLoader.getInstance(this.getProject());
        ddevConfigLoader.setExists(false);

        DdevStateManager.getInstance(this.getProject()).resetState();

        super.tearDown();
    }

    @Test
    void invalidWslMigrationPathsDoNotAbortInitialization() {
        final WSLDistribution distribution = Mockito.mock(WSLDistribution.class);
        Mockito.when(distribution.getWindowsPath("/invalid")).thenThrow(new IllegalArgumentException("invalid path"));
        Assertions.assertFalse(DdevStateManagerImpl.matchesPathBinary("/invalid", "/opt/ddev", distribution));
        Assertions.assertFalse(DdevStateManagerImpl.isExistingBinary("/invalid", distribution));
        Mockito.when(distribution.getWindowsPath("/unmapped")).thenReturn("");
        Assertions.assertFalse(DdevStateManagerImpl.isExistingBinary("/unmapped", distribution));
    }
}
