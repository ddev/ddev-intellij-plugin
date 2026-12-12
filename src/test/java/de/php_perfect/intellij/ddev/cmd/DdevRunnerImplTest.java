package de.php_perfect.intellij.ddev.cmd;

import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.extensions.ExtensionPointName;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.TestDialog;
import com.intellij.openapi.ui.TestDialogManager;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.testFramework.ExtensionTestUtil;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.ServiceContainerUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import de.php_perfect.intellij.ddev.DdevConfigArgumentProvider;
import de.php_perfect.intellij.ddev.state.DdevConfigLoader;
import de.php_perfect.intellij.ddev.state.DdevStateManager;
import de.php_perfect.intellij.ddev.state.State;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

final class DdevRunnerImplTest extends BasePlatformTestCase {
    private static final ExtensionPointName<DdevConfigArgumentProvider> CONFIG_ARGUMENT_PROVIDER_EP = ExtensionPointName.create("de.php_perfect.intellij.ddev.ddevConfigArgumentProvider");

    private Runner runner;
    private Ddev ddev;
    private DdevStateManager stateManager;
    private DdevConfigLoader configLoader;

    @Override
    @BeforeEach
    protected void setUp() throws Exception {
        super.setUp();

        this.runner = Mockito.mock(Runner.class);
        this.ddev = Mockito.mock(Ddev.class);
        this.stateManager = Mockito.mock(DdevStateManager.class);
        this.configLoader = Mockito.mock(DdevConfigLoader.class);

        final State state = Mockito.mock(State.class);
        Mockito.when(state.getDdevBinary()).thenReturn("ddev");
        Mockito.when(this.stateManager.getState()).thenReturn(state);

        final Project project = getProject();
        Mockito.when(this.ddev.supportsSeedSnapshot(Mockito.eq("ddev"), Mockito.eq(project), Mockito.nullable(String.class)))
                .thenReturn(true);
        ServiceContainerUtil.replaceService(ApplicationManager.getApplication(), Ddev.class, this.ddev, getTestRootDisposable());
        ServiceContainerUtil.replaceService(project, Runner.class, this.runner, getTestRootDisposable());
        ServiceContainerUtil.replaceService(project, DdevStateManager.class, this.stateManager, getTestRootDisposable());
        ServiceContainerUtil.replaceService(project, DdevConfigLoader.class, this.configLoader, getTestRootDisposable());
    }

    @Override
    @AfterEach
    protected void tearDown() throws Exception {
        try {
            TestDialogManager.setTestDialog(TestDialog.DEFAULT);
        } finally {
            super.tearDown();
        }
    }

