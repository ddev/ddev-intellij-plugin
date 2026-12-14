package de.php_perfect.intellij.ddev.cmd;

import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.extensions.ExtensionPointName;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.Messages;
import com.intellij.openapi.ui.TestDialog;
import com.intellij.openapi.ui.TestDialogManager;
import com.intellij.openapi.util.SystemInfo;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.testFramework.ExtensionTestUtil;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.ServiceContainerUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import de.php_perfect.intellij.ddev.DdevConfigArgumentProvider;
import de.php_perfect.intellij.ddev.notification.DdevNotifier;
import de.php_perfect.intellij.ddev.settings.DdevSettingsState;
import de.php_perfect.intellij.ddev.state.DdevConfigLoader;
import de.php_perfect.intellij.ddev.state.DdevStateManager;
import de.php_perfect.intellij.ddev.state.State;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

final class DdevRunnerImplTest extends BasePlatformTestCase {
    private static final ExtensionPointName<DdevConfigArgumentProvider> CONFIG_ARGUMENT_PROVIDER_EP = ExtensionPointName.create("de.php_perfect.intellij.ddev.ddevConfigArgumentProvider");

    @TempDir
    private Path tempDir;

    private Runner runner;
    private DdevStateManager stateManager;
    private DdevConfigLoader configLoader;
    private DdevSettingsState originalSettings;

    @Override
    @BeforeEach
    protected void setUp() throws Exception {
        super.setUp();

        this.runner = Mockito.mock(Runner.class);
        this.stateManager = Mockito.mock(DdevStateManager.class);
        this.configLoader = Mockito.mock(DdevConfigLoader.class);

        final State state = Mockito.mock(State.class);
        Mockito.when(state.getDdevBinary()).thenReturn("ddev");
        Mockito.when(this.stateManager.getState()).thenReturn(state);

        final Project project = getProject();
        this.originalSettings = new DdevSettingsState();
        this.originalSettings.loadState(DdevSettingsState.getInstance(project));
        ServiceContainerUtil.replaceService(project, Runner.class, this.runner, getTestRootDisposable());
        ServiceContainerUtil.replaceService(project, DdevStateManager.class, this.stateManager, getTestRootDisposable());
        ServiceContainerUtil.replaceService(project, DdevConfigLoader.class, this.configLoader, getTestRootDisposable());
    }

    @Override
    @AfterEach
    protected void tearDown() throws Exception {
        try {
            TestDialogManager.setTestDialog(TestDialog.DEFAULT);
            DdevSettingsState.getInstance(getProject()).loadState(this.originalSettings);
        } finally {
            super.tearDown();
        }
    }

    @Test
    void start() throws InterruptedException {
        this.assertRunsAndRefreshesDescription(ddevRunner -> ddevRunner.start(getProject()), "ddev start", "DDEV Start");
    }

    @Test
    void restart() throws InterruptedException {
        this.assertRunsAndRefreshesDescription(ddevRunner -> ddevRunner.restart(getProject()), "ddev restart", "DDEV Restart");
    }

    @Test
    void stop() throws InterruptedException {
        this.assertRunsAndRefreshesDescription(ddevRunner -> ddevRunner.stop(getProject()), "ddev stop", "DDEV Stop");
    }

    @Test
    void stopWithSnapshotSetting() throws InterruptedException {
        DdevSettingsState.getInstance(getProject()).createSnapshotOnStop = true;
        this.assertRunsAndRefreshesDescription(ddevRunner -> ddevRunner.stop(getProject()), "ddev stop --snapshot", "DDEV Stop");
    }

    @Test
    void powerOff() throws InterruptedException {
        this.assertRunsAndRefreshesDescription(ddevRunner -> ddevRunner.powerOff(getProject()), "ddev poweroff", "DDEV Power Off");
    }

