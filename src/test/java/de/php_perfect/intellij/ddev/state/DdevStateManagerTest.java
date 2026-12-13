package de.php_perfect.intellij.ddev.state;

import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.execution.process.ProcessNotCreatedException;
import com.intellij.execution.process.ProcessOutput;
import com.intellij.notification.Notification;
import com.intellij.notification.NotificationsManager;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.project.Project;
import com.intellij.testFramework.LoggedErrorProcessor;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.ServiceContainerUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import de.php_perfect.intellij.ddev.cmd.BinaryLocator;
import de.php_perfect.intellij.ddev.cmd.Description;
import de.php_perfect.intellij.ddev.cmd.MockProcessExecutor;
import de.php_perfect.intellij.ddev.cmd.ProcessExecutor;
import de.php_perfect.intellij.ddev.notification.DdevNotifier;
import de.php_perfect.intellij.ddev.settings.DdevWorkspaceSettings;
import de.php_perfect.intellij.ddev.version.Version;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.concurrent.atomic.AtomicReference;

final class DdevStateManagerTest extends BasePlatformTestCase {
    @Override
    @BeforeEach
    protected void setUp() throws Exception {
        super.setUp();
    }

    @Test
    void testInitialize() {
        final Project project = this.getProject();
        final MockDdevConfigLoader ddevConfigLoader = (MockDdevConfigLoader) DdevConfigLoader.getInstance(project);
        this.stubPathBinary("/foo/bar/bin/ddev");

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
        Assertions.assertEquals("", DdevWorkspaceSettings.getInstance(project).ddevBinary);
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
        final Project project = this.getProject();
        final MockDdevConfigLoader ddevConfigLoader = (MockDdevConfigLoader) DdevConfigLoader.getInstance(project);
        this.stubPathBinary("/foo/bar/bin/ddev");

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
        final Project project = this.getProject();
        final DdevWorkspaceSettings settings = DdevWorkspaceSettings.getInstance(project);
        final String missingBinary = Path.of(System.getProperty("java.io.tmpdir"), "missing-ddev-" + System.nanoTime(), "ddev").toString();
        settings.ddevBinary = missingBinary;

        final DdevNotifier notifier = Mockito.mock(DdevNotifier.class);
        ServiceContainerUtil.replaceService(project, DdevNotifier.class, notifier, this.getTestRootDisposable());
        final BinaryLocator binaryLocator = Mockito.mock(BinaryLocator.class);
        ServiceContainerUtil.replaceService(ApplicationManager.getApplication(), BinaryLocator.class, binaryLocator, this.getTestRootDisposable());

        try {
            final MockProcessExecutor mockProcessExecutor = (MockProcessExecutor) ApplicationManager.getApplication().getService(ProcessExecutor.class);
            mockProcessExecutor.addProcessFailure(missingBinary + " --version",
                    new ProcessNotCreatedException("Cannot run program", new GeneralCommandLine(missingBinary, "--version")));

            final DdevStateManager ddevStateManager = DdevStateManager.getInstance(project);
            ddevStateManager.initialize();

            Assertions.assertEquals(missingBinary, ddevStateManager.getState().getDdevBinary());
            Assertions.assertEquals(missingBinary, settings.ddevBinary);
            Assertions.assertNull(ddevStateManager.getState().getDdevVersion());
            Mockito.verify(binaryLocator, Mockito.never()).findInPath(project);
            Mockito.verify(notifier).notifyDdevCommandFailed(Mockito.eq("--version"), Mockito.anyString());
        } finally {
            settings.ddevBinary = "";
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
    void testFailingVersionLogsSanitizedDiagnosticWithoutCause() {
        final Project project = this.getProject();
        final DdevWorkspaceSettings settings = DdevWorkspaceSettings.getInstance(project);
        settings.ddevBinary = "ddev";

        try {
            final DdevNotifier notifier = Mockito.mock(DdevNotifier.class);
            ServiceContainerUtil.replaceService(project, DdevNotifier.class, notifier, this.getTestRootDisposable());

            final MockProcessExecutor mockProcessExecutor = (MockProcessExecutor) ApplicationManager.getApplication().getService(ProcessExecutor.class);
            mockProcessExecutor.addProcessFailure("ddev --version",
                    new ProcessNotCreatedException("Cannot run /PRIVATE/ddev --token=PRIVATE_VALUE",
                            new GeneralCommandLine("/PRIVATE/ddev", "--version", "--token=PRIVATE_VALUE")));

            final AtomicReference<String> warningMessage = new AtomicReference<>();
            final AtomicReference<Throwable> warningCause = new AtomicReference<>();

            LoggedErrorProcessor.executeWith(new LoggedErrorProcessor() {
                @Override
                public boolean processWarn(@NotNull String category, @NotNull String message, @Nullable Throwable t) {
                    if (message.contains("Failed to execute")) {
                        warningMessage.set(message);
                        warningCause.set(t);
                        return false;
                    }
                    return super.processWarn(category, message, t);
                }
            }, () -> new DdevStateManagerImpl(project).initialize());

            Assertions.assertEquals("Failed to execute ddev --version (argCount=1) (ProcessNotCreatedException)", warningMessage.get());
            Assertions.assertNull(warningCause.get(), "ProcessNotCreatedException causes can include unredacted command lines");
            Mockito.verify(notifier).notifyDdevCommandFailed(Mockito.eq("--version"), Mockito.eq("Failed to execute ddev --version (argCount=1)"));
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

    private void stubPathBinary(String binary) {
        final BinaryLocator binaryLocator = Mockito.mock(BinaryLocator.class);
        Mockito.when(binaryLocator.findInPath(Mockito.any(Project.class))).thenReturn(binary);
        ServiceContainerUtil.replaceService(ApplicationManager.getApplication(), BinaryLocator.class, binaryLocator, this.getTestRootDisposable());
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
        ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);
        final NotificationsManager notificationManager = NotificationsManager.getNotificationsManager();
        for (Notification notification : notificationManager.getNotificationsOfType(Notification.class, this.getProject())) {
            notificationManager.expire(notification);
        }

        super.tearDown();
    }
}