    @Test
    void rejectsInvalidHostnameLabelsBeforeUnlisting() {
        Assertions.assertTrue(DdevRunnerImpl.isValidProjectName("test.example"));
        Assertions.assertFalse(DdevRunnerImpl.isValidProjectName("test-.example"));
        Assertions.assertFalse(DdevRunnerImpl.isValidProjectName("new.-demo"));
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
    void delete() throws InterruptedException {
        this.assertRunsAndRefreshesDescription(ddevRunner -> ddevRunner.delete(getProject()), "ddev delete", "DDEV Delete");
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

    @Test
    void quickActionsAndAddOnCommandsBuildExpectedCommandLines() {
        final DdevRunnerImpl ddevRunner = new DdevRunnerImpl();

        ddevRunner.enableXdebug(getProject());
        final ArgumentCaptor<GeneralCommandLine> enableCaptor = ArgumentCaptor.forClass(GeneralCommandLine.class);
        Mockito.verify(this.runner).run(enableCaptor.capture(), Mockito.eq("DDEV Enable Xdebug"), Mockito.isNull());
        Assertions.assertEquals("ddev xdebug on", enableCaptor.getValue().getCommandLineString());

        ddevRunner.disableXdebug(getProject());
        final ArgumentCaptor<GeneralCommandLine> disableCaptor = ArgumentCaptor.forClass(GeneralCommandLine.class);
        Mockito.verify(this.runner).run(disableCaptor.capture(), Mockito.eq("DDEV Disable Xdebug"), Mockito.isNull());
        Assertions.assertEquals("ddev xdebug off", disableCaptor.getValue().getCommandLineString());

        ddevRunner.mutagenReset(getProject());
        final ArgumentCaptor<GeneralCommandLine> mutagenCaptor = ArgumentCaptor.forClass(GeneralCommandLine.class);
        final ArgumentCaptor<Runnable> mutagenCallback = ArgumentCaptor.forClass(Runnable.class);
        Mockito.verify(this.runner).run(mutagenCaptor.capture(), Mockito.eq("DDEV Mutagen Reset"), mutagenCallback.capture());
        Assertions.assertEquals("ddev mutagen reset", mutagenCaptor.getValue().getCommandLineString());
        mutagenCallback.getValue().run();

        ddevRunner.deleteImages(getProject());
        final ArgumentCaptor<GeneralCommandLine> deleteImagesCaptor = ArgumentCaptor.forClass(GeneralCommandLine.class);
        Mockito.verify(this.runner).run(deleteImagesCaptor.capture(), Mockito.eq("DDEV Delete Images"));
        Assertions.assertEquals("ddev delete images --all --yes", deleteImagesCaptor.getValue().getCommandLineString());

        ddevRunner.installAddOn(getProject(), "ddev/ddev-redis");
        final ArgumentCaptor<GeneralCommandLine> installCaptor = ArgumentCaptor.forClass(GeneralCommandLine.class);
        Mockito.verify(this.runner).runOnSuccess(installCaptor.capture(), Mockito.eq("DDEV Install Add-On ddev/ddev-redis"), Mockito.any(Runnable.class));
        Assertions.assertEquals("ddev add-on get ddev/ddev-redis", installCaptor.getValue().getCommandLineString());

        ddevRunner.removeAddOn(getProject(), "redis");
        final ArgumentCaptor<GeneralCommandLine> removeCaptor = ArgumentCaptor.forClass(GeneralCommandLine.class);
        Mockito.verify(this.runner).run(removeCaptor.capture(), Mockito.eq("DDEV Remove Add-On redis"), Mockito.any(Runnable.class));
        Assertions.assertEquals("ddev add-on remove redis", removeCaptor.getValue().getCommandLineString());
    }

    @Test
    void updateConfigUpdatesConfigurationAndRestartsOnlyWhenRunning() throws Exception {
        final CountDownLatch configUpdated = new CountDownLatch(1);
        final CountDownLatch descUpdated = new CountDownLatch(1);
        Mockito.doAnswer(inv -> {
            configUpdated.countDown();
            return null;
        }).when(this.stateManager).updateConfiguration();
        Mockito.doAnswer(inv -> {
            descUpdated.countDown();
            return null;
        }).when(this.stateManager).updateDescription();

        // Running project restarts after config
        Mockito.when(this.stateManager.getState().getDescription())
                .thenReturn(Description.builder().name("my-site").status(Description.Status.RUNNING).build());
        final ArgumentCaptor<GeneralCommandLine> configCmd = ArgumentCaptor.forClass(GeneralCommandLine.class);
        final ArgumentCaptor<Runnable> afterConfig = ArgumentCaptor.forClass(Runnable.class);
        new DdevRunnerImpl().updateConfig(getProject(), "--php-version=8.3");

        Mockito.verify(this.runner).runOnSuccess(configCmd.capture(), Mockito.eq("DDEV Config"), afterConfig.capture());
        Assertions.assertEquals("ddev config --php-version=8.3", configCmd.getValue().getCommandLineString());

        final ArgumentCaptor<GeneralCommandLine> restartCmd = ArgumentCaptor.forClass(GeneralCommandLine.class);
        final ArgumentCaptor<Runnable> afterRestart = ArgumentCaptor.forClass(Runnable.class);
        afterConfig.getValue().run();
        Mockito.verify(this.runner).runOnSuccess(restartCmd.capture(), Mockito.eq("DDEV Restart"), afterRestart.capture());
        Assertions.assertEquals("ddev restart", restartCmd.getValue().getCommandLineString());

        afterRestart.getValue().run();
        Assertions.assertTrue(configUpdated.await(10, TimeUnit.SECONDS));
        Assertions.assertTrue(descUpdated.await(10, TimeUnit.SECONDS));

        // Stopped project does NOT restart
        Mockito.reset(this.runner);
        Mockito.when(this.stateManager.getState().getDescription())
                .thenReturn(Description.builder().name("my-site").status(Description.Status.STOPPED).build());
        final ArgumentCaptor<Runnable> afterStoppedConfig = ArgumentCaptor.forClass(Runnable.class);
        new DdevRunnerImpl().updateConfig(getProject(), "--php-version=8.4");
        Mockito.verify(this.runner).runOnSuccess(Mockito.any(), Mockito.eq("DDEV Config"), afterStoppedConfig.capture());
        afterStoppedConfig.getValue().run();
        Mockito.verify(this.runner, Mockito.never()).runOnSuccess(Mockito.any(), Mockito.eq("DDEV Restart"), Mockito.any());
    }

    @Test
    void freeUpDiskSpacePowersOffDeletesImagesAndRestartsRunningProjects() throws Exception {
        Mockito.when(this.ddev.listProjects("ddev", getProject())).thenReturn(List.of(
                DdevProject.builder().name("site-a").appRoot("/tmp/a").shortRoot("~/a")
                        .status(Description.Status.RUNNING).statusDesc("running").type("php")
                        .primaryUrl("https://a.ddev.site").docroot("").build(),
                DdevProject.builder().name("site-b").appRoot("/tmp/b").shortRoot("~/b")
                        .status(Description.Status.STOPPED).statusDesc("stopped").type("php")
                        .primaryUrl("https://b.ddev.site").docroot("").build()
        ));
        final CountDownLatch started = new CountDownLatch(1);
        final List<String> commands = new java.util.ArrayList<>();
        Mockito.doAnswer(inv -> {
            commands.add(inv.getArgument(0, GeneralCommandLine.class).getCommandLineString());
            inv.getArgument(2, Runnable.class).run();
            return null;
        }).when(this.runner).runOnSuccess(Mockito.any(), Mockito.anyString(), Mockito.any());
        Mockito.doAnswer(inv -> {
            final String cmd = inv.getArgument(0, GeneralCommandLine.class).getCommandLineString();
            commands.add(cmd);
            if (cmd.startsWith("ddev start")) {
                started.countDown();
            }
            inv.getArgument(2, Runnable.class).run();
            return null;
        }).when(this.runner).run(Mockito.any(), Mockito.anyString(), Mockito.any());

        new DdevRunnerImpl().freeUpDiskSpace(getProject());

        Assertions.assertTrue(started.await(10, TimeUnit.SECONDS));
        Assertions.assertEquals(List.of("ddev poweroff", "ddev delete images --yes", "ddev start site-a"), commands);
    }

    private void registerCreatedSnapshot(Path root, String command) throws CommandFailedException {
        final String prefix = "ddev snapshot --name ";
        if (command.startsWith(prefix)) {
            Mockito.when(this.ddev.listSnapshots("ddev", getProject(), root.toString()))
                    .thenReturn(List.of(new Snapshot(command.substring(prefix.length()), null)));
        }
    }

    private void registerSource(Path root, String name) throws Exception {
        Files.writeString(Files.createDirectories(root.resolve(".ddev")).resolve("config.yaml"), "name: " + name + "\n");
        Mockito.when(this.ddev.listProjects("ddev", getProject())).thenReturn(List.of(DdevProject.builder()
                .name(name).appRoot(root.toString()).status(Description.Status.RUNNING).build()));
    }

    @Test
    void renameAbortsBeforeUnlistingIfSnapshotIsMissingOrCannotBeVerified(@org.junit.jupiter.api.io.TempDir Path site) throws Exception {
        registerSource(site, "old-site");
        final String root = site.toString();
        Mockito.when(this.ddev.describeProject("ddev", getProject(), "old-site"))
                .thenReturn(Description.builder().name("old-site").status(Description.Status.STOPPED).build());
        Mockito.when(this.ddev.listSnapshots("ddev", getProject(), root))
                .thenReturn(List.of(new Snapshot("earlier", null)))
                .thenThrow(new CommandFailedException("Unable to list snapshots"));
        final List<String> commands = new java.util.ArrayList<>();
        Mockito.doAnswer(inv -> {
            commands.add(inv.getArgument(0, GeneralCommandLine.class).getCommandLineString());
            inv.getArgument(2, Runnable.class).run();
            return null;
        }).when(this.runner).runWithOutcome(Mockito.any(), Mockito.anyString(), Mockito.any(), Mockito.any());
        final Runnable completed = Mockito.mock(Runnable.class);
        for (int attempt = 1; attempt <= 2; attempt++) {
            final CountDownLatch dialogShown = new CountDownLatch(1);
            TestDialogManager.setTestDialog(message -> {
                Assertions.assertTrue(message.contains("not renamed"));
                dialogShown.countDown();
                return 0;
            });
            new DdevRunnerImpl().renameProject(getProject(), root, "old-site", "new-site", completed);
            Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> {
                ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);
                return dialogShown.getCount() == 0;
            });
            Assertions.assertEquals(attempt, commands.size());
            Assertions.assertTrue(commands.getLast().startsWith("ddev snapshot --name rename__"));
        }
        Mockito.verifyNoInteractions(completed);
    }