    @Test
    void delete() throws InterruptedException {
        final ArgumentCaptor<GeneralCommandLine> commandLine = ArgumentCaptor.forClass(GeneralCommandLine.class);
        final ArgumentCaptor<Runnable> onSuccess = ArgumentCaptor.forClass(Runnable.class);
        final CountDownLatch updated = new CountDownLatch(1);
        Mockito.doAnswer(invocation -> {
            updated.countDown();
            return null;
        }).when(this.stateManager).updateDescription();

        new DdevRunnerImpl().delete(getProject());

        Mockito.verify(this.runner).runOnSuccess(commandLine.capture(), Mockito.eq("DDEV Delete"), onSuccess.capture());
        Assertions.assertEquals("ddev delete --yes --omit-snapshot=false", commandLine.getValue().getCommandLineString());

        onSuccess.getValue().run();
        Assertions.assertTrue(updated.await(10, TimeUnit.SECONDS));
    }

    @Test
    void deleteOmitsSnapshotWhenConfigured() {
        DdevSettingsState.getInstance(getProject()).omitSnapshotOnDelete = true;
        final ArgumentCaptor<GeneralCommandLine> commandLine = ArgumentCaptor.forClass(GeneralCommandLine.class);

        new DdevRunnerImpl().delete(getProject());

        Mockito.verify(this.runner).runOnSuccess(commandLine.capture(), Mockito.eq("DDEV Delete"), Mockito.any(Runnable.class));
        Assertions.assertEquals("ddev delete --yes --omit-snapshot", commandLine.getValue().getCommandLineString());
    }

    @Test
    void deleteRemovesDdevFolderWhenConfigured() throws Exception {
        final DdevSettingsState settings = DdevSettingsState.getInstance(getProject());
        settings.deleteDdevFolderOnDelete = true;
        final Path ddevDir = Path.of(getProject().getBasePath()).resolve(".ddev");
        Files.createDirectories(ddevDir);
        Files.writeString(ddevDir.resolve("config.yaml"), "name: test\n");

        final ArgumentCaptor<GeneralCommandLine> commandLine = ArgumentCaptor.forClass(GeneralCommandLine.class);
        final ArgumentCaptor<Runnable> onSuccess = ArgumentCaptor.forClass(Runnable.class);
        final CountDownLatch updated = new CountDownLatch(1);
        Mockito.doAnswer(invocation -> {
            updated.countDown();
            return null;
        }).when(this.stateManager).updateConfiguration();

        new DdevRunnerImpl().delete(getProject());

        Mockito.verify(this.runner).runOnSuccess(commandLine.capture(), Mockito.eq("DDEV Delete"), onSuccess.capture());
        Assertions.assertEquals("ddev delete --yes --omit-snapshot", commandLine.getValue().getCommandLineString());

        onSuccess.getValue().run();
        Assertions.assertTrue(updated.await(10, TimeUnit.SECONDS));
        Assertions.assertFalse(Files.exists(ddevDir));
    }

    @Test
    void deleteDdevFolderHandlesMissingAndNestedDirectories() throws Exception {
        Assertions.assertFalse(DdevRunnerImpl.deleteDdevFolder(null));
        Assertions.assertFalse(DdevRunnerImpl.deleteDdevFolder("   "));
        Assertions.assertFalse(DdevRunnerImpl.deleteDdevFolder(this.tempDir.toString()));

        final Path nested = this.tempDir.resolve(".ddev/db_snapshots");
        Files.createDirectories(nested);
        Files.writeString(nested.resolve("snap.sql.gz"), "data");

        Assertions.assertTrue(DdevRunnerImpl.deleteDdevFolder(this.tempDir.toString()));
        Assertions.assertFalse(Files.exists(this.tempDir.resolve(".ddev")));
    }

