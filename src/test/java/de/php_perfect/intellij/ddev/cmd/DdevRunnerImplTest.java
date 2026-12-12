package de.php_perfect.intellij.ddev.cmd;

import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.execution.wsl.WSLDistribution;
import com.intellij.execution.wsl.WslPath;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.extensions.ExtensionPointName;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.project.Project;
import de.php_perfect.intellij.ddev.notification.DdevNotifier;
import de.php_perfect.intellij.ddev.util.DdevProjectRoot;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.ui.TestDialog;
import com.intellij.openapi.ui.TestDialogManager;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.ExtensionTestUtil;
import com.intellij.testFramework.ServiceContainerUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import de.php_perfect.intellij.ddev.DdevConfigArgumentProvider;
import de.php_perfect.intellij.ddev.actions.DdevStateStub;
import de.php_perfect.intellij.ddev.settings.DdevSettingsState;
import de.php_perfect.intellij.ddev.state.DdevConfigLoader;
import de.php_perfect.intellij.ddev.state.DdevStateManager;
import de.php_perfect.intellij.ddev.state.State;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

final class DdevRunnerImplTest extends BasePlatformTestCase {
    private static final ExtensionPointName<DdevConfigArgumentProvider> CONFIG_ARGUMENT_PROVIDER_EP = ExtensionPointName.create("de.php_perfect.intellij.ddev.ddevConfigArgumentProvider");