    @Test
    void renameSeedsOnlyANewDatabaseFromTheVerifiedSnapshot() throws Exception {
        final Path tempRoot = Files.createTempDirectory("ddev-rename-test");
        Files.createDirectories(tempRoot.resolve(".ddev/db_snapshots"));
        try {
            registerSource(tempRoot, "old-site");
            final DatabaseInfo dbInfo = new DatabaseInfo(DatabaseInfo.Type.MARIADB, "10.11", 3306, "db", "db", "db", "db", 3306);
            Mockito.when(this.ddev.describeProject("ddev", getProject(), "old-site"))
                    .thenReturn(Description.builder().name("old-site").databaseInfo(dbInfo).build());
            final List<String> commands = new java.util.ArrayList<>();
            final CountDownLatch done = new CountDownLatch(1);
            Mockito.doAnswer(inv -> {
                final String cmd = inv.getArgument(0, GeneralCommandLine.class).getCommandLineString();
                commands.add(cmd);
                registerCreatedSnapshot(tempRoot, cmd);
                inv.getArgument(2, Runnable.class).run();
                return null;
            }).when(this.runner).runWithOutcome(Mockito.any(), Mockito.anyString(), Mockito.any(), Mockito.any());
            Mockito.doAnswer(inv -> {
                commands.add(inv.getArgument(0, GeneralCommandLine.class).getCommandLineString());
                inv.getArgument(2, Runnable.class).run();
                return null;
            }).when(this.runner).runOnSuccess(Mockito.any(), Mockito.anyString(), Mockito.any());

            new DdevRunnerImpl().renameProject(getProject(), tempRoot.toString(), "old-site", "new-site", done::countDown);
            Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> {
                ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);
                return done.getCount() == 0;
            });