    @Test
    void deleteNotifiesWhenDdevFolderRemovalFailsAndSkipsNotificationWhenMissing() throws Exception {
        final DdevSettingsState settings = DdevSettingsState.getInstance(getProject());
        settings.deleteDdevFolderOnDelete = true;
        final DdevNotifier notifier = Mockito.mock(DdevNotifier.class);
        ServiceContainerUtil.replaceService(getProject(), DdevNotifier.class, notifier, getTestRootDisposable());

        final ArgumentCaptor<Runnable> onSuccess = ArgumentCaptor.forClass(Runnable.class);
        final CountDownLatch missingUpdated = new CountDownLatch(1);
        Mockito.doAnswer(invocation -> {
            missingUpdated.countDown();
            return null;
        }).when(this.stateManager).updateConfiguration();

        // When .ddev does not exist, delete updates configuration without showing a failure warning.
        new DdevRunnerImpl().delete(getProject());
        Mockito.verify(this.runner).runOnSuccess(Mockito.any(), Mockito.eq("DDEV Delete"), onSuccess.capture());
        onSuccess.getValue().run();
        Assertions.assertTrue(missingUpdated.await(10, TimeUnit.SECONDS));
        Mockito.verifyNoInteractions(notifier);

        if (!SystemInfo.isWindows) {
            final Path ddevDir = Path.of(getProject().getBasePath()).resolve(".ddev");
            Files.createDirectories(ddevDir);
            final Path config = ddevDir.resolve("config.yaml");
            Files.writeString(config, "name: test\n");
            if (ddevDir.toFile().setWritable(false)) {
                try {
                    Mockito.reset(this.runner);
                    final CountDownLatch failedUpdated = new CountDownLatch(1);
                    Mockito.doAnswer(invocation -> {
                        failedUpdated.countDown();
                        return null;
                    }).when(this.stateManager).updateConfiguration();

                    new DdevRunnerImpl().delete(getProject());
                    Mockito.verify(this.runner).runOnSuccess(Mockito.any(), Mockito.eq("DDEV Delete"), onSuccess.capture());
                    onSuccess.getValue().run();
                    Assertions.assertTrue(failedUpdated.await(10, TimeUnit.SECONDS));
                    Mockito.verify(notifier).notifyDeleteDdevFolderFailed();
                } finally {
                    ddevDir.toFile().setWritable(true);
                    Files.deleteIfExists(config);
                    Files.deleteIfExists(ddevDir);
                }
            } else {
                Files.deleteIfExists(config);
                Files.deleteIfExists(ddevDir);
            }
        }
    }

    @Test
    void snapshotCommands() throws InterruptedException {
        final ArgumentCaptor<GeneralCommandLine> commandLine = ArgumentCaptor.forClass(GeneralCommandLine.class);

        new DdevRunnerImpl().createSnapshot(getProject());
        Mockito.verify(this.runner).run(commandLine.capture(), Mockito.eq("DDEV Create Snapshot"));
        Assertions.assertEquals("ddev snapshot", commandLine.getValue().getCommandLineString());

        Mockito.reset(this.runner);
        this.assertRunsAndRefreshesDescription(
                ddevRunner -> ddevRunner.restoreSnapshot(getProject(), "before-upgrade"),
                "ddev snapshot restore before-upgrade",
                "DDEV Restore Snapshot"
        );

        Mockito.reset(this.runner);
        new DdevRunnerImpl().deleteSnapshot(getProject(), "before-upgrade");
        Mockito.verify(this.runner).run(commandLine.capture(), Mockito.eq("DDEV Delete Snapshot"));
        Assertions.assertEquals("ddev snapshot --cleanup --name before-upgrade --yes", commandLine.getValue().getCommandLineString());

        Mockito.reset(this.runner);
        new DdevRunnerImpl().clearSnapshots(getProject());
        Mockito.verify(this.runner).run(commandLine.capture(), Mockito.eq("DDEV Clear Snapshots"));
        Assertions.assertEquals("ddev snapshot --cleanup --yes", commandLine.getValue().getCommandLineString());
    }