    private Runner runner;
    private DdevStateManager stateManager;
    private DdevConfigLoader configLoader;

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
        ServiceContainerUtil.replaceService(project, Runner.class, this.runner, getTestRootDisposable());
        ServiceContainerUtil.replaceService(project, DdevStateManager.class, this.stateManager, getTestRootDisposable());
        ServiceContainerUtil.replaceService(project, DdevConfigLoader.class, this.configLoader, getTestRootDisposable());
    }

    @Override
    @AfterEach
    protected void tearDown() throws Exception {
        final DdevSettingsState settings = DdevSettingsState.getInstance(getProject());
        settings.createSnapshotOnStop = false;
        settings.omitSnapshotOnDelete = false;
        settings.deleteDdevFolderOnDelete = false;
        super.tearDown();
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
    void powerOff() throws InterruptedException {
        this.assertRunsAndRefreshesDescription(ddevRunner -> ddevRunner.powerOff(getProject()), "ddev poweroff", "DDEV Power Off");
    }

    @Test
    void stopCreatesSnapshotWhenConfigured() throws InterruptedException {
        DdevSettingsState.getInstance(getProject()).createSnapshotOnStop = true;
        this.assertRunsAndRefreshesDescription(ddevRunner -> ddevRunner.stop(getProject()), "ddev stop --snapshot", "DDEV Stop");
    }

    @Test
    void delete(@org.junit.jupiter.api.io.TempDir Path root) throws Exception {
        Files.writeString(Files.createDirectory(root.resolve(".ddev")).resolve("config.yaml"), "name: current");
        final ArgumentCaptor<GeneralCommandLine> commandLine = ArgumentCaptor.forClass(GeneralCommandLine.class);
        final ArgumentCaptor<Runnable> afterSuccess = ArgumentCaptor.forClass(Runnable.class);
        final CountDownLatch updated = new CountDownLatch(1);
        Mockito.doAnswer(invocation -> {
            updated.countDown();
            return null;
        }).when(this.stateManager).updateDescription();

        new DdevRunnerImpl().delete(getProject(), DatabaseTarget.capture(getProject(), root.toString()),
                DatabaseTarget.DeleteOptions.from(getProject()));

        Mockito.verify(this.runner).runOnSuccess(commandLine.capture(), Mockito.eq("DDEV Delete"), afterSuccess.capture());
        Assertions.assertEquals("ddev delete --yes --omit-snapshot=false", commandLine.getValue().getCommandLineString());

        afterSuccess.getValue().run();

        Assertions.assertTrue(updated.await(10, TimeUnit.SECONDS));
    }

    private void registerRoot(String root) throws CommandFailedException {
        final Ddev registry = Mockito.mock(Ddev.class);
        ServiceContainerUtil.replaceService(ApplicationManager.getApplication(), Ddev.class, registry, getTestRootDisposable());
        Mockito.when(registry.listProjects("ddev", getProject())).thenReturn(List.of(
                DdevProject.builder().name("my-site").appRoot(root).build()));
    }

    @Test
    void namedDeleteOverridesTheGlobalSnapshotDefaultUnlessExplicitlySkipped() throws Exception {
        this.registerRoot("/tmp/my-site");
        final DdevRunnerImpl commandsRunner = new DdevRunnerImpl();
        final ArgumentCaptor<GeneralCommandLine> commands = ArgumentCaptor.forClass(GeneralCommandLine.class);
        commandsRunner.deleteProject(getProject(), "my-site", "/tmp/my-site", null);
        Mockito.verify(this.runner, Mockito.timeout(5000)).runOnSuccess(Mockito.any(), Mockito.anyString(), Mockito.any());
        DdevSettingsState.getInstance(getProject()).omitSnapshotOnDelete = true;
        commandsRunner.deleteProject(getProject(), "my-site", "/tmp/my-site", null);

        Mockito.verify(this.runner, Mockito.timeout(5000).times(2)).runOnSuccess(commands.capture(), Mockito.anyString(), Mockito.any());
        Assertions.assertEquals("ddev delete my-site --yes --omit-snapshot=false", commands.getAllValues().getFirst().getCommandLineString());
        Assertions.assertEquals("ddev delete my-site --yes --omit-snapshot", commands.getAllValues().getLast().getCommandLineString());
    }

    @Test
    void deleteOmitsSnapshotAndRemovesDdevFolderWhenConfigured() throws Exception {
        final Path tempRoot = Files.createTempDirectory("ddev-delete-test");
        final Path ddevDir = Files.createDirectories(tempRoot.resolve(".ddev"));
        Files.writeString(ddevDir.resolve("config.yaml"), "name: test\n");
        try {
            DdevSettingsState.getInstance(getProject()).omitSnapshotOnDelete = true;
            DdevSettingsState.getInstance(getProject()).deleteDdevFolderOnDelete = true;

            final ArgumentCaptor<GeneralCommandLine> commandLine = ArgumentCaptor.forClass(GeneralCommandLine.class);
            final ArgumentCaptor<Runnable> afterSuccess = ArgumentCaptor.forClass(Runnable.class);
            final CountDownLatch callbackRan = new CountDownLatch(1);

            this.registerRoot(tempRoot.toString());
            new DdevRunnerImpl().deleteProject(getProject(), "my-site", tempRoot.toString(), callbackRan::countDown);

            Mockito.verify(this.runner, Mockito.timeout(5000)).runOnSuccess(commandLine.capture(), Mockito.eq("DDEV Delete my-site"), afterSuccess.capture());
            Assertions.assertEquals("ddev delete my-site --yes --omit-snapshot", commandLine.getValue().getCommandLineString());

            afterSuccess.getValue().run();

            Assertions.assertTrue(callbackRan.await(10, TimeUnit.SECONDS));
            Assertions.assertFalse(Files.exists(ddevDir));
        } finally {
            Files.deleteIfExists(tempRoot);
        }
    }

    @Test
    void deleteKeepsReplacementConfigurationAndWarns(@org.junit.jupiter.api.io.TempDir Path root) throws Exception {
        final Path config = Files.createDirectory(root.resolve(".ddev")).resolve("config.yaml");
        Files.writeString(config, "name: my-site");
        DdevSettingsState.getInstance(getProject()).deleteDdevFolderOnDelete = true;
        final DdevNotifier notifier = Mockito.mock(DdevNotifier.class);
        ServiceContainerUtil.replaceService(getProject(), DdevNotifier.class, notifier, getTestRootDisposable());
        final ArgumentCaptor<Runnable> success = ArgumentCaptor.forClass(Runnable.class);
        final CountDownLatch done = new CountDownLatch(1);
        this.registerRoot(root.toString());
        new DdevRunnerImpl().deleteProject(getProject(), "my-site", root.toString(), done::countDown);
        Mockito.verify(this.runner, Mockito.timeout(5000)).runOnSuccess(Mockito.any(), Mockito.anyString(), success.capture());
        Files.writeString(config, "name: new-project");
        success.getValue().run();
        Assertions.assertTrue(done.await(10, TimeUnit.SECONDS));
        Assertions.assertEquals("name: new-project", Files.readString(config));
        Mockito.verify(notifier).notifyDeleteCleanupSkipped();
    }

    @Test
    void snapshotAndDatabaseCommandsBuildExpectedCommandLines() throws Exception {
        final DatabaseTarget target = this.target();
        final Ddev catalog = Mockito.mock(Ddev.class);
        ServiceContainerUtil.replaceService(ApplicationManager.getApplication(), Ddev.class, catalog, getTestRootDisposable());
        final Snapshot snapshot = new Snapshot("before-update", "2026-01-02");
        Mockito.when(catalog.listSnapshots("ddev", getProject(), target.root())).thenReturn(List.of(snapshot));
        final DdevRunnerImpl ddevRunner = new DdevRunnerImpl();

        ddevRunner.createSnapshot(getProject());
        final ArgumentCaptor<GeneralCommandLine> createCaptor = ArgumentCaptor.forClass(GeneralCommandLine.class);
        Mockito.verify(this.runner).run(createCaptor.capture(), Mockito.eq("DDEV Create Snapshot"));
        Assertions.assertEquals("ddev snapshot", createCaptor.getValue().getCommandLineString());

        ddevRunner.restoreSnapshot(getProject(), target, snapshot);
        dispatchEvents();
        final ArgumentCaptor<GeneralCommandLine> restoreCaptor = ArgumentCaptor.forClass(GeneralCommandLine.class);
        Mockito.verify(this.runner).run(restoreCaptor.capture(), Mockito.eq("DDEV Restore Snapshot"), Mockito.any(Runnable.class));
        Assertions.assertEquals("ddev snapshot restore before-update", restoreCaptor.getValue().getCommandLineString());

        ddevRunner.deleteSnapshot(getProject(), target, snapshot);
        dispatchEvents();
        final ArgumentCaptor<GeneralCommandLine> deleteSnapCaptor = ArgumentCaptor.forClass(GeneralCommandLine.class);
        Mockito.verify(this.runner).run(deleteSnapCaptor.capture(), Mockito.eq("DDEV Delete Snapshot"));
        Assertions.assertEquals("ddev snapshot --cleanup --name before-update --yes", deleteSnapCaptor.getValue().getCommandLineString());

        ddevRunner.clearSnapshots(getProject());
        final ArgumentCaptor<GeneralCommandLine> clearCaptor = ArgumentCaptor.forClass(GeneralCommandLine.class);
        Mockito.verify(this.runner).run(clearCaptor.capture(), Mockito.eq("DDEV Clear Snapshots"), Mockito.isNull());
        Assertions.assertEquals("ddev snapshot --cleanup --yes", clearCaptor.getValue().getCommandLineString());

        ddevRunner.importDatabase(getProject(), "/tmp/dump.sql.gz");
        final ArgumentCaptor<GeneralCommandLine> importCaptor = ArgumentCaptor.forClass(GeneralCommandLine.class);
        final ArgumentCaptor<Runnable> importCallback = ArgumentCaptor.forClass(Runnable.class);
        Mockito.verify(this.runner).runOnSuccess(importCaptor.capture(), Mockito.eq("DDEV Import Database"), importCallback.capture());
        Assertions.assertEquals("ddev import-db --file=/tmp/dump.sql.gz", importCaptor.getValue().getCommandLineString());
        importCallback.getValue().run();

        ddevRunner.exportDatabase(getProject(), target, "/tmp/out.sql.gz");
        final ArgumentCaptor<GeneralCommandLine> exportCaptor = ArgumentCaptor.forClass(GeneralCommandLine.class);
        Mockito.verify(this.runner).run(exportCaptor.capture(), Mockito.eq("DDEV Export Database"));
        Assertions.assertEquals("ddev export-db --file=/tmp/out.sql.gz", exportCaptor.getValue().getCommandLineString());

        ddevRunner.runHostCommand(getProject(), null, "dbeaver");
        final ArgumentCaptor<GeneralCommandLine> hostCaptor = ArgumentCaptor.forClass(GeneralCommandLine.class);
        Mockito.verify(this.runner).run(hostCaptor.capture(), Mockito.eq("DDEV dbeaver"));
        Assertions.assertEquals("ddev dbeaver", hostCaptor.getValue().getCommandLineString());

        final CountDownLatch addOnDone = new CountDownLatch(1);
        ddevRunner.installAddOn(getProject(), target, "ddev/ddev-phpmyadmin", addOnDone::countDown);
        final ArgumentCaptor<GeneralCommandLine> addOnCaptor = ArgumentCaptor.forClass(GeneralCommandLine.class);
        final ArgumentCaptor<Runnable> addOnCallback = ArgumentCaptor.forClass(Runnable.class);
        Mockito.verify(this.runner).runOnSuccess(addOnCaptor.capture(), Mockito.eq("DDEV Install Add-On ddev/ddev-phpmyadmin"), addOnCallback.capture());
        Assertions.assertEquals("ddev add-on get ddev/ddev-phpmyadmin", addOnCaptor.getValue().getCommandLineString());
        addOnCallback.getValue().run();
        Assertions.assertEquals(0, addOnDone.getCount());

        final CountDownLatch restartDone = new CountDownLatch(1);
        ddevRunner.restartDatabaseProject(getProject(), target, restartDone::countDown);
        final ArgumentCaptor<GeneralCommandLine> restartCaptor = ArgumentCaptor.forClass(GeneralCommandLine.class);
        final ArgumentCaptor<Runnable> restartCallback = ArgumentCaptor.forClass(Runnable.class);
        Mockito.verify(this.runner).runOnSuccess(restartCaptor.capture(), Mockito.eq("DDEV Restart " + target.root()), restartCallback.capture());
        Assertions.assertEquals("ddev restart", restartCaptor.getValue().getCommandLineString());
        Assertions.assertEquals(Path.of(target.root()), restartCaptor.getValue().getWorkDirectory().toPath());
        restartCallback.getValue().run();
        Assertions.assertEquals(0, restartDone.getCount());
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

    @Test
    void deleteKeepsTheOriginalRootAfterNestedProjectAppears() throws Exception {
        Path parent = Files.createTempDirectory("review-569-");
        Path child = Files.createDirectories(parent.resolve("child"));
        Files.writeString(Files.createDirectories(parent.resolve(".ddev")).resolve("config.yaml"), "name: parent");
        Project project = Mockito.mock(Project.class);
        Mockito.when(project.getBasePath()).thenReturn(child.toString());
        var cache = new java.util.HashMap<Object, Object>();
        Mockito.doAnswer(call -> cache.put(call.getArgument(0), call.getArgument(1)))
                .when(project)
                .putUserData(Mockito.any(), Mockito.any());
        Mockito.doAnswer(call -> cache.get(call.getArgument(0))).when(project).getUserData(Mockito.any());
        Mockito.when(project.getService(Runner.class)).thenReturn(this.runner);
        Mockito.when(project.getService(DdevStateManager.class)).thenReturn(this.stateManager);
        final var settings = new DdevSettingsState();
        settings.deleteDdevFolderOnDelete = true;
        Mockito.when(project.getService(DdevSettingsState.class)).thenReturn(settings);
        var done = new CountDownLatch(1);
        Mockito.doAnswer(call -> {
                   done.countDown();
                   return null;
               })
                .when(this.stateManager)
                .updateConfiguration();
        var cmd = ArgumentCaptor.forClass(GeneralCommandLine.class);
        var success = ArgumentCaptor.forClass(Runnable.class);
        try {
            new DdevRunnerImpl().delete(project, DatabaseTarget.capture(project, null), DatabaseTarget.DeleteOptions.from(project));
            Mockito.verify(this.runner).runOnSuccess(cmd.capture(), Mockito.anyString(), success.capture());
            Assertions.assertEquals(parent, cmd.getValue().getWorkDirectory().toPath());
            var nested = Files.writeString(
                    Files.createDirectories(child.resolve(".ddev")).resolve("config.yaml"), "name: child");
            DdevProjectRoot.refresh(project);
            success.getValue().run();
            Assertions.assertTrue(done.await(10, TimeUnit.SECONDS));
            Assertions.assertFalse(Files.exists(parent.resolve(".ddev")));
            Assertions.assertTrue(
                    Files.exists(nested), "Child config deleted after command was launched against parent");
        } finally {
            try (var paths = Files.walk(parent)) {
                for (Path path : paths.sorted(java.util.Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "  ", "--latest", "-h"})
    void rejectsAmbiguousSnapshotNamesAtTheCommandBoundary(String name) throws Exception {
        final var target = this.target();
        final var project = getProject();
        final var snapshot = new Snapshot(name, null);
        final DdevRunnerImpl commands = new DdevRunnerImpl();
        Assertions.assertThrows(IllegalArgumentException.class, () -> commands.deleteSnapshot(project, target, snapshot));
        Assertions.assertThrows(IllegalArgumentException.class, () -> commands.restoreSnapshot(project, target, snapshot));
        Mockito.verifyNoInteractions(this.runner);
    }

    @Test
    void refusesToDeleteIfTheNamedProjectMovedOrHasNoRoot() throws Exception {
        this.registerRoot("/new/site");
        Assertions.assertFalse(ProjectDeletion.stillRegistered(getProject(), "ddev", "my-site", "/old/site"));
        Assertions.assertFalse(ProjectDeletion.stillRegistered(getProject(), "ddev", "my-site", null));
        Assertions.assertTrue(ProjectDeletion.stillRegistered(getProject(), "ddev", "my-site", "/new/site"));
    }

    private static void dispatchEvents() {
        ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);
    }

    private DatabaseTarget target() throws Exception {
        DdevStateStub.writeConfig(getProject(), getTestRootDisposable());
        return DatabaseTarget.capture(getProject(), null);
    }

    @Test
    void rechecksSnapshotIdentityAfterSelection() throws Exception {
        final var target = this.target();
        final var catalog = Mockito.mock(Ddev.class);
        ServiceContainerUtil.replaceService(ApplicationManager.getApplication(), Ddev.class, catalog, getTestRootDisposable());
        final var snapshot = new Snapshot("save", "2026-01-02", "mysql_8.0", "zstd", 100);
        final var other = new Snapshot("save", "2026-01-02", "mariadb_11.8", "zstd", 100);
        Mockito.when(catalog.listSnapshots("ddev", getProject(), target.root()))
                .thenReturn(List.of(snapshot, other))
                .thenReturn(List.of(other))
                .thenReturn(List.of())
                .thenThrow(new CommandFailedException("unavailable"));
        final var messages = new java.util.ArrayList<String>();
        final TestDialog previous = TestDialogManager.setTestDialog(message -> {
            messages.add(message);
            return 0;
        });
        try {
            final var commands = new DdevRunnerImpl();
            for (int i = 0; i < 2; i++) {
                commands.deleteSnapshot(getProject(), target, snapshot);
                dispatchEvents();
                commands.restoreSnapshot(getProject(), target, snapshot);
                dispatchEvents();
            }
            Assertions.assertEquals(4, messages.size());
            Mockito.verifyNoInteractions(this.runner);
        } finally {
            TestDialogManager.setTestDialog(previous);
        }
    }

    @Test
    void refusesUnmappedFilesInsteadOfWritingWindowsPathsInTheWslProject() throws Exception {
        final DatabaseTarget target = this.target();
        final WSLDistribution distribution = Mockito.mock(WSLDistribution.class);
        final var commands = new DdevRunnerImpl();
        final TestDialog previous = TestDialogManager.setTestDialog(TestDialog.OK);
        try (var paths = Mockito.mockStatic(WslPath.class)) {
            paths.when(() -> WslPath.getDistributionByWindowsUncPath(target.root())).thenReturn(distribution);
            Mockito.when(distribution.getWslPath(Mockito.any(Path.class))).thenReturn(null)
                    .thenThrow(new IllegalArgumentException("Different distribution"));
            commands.exportDatabase(getProject(), target, "Z:/backup.sql");
            commands.importDatabase(getProject(), target, "Z:/backup.sql");
            Mockito.verify(distribution, Mockito.times(2)).getWslPath(Mockito.any(Path.class));
            Mockito.verifyNoInteractions(this.runner);
        } finally {
            TestDialogManager.setTestDialog(previous);
        }
    }

    @Test
    void refusesToRestartOrDeleteAReplacementCheckout() throws Exception {
        final DatabaseTarget target = this.target();
        Files.writeString(Path.of(target.root(), ".ddev", "config.yaml"), "name: replacement");
        final TestDialog previous = TestDialogManager.setTestDialog(TestDialog.OK);
        try {
            final var commands = new DdevRunnerImpl();
            commands.restartDatabaseProject(getProject(), target, null);
            commands.delete(getProject(), target, DatabaseTarget.DeleteOptions.from(getProject()));
            commands.installAddOn(getProject(), target, "ddev/ddev-adminer", null);
            commands.exportDatabase(getProject(), target, "db.sql");
            Mockito.verifyNoInteractions(this.runner);
        } finally {
            TestDialogManager.setTestDialog(previous);
        }
    }

    @Test
    void reviewStaleChildImport(@org.junit.jupiter.api.io.TempDir Path parent) throws Exception {
        this.staleChild(parent, true);
    }

    @Test
    void reviewStaleChildClear(@org.junit.jupiter.api.io.TempDir Path parent) throws Exception {
        this.staleChild(parent, false);
    }

    private void staleChild(Path parent, boolean importing) throws Exception {
        final Path child = Files.createDirectories(parent.resolve("child"));
        Files.writeString(Files.createDirectories(parent.resolve(".ddev")).resolve("config.yaml"), "name: parent");
        final Path config = Files.writeString(Files.createDirectories(child.resolve(".ddev")).resolve("config.yaml"), "name: child");
        Files.writeString(child.resolve("dump.sql"), "CREATE TABLE pr4_imported (id int);");
        final Project project = Mockito.mock(Project.class);
        Mockito.when(project.getBasePath()).thenReturn(child.toString());
        final var cache = new java.util.HashMap<Object, Object>();
        Mockito.doAnswer(call -> cache.put(call.getArgument(0), call.getArgument(1)))
                .when(project).putUserData(Mockito.any(), Mockito.any());
        Mockito.doAnswer(call -> cache.get(call.getArgument(0))).when(project).getUserData(Mockito.any());
        Mockito.when(project.getService(Runner.class)).thenReturn(this.runner);
        Mockito.when(project.getService(DdevStateManager.class)).thenReturn(this.stateManager);
        Mockito.when(project.getService(DdevSettingsState.class)).thenReturn(new DdevSettingsState());
        Assertions.assertEquals(child, Path.of(DdevProjectRoot.of(project)));
        Files.delete(config);
        Assertions.assertEquals(parent, Path.of(DdevProjectRoot.find(child.toString())));
        if (importing) {
            new DdevRunnerImpl().importDatabase(project, child.resolve("dump.sql").toString());
        } else {
            new DdevRunnerImpl().clearSnapshots(project);
        }
        Mockito.verifyNoInteractions(this.runner);
    }
}