            Assertions.assertEquals(0, done.getCount());
            Assertions.assertEquals(4, commands.size());
            Assertions.assertTrue(commands.get(0).startsWith("ddev snapshot --name rename__"));
            Assertions.assertEquals("ddev stop --unlist old-site", commands.get(1));
            Assertions.assertEquals("ddev config --project-name=new-site", commands.get(2));
            final String snapshot = commands.getFirst().substring("ddev snapshot --name ".length());
            Assertions.assertEquals("ddev start --seed-snapshot=" + snapshot, commands.get(3));
        } finally {
            DdevProjectFiles.deleteDdevConfig(tempRoot);
            Files.deleteIfExists(tempRoot);
        }
    }

    @Test
    void renameKeepsBackupAndDoesNotRestoreOverAnUnlistedDestination() throws Exception {
        final Path tempRoot = Files.createTempDirectory("ddev-rename-fail-restore");
        final Path snapshotDir = Files.createDirectories(tempRoot.resolve(".ddev/db_snapshots"));
        try {
            registerSource(tempRoot, "old-site");
            final DatabaseInfo dbInfo = new DatabaseInfo(DatabaseInfo.Type.MARIADB, "10.11", 3306, "db", "db", "db", "db", 3306);
            Mockito.when(this.ddev.describeProject("ddev", getProject(), "old-site"))
                    .thenReturn(Description.builder().name("old-site").databaseInfo(dbInfo).build());
            final java.util.concurrent.atomic.AtomicReference<Path> snapshotFile = new java.util.concurrent.atomic.AtomicReference<>();
            final java.util.concurrent.atomic.AtomicReference<String> errorMessage = new java.util.concurrent.atomic.AtomicReference<>();
            final CountDownLatch done = new CountDownLatch(1);
            final CountDownLatch dialogShown = new CountDownLatch(1);
            TestDialogManager.setTestDialog(msg -> {
                errorMessage.set(msg);
                dialogShown.countDown();
                return 0;
            });

            Mockito.doAnswer(inv -> {
                final String cmd = inv.getArgument(0, GeneralCommandLine.class).getCommandLineString();
                registerCreatedSnapshot(tempRoot, cmd);
                if (cmd.startsWith("ddev snapshot --name ")) {
                    final String snapName = cmd.substring("ddev snapshot --name ".length());
                    snapshotFile.set(Files.createFile(snapshotDir.resolve(snapName + "-mariadb_10.11.gz")));
                    inv.getArgument(2, Runnable.class).run();
                } else if (cmd.startsWith("ddev start --seed-snapshot=")) {
                    inv.getArgument(3, Runnable.class).run();
                } else {
                    inv.getArgument(2, Runnable.class).run();
                }
                return null;
            }).when(this.runner).runWithOutcome(Mockito.any(), Mockito.anyString(), Mockito.any(), Mockito.any());

            new DdevRunnerImpl().renameProject(getProject(), tempRoot.toString(), "old-site", "new-site", done::countDown);
            Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> {
                ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);
                return dialogShown.getCount() == 0;
            });

            Assertions.assertEquals(1, done.getCount(), "A refused seed must not report success");
            Mockito.verify(this.runner, Mockito.times(4)).runWithOutcome(Mockito.any(), Mockito.anyString(), Mockito.any(), Mockito.any());
            Assertions.assertNotNull(snapshotFile.get());
            Assertions.assertTrue(Files.exists(snapshotFile.get()), "Snapshot must be preserved when seeding fails");
            Assertions.assertNotNull(errorMessage.get());
            Assertions.assertTrue(errorMessage.get().contains("new-site"));
            Assertions.assertTrue(errorMessage.get().contains("rename__"));
        } finally {
            DdevProjectFiles.deleteDdevConfig(tempRoot);
            Files.deleteIfExists(tempRoot);
        }
    }

    @Test
    void renameAbortsBeforeUnlistingForOlderDdevAndRegisteredDestinations(
            @org.junit.jupiter.api.io.TempDir Path site) throws Exception {
        registerSource(site, "old-site");
        Mockito.when(this.ddev.describeProject("ddev", getProject(), "old-site"))
                .thenReturn(Description.builder().name("old-site").status(Description.Status.STOPPED).build());
        Mockito.when(this.ddev.listProjects("ddev", getProject()))
                .thenReturn(List.of(), List.of(DdevProject.builder().name("new-site").build()));
        Mockito.when(this.ddev.supportsSeedSnapshot(Mockito.anyString(), Mockito.any(), Mockito.anyString()))
                .thenReturn(false);
        for (String expected : List.of("--seed-snapshot", "already registered")) {
            final CountDownLatch dialogShown = new CountDownLatch(1);
            TestDialogManager.setTestDialog(message -> {
                Assertions.assertTrue(message.contains(expected), message);
                dialogShown.countDown();
                return 0;
            });
            new DdevRunnerImpl().renameProject(getProject(), site.toString(), "old-site", "new-site", null);
            Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> {
                ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);
                return dialogShown.getCount() == 0;
            });
            Mockito.verifyNoInteractions(this.runner);
        }
    }

    @Test
    void hasDatabaseIgnoresCommentedOmitContainersAndUnrelatedDbListItems() throws Exception {
        final Path tempRoot = Files.createTempDirectory("ddev-omit-db-check");
        final Path ddevDir = Files.createDirectories(tempRoot.resolve(".ddev"));
        try {
            // Commented-out example + unrelated `- db` entry in another list must NOT count as omitted.
            Files.writeString(ddevDir.resolve("config.yaml"),
                    "name: demo\n# omit_containers: [db, ddev-ssh-agent]\nadditional_hostnames:\n  - db\n");
            final Description stopped = Description.builder().name("demo").status(Description.Status.STOPPED).build();
            Assertions.assertTrue(DdevRunnerImpl.hasDatabase(stopped, tempRoot.toString()));

            // Real block omit_containers with db DOES count as omitted.
            Files.writeString(ddevDir.resolve("config.yaml"),
                    "name: demo\nomit_containers:\n  - ddev-ssh-agent\n  - db\n");
            Assertions.assertFalse(DdevRunnerImpl.hasDatabase(stopped, tempRoot.toString()));
        } finally {
            DdevProjectFiles.deleteDdevConfig(tempRoot);
            Files.deleteIfExists(tempRoot);
        }
    }

    @Test
    void renameProjectSnapshotsStoppedProjectAndSkipsRunningWithoutDbAndValidatesName(@org.junit.jupiter.api.io.TempDir Path site) throws Exception {
        registerSource(site, "no-db");
        // Running project with no dbinfo skips snapshots
        Mockito.when(this.ddev.describeProject("ddev", getProject(), "no-db"))
                .thenReturn(Description.builder().name("no-db").status(Description.Status.RUNNING).build());
        final List<String> commands = new java.util.ArrayList<>();
        final CountDownLatch done = new CountDownLatch(1);
        Mockito.doAnswer(inv -> {
            commands.add(inv.getArgument(0, GeneralCommandLine.class).getCommandLineString());
            inv.getArgument(2, Runnable.class).run();
            return null;
        }).when(this.runner).runWithOutcome(Mockito.any(), Mockito.anyString(), Mockito.any(), Mockito.any());

        new DdevRunnerImpl().renameProject(getProject(), site.toString(), "no-db", "renamed", done::countDown);
        Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> {
            ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);
            return done.getCount() == 0;
        });
        Assertions.assertEquals(List.of("ddev stop --unlist no-db", "ddev config --project-name=renamed", "ddev start"), commands);

        // Stopped project without dbinfo still snapshots (unless omit_containers includes db)
        Assertions.assertTrue(DdevRunnerImpl.hasDatabase(
                Description.builder().name("stopped-site").status(Description.Status.STOPPED).build(), null));

        // Invalid project name shows error and does not invoke DDEV
        final CountDownLatch invalidShown = new CountDownLatch(1);
        TestDialogManager.setTestDialog(msg -> {
            invalidShown.countDown();
            return 0;
        });
        Mockito.reset(this.runner);
        new DdevRunnerImpl().renameProject(getProject(), site.toString(), "no-db", "bad name!", null);
        Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> {
            ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);
            return invalidShown.getCount() == 0;
        });
        Mockito.verifyNoInteractions(this.runner);

        Mockito.when(this.ddev.describeProject("ddev", getProject(), "broken"))
                .thenThrow(new CommandFailedException("boom"));
        final CountDownLatch errorShown = new CountDownLatch(1);
        TestDialogManager.setTestDialog(msg -> {
            errorShown.countDown();
            return 0;
        });
        new DdevRunnerImpl().renameProject(getProject(), site.toString(), "broken", "renamed", null);
        Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> {
            ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);
            return errorShown.getCount() == 0;
        });
    }

    @Test
    void freeUpDiskSpaceAbortsWhenListProjectsFails() throws Exception {
        Mockito.when(this.ddev.listProjects("ddev", getProject())).thenThrow(new CommandFailedException("boom"));
        final CountDownLatch errorShown = new CountDownLatch(1);
        TestDialogManager.setTestDialog(msg -> {
            errorShown.countDown();
            return 0;
        });

        new DdevRunnerImpl().freeUpDiskSpace(getProject());

        Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> {
            ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);
            return errorShown.getCount() == 0;
        });
        Mockito.verifyNoInteractions(this.runner);
    }

    @Test
    void hasDatabaseDetectsOmitContainersInConfigYaml() throws Exception {
        final Path tempRoot = Files.createTempDirectory("ddev-omit-db-test");
        Files.createDirectories(tempRoot.resolve(".ddev"));
        final Description stopped = Description.builder().name("site").status(Description.Status.STOPPED).build();
        try {
            final Path config = tempRoot.resolve(".ddev/config.yaml");
            Files.writeString(config, "name: site\nomit_containers: [db, ddev-ssh-agent]\n");
            Assertions.assertFalse(DdevRunnerImpl.hasDatabase(stopped, tempRoot.toString()));

            Files.writeString(config, "name: site\nomit_containers:\n  - db\n");
            Assertions.assertFalse(DdevRunnerImpl.hasDatabase(stopped, tempRoot.toString()));

            Files.writeString(config, "name: site\ntype: php\n");
            Assertions.assertTrue(DdevRunnerImpl.hasDatabase(stopped, tempRoot.toString()));
        } finally {
            DdevProjectFiles.deleteDdevConfig(tempRoot);
            Files.deleteIfExists(tempRoot);
        }
    }

    @Test
    void updateConfigExternalProjectRestartsOnlyWhenRunning() throws Exception {
        final Path externalDir = Files.createTempDirectory("ddev-external-cfg");
        try {
            Mockito.when(this.ddev.listProjects("ddev", getProject())).thenReturn(List.of(
                    DdevProject.builder().name("ext").appRoot(externalDir.toString()).shortRoot("~/ext")
                            .status(Description.Status.RUNNING).statusDesc("running").type("php")
                            .primaryUrl("https://ext.ddev.site").docroot("").build()
            ));
            final List<String> commands = new java.util.ArrayList<>();
            final CountDownLatch done = new CountDownLatch(1);
            Mockito.doAnswer(inv -> {
                commands.add(inv.getArgument(0, GeneralCommandLine.class).getCommandLineString());
                inv.getArgument(2, Runnable.class).run();
                return null;
            }).when(this.runner).runOnSuccess(Mockito.any(), Mockito.anyString(), Mockito.any());

            new DdevRunnerImpl().updateConfig(getProject(), externalDir.toString(), done::countDown, "--php-version=8.4");
            Assertions.assertTrue(done.await(5, TimeUnit.SECONDS));
            Assertions.assertEquals(List.of("ddev config --php-version=8.4", "ddev restart"), commands);

            commands.clear();
            Mockito.when(this.ddev.listProjects("ddev", getProject())).thenThrow(new CommandFailedException("offline"));
            final CountDownLatch doneStopped = new CountDownLatch(1);
            new DdevRunnerImpl().updateConfig(getProject(), externalDir.toString(), doneStopped::countDown, "--php-version=8.4");
            Assertions.assertTrue(doneStopped.await(5, TimeUnit.SECONDS));
            Assertions.assertEquals(List.of("ddev config --php-version=8.4"), commands);
        } finally {
            Files.deleteIfExists(externalDir);
        }
    }

    @Test
    void renameProjectNotifiesUserWhenStepFails(@org.junit.jupiter.api.io.TempDir Path site) throws Exception {
        registerSource(site, "old-site");
        Mockito.when(this.ddev.describeProject("ddev", getProject(), "old-site"))
                .thenReturn(Description.builder().name("old-site").status(Description.Status.RUNNING).build());
        Mockito.doAnswer(inv -> {
            inv.getArgument(3, Runnable.class).run();
            return null;
        }).when(this.runner).runWithOutcome(Mockito.any(), Mockito.anyString(), Mockito.any(), Mockito.any());
        final CountDownLatch errorShown = new CountDownLatch(1);
        TestDialogManager.setTestDialog(msg -> {
            errorShown.countDown();
            return 0;
        });

        new DdevRunnerImpl().renameProject(getProject(), site.toString(), "old-site", "new-site", null);
        Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> {
            ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);
            return errorShown.getCount() == 0;
        });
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
    void refusesDiskCleanupWithAnUnknownStatusOrMissingName() throws Exception {
        Mockito.when(this.ddev.listProjects("ddev", getProject()))
                .thenReturn(List.of(DdevProject.builder().name("a").build()))
                .thenReturn(List.of(DdevProject.builder().status(Description.Status.RUNNING).build()));
        Assertions.assertNull(DdevRunnerImpl.listRunningProjects("ddev", getProject()));
        Assertions.assertNull(DdevRunnerImpl.listRunningProjects("ddev", getProject()));
    }

    @Test
    void recognizesAnUnindentedYamlSequence(@org.junit.jupiter.api.io.TempDir Path root) throws Exception {
        final Path config = Files.createDirectory(root.resolve(".ddev")).resolve("config.yaml");
        Files.writeString(config, "name: example\nomit_containers:\n- ddev-ssh-agent\n- db\n");
        Assertions.assertFalse(DdevRunnerImpl.hasDatabase(
                Description.builder().status(Description.Status.STOPPED).build(), root.toString()));
    }

    @Test
    void diskCleanupWaitsForStartingProject() throws Exception {
        Mockito.when(this.ddev.listProjects("ddev", getProject())).thenReturn(List.of(
                DdevProject.builder().name("one").appRoot("/one").status(Description.Status.RUNNING).build(),
                DdevProject.builder().name("two").appRoot("/two").status(Description.Status.STARTING).build()));
        Assertions.assertNull(DdevRunnerImpl.listRunningProjects("ddev", getProject()));
    }

    @Test
    void renameChecksTheSourceRootBeforeUnlisting(@org.junit.jupiter.api.io.TempDir Path site) throws Exception {
        final Path original = Files.createDirectories(site.resolve("original"));
        final Path other = Files.createDirectories(site.resolve("other"));
        Files.writeString(Files.createDirectories(original.resolve(".ddev")).resolve("config.yaml"), "name: old-site\n");
        Files.writeString(Files.createDirectories(other.resolve(".ddev")).resolve("config.yaml"), "name: old-site\nomit_containers: [db]\n");
        Mockito.when(this.ddev.describeProject("ddev", getProject(), "old-site"))
                .thenReturn(Description.builder().name("old-site").status(Description.Status.RUNNING).build());
        Mockito.when(this.ddev.listProjects("ddev", getProject())).thenReturn(List.of(DdevProject.builder()
                .name("old-site").status(Description.Status.RUNNING).appRoot(other.toString()).build()));
        final List<String> commands = new java.util.concurrent.CopyOnWriteArrayList<>();
        final CountDownLatch decision = new CountDownLatch(1);
        TestDialogManager.setTestDialog(message -> {
            decision.countDown();
            return 0;
        });
        Mockito.doAnswer(inv -> {
            commands.add(inv.getArgument(0, GeneralCommandLine.class).getCommandLineString());
            decision.countDown();
            return null;
        }).when(this.runner).runWithOutcome(Mockito.any(), Mockito.anyString(), Mockito.any(), Mockito.any());
        new DdevRunnerImpl().renameProject(getProject(), original.toString(), "old-site", "new-site", null);
        Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> {
            ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);
            return decision.getCount() == 0;
        });
        Assertions.assertEquals(List.of(), commands);
    }

    @Test
    void renameAbortsIfConfigChangesDuringSnapshot(@org.junit.jupiter.api.io.TempDir Path site) throws Exception {
        registerSource(site, "old-site");
        Mockito.when(this.ddev.describeProject("ddev", getProject(), "old-site"))
                .thenReturn(Description.builder().name("old-site").status(Description.Status.STOPPED).build());
        final CountDownLatch dialogShown = new CountDownLatch(1);
        TestDialogManager.setTestDialog(message -> {
            dialogShown.countDown();
            return 0;
        });
        final List<String> commands = new java.util.concurrent.CopyOnWriteArrayList<>();
        Files.createDirectories(site.resolve(".ddev/db_snapshots"));
        Mockito.doAnswer(inv -> {
            final String cmd = inv.getArgument(0, GeneralCommandLine.class).getCommandLineString();
            commands.add(cmd);
            if (cmd.startsWith("ddev snapshot")) {
                registerCreatedSnapshot(site, cmd);
                Files.writeString(site.resolve(".ddev/db_snapshots/" + cmd.substring("ddev snapshot --name ".length()) + "-mariadb_11.8.zst"), "backup");
                Files.writeString(site.resolve(".ddev/config.local.yaml"), "name: changed\n");
                inv.getArgument(2, Runnable.class).run();
            }
            return null;
        }).when(this.runner).runWithOutcome(Mockito.any(), Mockito.anyString(), Mockito.any(), Mockito.any());
        new DdevRunnerImpl().renameProject(getProject(), site.toString(), "old-site", "new-site", null);
        Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> {
            ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);
            return dialogShown.getCount() == 0;
        });
        Assertions.assertEquals(1, commands.size());
        try (var files = Files.list(site.resolve(".ddev/db_snapshots"))) {
            Assertions.assertEquals(1, files.count());
        }
    }

    @Test
    void ambiguousOmitContainersStillRequiresBackup(@org.junit.jupiter.api.io.TempDir Path site) throws Exception {
        final Description stopped = Description.builder().status(Description.Status.STOPPED).build();
        final Path config = Files.createDirectories(site.resolve(".ddev")).resolve("config.yaml");
        Files.writeString(config, "omit_containers: [external-db]\n");
        Assertions.assertTrue(DdevRunnerImpl.hasDatabase(stopped, site.toString()));
        Files.writeString(config, "omit_containers: [router, 'db']\n");
        Assertions.assertFalse(DdevRunnerImpl.hasDatabase(stopped, site.toString()));
        Files.writeString(config.resolveSibling("config.local.yaml"), "omit_containers: []\n");
        Assertions.assertTrue(DdevRunnerImpl.hasDatabase(stopped, site.toString()));
    }

    @Test
    void ambiguousYamlCannotDisableTheRenameBackup(@org.junit.jupiter.api.io.TempDir Path site) throws Exception {
        final Description stopped = Description.builder().status(Description.Status.STOPPED).build();
        final Path config = Files.createDirectories(site.resolve(".ddev")).resolve("config.yaml");
        for (String yaml : List.of("omit_containers: [\"router, db, web\"]",
                "omit_containers:\n  -db\n", "omit_containers: [db]\nomit_containers: []",
                "omit_containers:\n  - 'db\"\n", "omit_containers: [db] # note\nomit_containers: [router]",
                "omit_containers: db", "omit_containers:\n  - router\nother:\n  - db")) {
            Files.writeString(config, yaml);
            Assertions.assertTrue(DdevRunnerImpl.hasDatabase(stopped, site.toString()), yaml);
        }
        Files.writeString(config, "omit_containers:\n  - db # example" + " ".repeat(100_000));
        Assertions.assertFalse(DdevRunnerImpl.hasDatabase(stopped, site.toString()));
    }

    @Test
    void renameRechecksConfigurationAfterInspectingTheSource(@org.junit.jupiter.api.io.TempDir Path site) throws Exception {
        registerSource(site, "old-site");
        Mockito.when(this.ddev.describeProject("ddev", getProject(), "old-site")).thenAnswer(invocation -> {
            Files.writeString(site.resolve(".ddev/config.local.yaml"), "name: replacement\n");
            return Description.builder().name("old-site").status(Description.Status.RUNNING).build();
        });
        final CountDownLatch dialogShown = new CountDownLatch(1);
        TestDialogManager.setTestDialog(message -> {
            dialogShown.countDown();
            return 0;
        });
        new DdevRunnerImpl().renameProject(getProject(), site.toString(), "old-site", "new-site", null);
        Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> {
            ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);
            return dialogShown.getCount() == 0;
        });
        Mockito.verifyNoInteractions(this.runner);
    }
}