    @Test
    void snapshotCommandsRejectInvalidNames() {
        final DdevRunnerImpl ddevRunner = new DdevRunnerImpl();
        final Project project = getProject();
        Assertions.assertThrows(IllegalArgumentException.class, () -> ddevRunner.restoreSnapshot(project, ""));
        Assertions.assertThrows(IllegalArgumentException.class, () -> ddevRunner.restoreSnapshot(project, "--latest"));
        Assertions.assertThrows(IllegalArgumentException.class, () -> ddevRunner.deleteSnapshot(project, "  "));
        Assertions.assertThrows(IllegalArgumentException.class, () -> ddevRunner.deleteSnapshot(project, "-f"));
        Mockito.verifyNoInteractions(this.runner);
    }

    @Test
    void importAndExportDatabase() throws InterruptedException {
        final ArgumentCaptor<GeneralCommandLine> commandLine = ArgumentCaptor.forClass(GeneralCommandLine.class);
        final ArgumentCaptor<Runnable> onSuccess = ArgumentCaptor.forClass(Runnable.class);
        final CountDownLatch updated = new CountDownLatch(1);
        Mockito.doAnswer(invocation -> {
            updated.countDown();
            return null;
        }).when(this.stateManager).updateDescription();

        new DdevRunnerImpl().importDatabase(getProject(), "/tmp/dump.sql.gz");
        Mockito.verify(this.runner).runOnSuccess(commandLine.capture(), Mockito.eq("DDEV Import Database"), onSuccess.capture());
        Assertions.assertEquals("ddev import-db --file=/tmp/dump.sql.gz", commandLine.getValue().getCommandLineString());
        onSuccess.getValue().run();
        Assertions.assertTrue(updated.await(10, TimeUnit.SECONDS));

        Mockito.reset(this.runner);
        new DdevRunnerImpl().exportDatabase(getProject(), "/tmp/out.sql.gz");
        Mockito.verify(this.runner).run(commandLine.capture(), Mockito.eq("DDEV Export Database"));
        Assertions.assertEquals("ddev export-db --file=/tmp/out.sql.gz", commandLine.getValue().getCommandLineString());
    }

    @Test
    void resolveDatabaseFileMapsWslPathsOffEdtAndAbortsWhenUnmapped() throws InterruptedException {
        final CountDownLatch mappedLatch = new CountDownLatch(1);
        final AtomicReference<String> resolved = new AtomicReference<>();
        final AtomicBoolean mappedOnEdt = new AtomicBoolean(true);

        DdevRunnerImpl.resolveDatabaseFile(
                getProject(),
                "C:\\dumps\\db.sql",
                "DDEV Import Database",
                true,
                (path, workDir) -> {
                    mappedOnEdt.set(ApplicationManager.getApplication().isDispatchThread());
                    return "/mnt/c/dumps/db.sql";
                },
                commandPath -> {
                    resolved.set(commandPath);
                    mappedLatch.countDown();
                }
        );

        Assertions.assertTrue(mappedLatch.await(10, TimeUnit.SECONDS));
        Assertions.assertFalse(mappedOnEdt.get());
        Assertions.assertEquals("/mnt/c/dumps/db.sql", resolved.get());

        final CountDownLatch dialogShown = new CountDownLatch(1);
        final AtomicBoolean callbackCalled = new AtomicBoolean(false);
        TestDialogManager.setTestDialog(message -> {
            dialogShown.countDown();
            return Messages.OK;
        });

        DdevRunnerImpl.resolveDatabaseFile(
                getProject(),
                "Z:\\unmapped.sql",
                "DDEV Import Database",
                true,
                (path, workDir) -> null,
                commandPath -> callbackCalled.set(true)
        );

        final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (dialogShown.getCount() > 0 && System.nanoTime() < deadline) {
            ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);
        }
        Assertions.assertEquals(0, dialogShown.getCount());
        Assertions.assertFalse(callbackCalled.get());
    }

    @Test
    void runHostCommandInstallAddOnAndRestartWithCallback() throws InterruptedException {
        final ArgumentCaptor<GeneralCommandLine> commandLine = ArgumentCaptor.forClass(GeneralCommandLine.class);
        new DdevRunnerImpl().runHostCommand(getProject(), "dbeaver");
        Mockito.verify(this.runner).run(commandLine.capture(), Mockito.eq("DDEV dbeaver"));
        Assertions.assertEquals("ddev dbeaver", commandLine.getValue().getCommandLineString());

        Mockito.reset(this.runner);
        final ArgumentCaptor<Runnable> onSuccess = ArgumentCaptor.forClass(Runnable.class);
        final AtomicBoolean callbackRan = new AtomicBoolean(false);
        final CountDownLatch updated = new CountDownLatch(2);
        Mockito.doAnswer(invocation -> {
            updated.countDown();
            return null;
        }).when(this.stateManager).updateDescription();

        new DdevRunnerImpl().installAddOn(getProject(), "ddev/ddev-adminer", () -> callbackRan.set(true));
        Mockito.verify(this.runner).runOnSuccess(commandLine.capture(), Mockito.eq("DDEV Install Add-On ddev/ddev-adminer"), onSuccess.capture());
        Assertions.assertEquals("ddev add-on get ddev/ddev-adminer", commandLine.getValue().getCommandLineString());
        onSuccess.getValue().run();
        Assertions.assertTrue(callbackRan.get());

        Mockito.reset(this.runner);
        callbackRan.set(false);
        new DdevRunnerImpl().restart(getProject(), () -> callbackRan.set(true));
        Mockito.verify(this.runner).runOnSuccess(commandLine.capture(), Mockito.eq("DDEV Restart"), onSuccess.capture());
        Assertions.assertEquals("ddev restart", commandLine.getValue().getCommandLineString());
        onSuccess.getValue().run();
        Assertions.assertTrue(callbackRan.get());
        Assertions.assertTrue(updated.await(10, TimeUnit.SECONDS));

        Mockito.reset(this.runner);
        final CountDownLatch nullCallbacksUpdated = new CountDownLatch(2);
        Mockito.doAnswer(invocation -> {
            nullCallbacksUpdated.countDown();
            return null;
        }).when(this.stateManager).updateDescription();

        new DdevRunnerImpl().installAddOn(getProject(), "ddev/ddev-adminer", null);
        Mockito.verify(this.runner).runOnSuccess(Mockito.any(), Mockito.eq("DDEV Install Add-On ddev/ddev-adminer"), onSuccess.capture());
        onSuccess.getValue().run();

        Mockito.reset(this.runner);
        new DdevRunnerImpl().restart(getProject(), null);
        Mockito.verify(this.runner).runOnSuccess(Mockito.any(), Mockito.eq("DDEV Restart"), onSuccess.capture());
        onSuccess.getValue().run();
        Assertions.assertTrue(nullCallbacksUpdated.await(10, TimeUnit.SECONDS));
    }

    @Test
    void share() {
        final ArgumentCaptor<GeneralCommandLine> commandLine = ArgumentCaptor.forClass(GeneralCommandLine.class);

        new DdevRunnerImpl().share(getProject());

        Mockito.verify(this.runner).run(commandLine.capture(), Mockito.eq("DDEV Share"));
        Assertions.assertEquals("ddev share", commandLine.getValue().getCommandLineString());
        Assertions.assertEquals("true", commandLine.getValue().getEnvironment().get("DDEV_NONINTERACTIVE"));
    }

    @Test
    void configPassesProviderArguments() throws InterruptedException {
        ExtensionTestUtil.maskExtensions(CONFIG_ARGUMENT_PROVIDER_EP, List.of(project -> List.of("--php-version=8.3")), getTestRootDisposable());

        final Runnable afterCompletion = this.runConfig("ddev config --auto --php-version=8.3");
        this.assertUpdatesConfiguration(afterCompletion);
    }

    @Test
    void configOpensExistingConfigFile() throws InterruptedException {
        ExtensionTestUtil.maskExtensions(CONFIG_ARGUMENT_PROVIDER_EP, List.of(), getTestRootDisposable());
        final VirtualFile config = myFixture.addFileToProject(".ddev/config.yaml", "name: test\n").getVirtualFile();
        Mockito.when(this.configLoader.load()).thenReturn(config);

        final Runnable afterCompletion = this.runConfig("ddev config --auto");
        this.assertUpdatesConfiguration(afterCompletion);

        Assertions.assertTrue(FileEditorManager.getInstance(getProject()).isFileOpen(config));
    }

    @Test
    void configSkipsDeletedConfigFile() throws InterruptedException {
        ExtensionTestUtil.maskExtensions(CONFIG_ARGUMENT_PROVIDER_EP, List.of(), getTestRootDisposable());
        final VirtualFile config = Mockito.mock(VirtualFile.class);
        Mockito.when(config.exists()).thenReturn(false);
        Mockito.when(this.configLoader.load()).thenReturn(config);

        final Runnable afterCompletion = this.runConfig("ddev config --auto");
        this.assertUpdatesConfiguration(afterCompletion);

        Mockito.verify(config).exists();
    }

    @Test
    void configWithoutConfigFile() throws InterruptedException {
        ExtensionTestUtil.maskExtensions(CONFIG_ARGUMENT_PROVIDER_EP, List.of(), getTestRootDisposable());
        Mockito.when(this.configLoader.load()).thenReturn(null);

        final Runnable afterCompletion = this.runConfig("ddev config --auto");
        this.assertUpdatesConfiguration(afterCompletion);

        Mockito.verify(this.configLoader).load();
    }

    @Test
    void lookupReturnsRegisteredService() {
        Assertions.assertInstanceOf(DdevRunnerImpl.class, DdevRunner.getInstance());
    }

    private Runnable runConfig(String expectedCommandLine) {
        final ArgumentCaptor<GeneralCommandLine> commandLine = ArgumentCaptor.forClass(GeneralCommandLine.class);
        final ArgumentCaptor<Runnable> afterCompletion = ArgumentCaptor.forClass(Runnable.class);

        new DdevRunnerImpl().config(getProject());

        Mockito.verify(this.runner).run(commandLine.capture(), Mockito.eq("DDEV Config"), afterCompletion.capture());
        Assertions.assertEquals(expectedCommandLine, commandLine.getValue().getCommandLineString());

        return afterCompletion.getValue();
    }

    private void assertUpdatesConfiguration(Runnable afterCompletion) throws InterruptedException {
        final CountDownLatch updated = new CountDownLatch(1);
        Mockito.doAnswer(invocation -> {
            updated.countDown();
            return null;
        }).when(this.stateManager).updateConfiguration();

        ApplicationManager.getApplication().invokeAndWait(afterCompletion);

        Assertions.assertTrue(updated.await(10, TimeUnit.SECONDS));
    }

    private void assertRunsAndRefreshesDescription(Consumer<DdevRunner> action, String expectedCommandLine, String expectedTitle) throws InterruptedException {
        final ArgumentCaptor<GeneralCommandLine> commandLine = ArgumentCaptor.forClass(GeneralCommandLine.class);
        final ArgumentCaptor<Runnable> afterCompletion = ArgumentCaptor.forClass(Runnable.class);
        final CountDownLatch updated = new CountDownLatch(1);
        Mockito.doAnswer(invocation -> {
            updated.countDown();
            return null;
        }).when(this.stateManager).updateDescription();

        action.accept(new DdevRunnerImpl());

        Mockito.verify(this.runner).run(commandLine.capture(), Mockito.eq(expectedTitle), afterCompletion.capture());
        Assertions.assertEquals(expectedCommandLine, commandLine.getValue().getCommandLineString());
        Assertions.assertEquals(Path.of(getProject().getBasePath()), commandLine.getValue().getWorkDirectory().toPath());

        afterCompletion.getValue().run();

        Assertions.assertTrue(updated.await(10, TimeUnit.SECONDS));
    }
}
