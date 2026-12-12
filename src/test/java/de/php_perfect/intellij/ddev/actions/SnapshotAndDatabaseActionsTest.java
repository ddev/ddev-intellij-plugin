package de.php_perfect.intellij.ddev.actions;

import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.impl.SimpleDataContext;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.fileChooser.FileChooserFactory;
import com.intellij.openapi.fileChooser.FileSaverDescriptor;
import com.intellij.openapi.fileChooser.FileSaverDialog;
import com.intellij.openapi.ui.TestDialog;
import com.intellij.openapi.ui.TestDialogManager;
import com.intellij.openapi.ui.popup.IPopupChooserBuilder;
import com.intellij.openapi.ui.popup.JBPopup;
import com.intellij.openapi.ui.popup.JBPopupFactory;
import com.intellij.openapi.vfs.VirtualFileWrapper;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.ServiceContainerUtil;
import com.intellij.testFramework.TestActionEvent;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.util.Consumer;
import de.php_perfect.intellij.ddev.cmd.CommandFailedException;
import de.php_perfect.intellij.ddev.cmd.Ddev;
import de.php_perfect.intellij.ddev.cmd.DatabaseInfo;
import de.php_perfect.intellij.ddev.cmd.DatabaseTarget;
import de.php_perfect.intellij.ddev.cmd.DdevRunner;
import de.php_perfect.intellij.ddev.cmd.Description;
import de.php_perfect.intellij.ddev.cmd.Snapshot;
import de.php_perfect.intellij.ddev.dbmanager.DatabaseManager;
import de.php_perfect.intellij.ddev.notification.DdevNotifier;
import de.php_perfect.intellij.ddev.settings.DdevSettingsState;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import java.io.File;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

final class SnapshotAndDatabaseActionsTest extends BasePlatformTestCase {
    @TempDir
    private Path tempDir;

    private DdevRunner runner;
    private Ddev ddev;
    private DdevNotifier notifier;
    private String originalDatabaseManager;

    @Override
    @BeforeEach
    protected void setUp() throws Exception {
        super.setUp();
        this.originalDatabaseManager = DdevSettingsState.getInstance(getProject()).databaseManager;
        this.runner = Mockito.mock(DdevRunner.class);
        this.ddev = Mockito.mock(Ddev.class);
        this.notifier = Mockito.mock(DdevNotifier.class);
        ServiceContainerUtil.replaceService(ApplicationManager.getApplication(), DdevRunner.class, this.runner, getTestRootDisposable());
        ServiceContainerUtil.replaceService(ApplicationManager.getApplication(), Ddev.class, this.ddev, getTestRootDisposable());
        ServiceContainerUtil.replaceService(getProject(), DdevNotifier.class, this.notifier, getTestRootDisposable());
    }

    @Override
    @AfterEach
    protected void tearDown() throws Exception {
        try {
            TestDialogManager.setTestDialog(TestDialog.DEFAULT);
            DdevSettingsState.getInstance(getProject()).databaseManager = this.originalDatabaseManager;
        } finally {
            super.tearDown();
        }
    }

    @Test
    void excludesBlankAndOptionLikeSnapshotNames() throws Exception {
        final Snapshot blank = new Snapshot("", "2026-01-02T00:00:00Z");
        final Snapshot keep = new Snapshot("keep", "2026-01-01T00:00:00Z");
        Mockito.when(this.ddev.listSnapshots("ddev", getProject(), null)).thenReturn(List.of(blank, new Snapshot("--latest", null), keep));
        assertThat(SnapshotChooser.loadSnapshots(getProject(), "ddev", null)).containsExactly(keep);
    }

    @Test
    void createSnapshotActionInvokesRunner() {
        final DdevCreateSnapshotAction action = new DdevCreateSnapshotAction();
        action.actionPerformed(event(action));

        Mockito.verify(this.runner).createSnapshot(getProject());
    }

    @Test
    void clearSnapshotsActionRespectsConfirmation() throws Exception {
        DdevStateStub.configure(getProject(), getTestRootDisposable());
        final DdevClearSnapshotsAction action = new DdevClearSnapshotsAction();

        TestDialogManager.setTestDialog(TestDialog.NO);
        action.actionPerformed(event(action));
        Mockito.verifyNoInteractions(this.runner);

        TestDialogManager.setTestDialog(TestDialog.YES);
        action.actionPerformed(event(action));
        Mockito.verify(this.runner).clearSnapshots(getProject(), DatabaseTarget.capture(getProject(), null), null);
    }

    @Test
    void deleteAndClearSnapshotsActiveWhenAvailableAndConfigured() {
        DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.STOPPED);
        assertThat(new DdevDeleteSnapshotAction().isActive(getProject())).isTrue();
        assertThat(new DdevClearSnapshotsAction().isActive(getProject())).isTrue();

        DdevStateStub.install(getProject(), getTestRootDisposable(), true, false, null);
        assertThat(new DdevDeleteSnapshotAction().isActive(getProject())).isFalse();
        assertThat(new DdevClearSnapshotsAction().isActive(getProject())).isFalse();
    }

    @Test
    void runningActionsActiveOnlyWhenRunning() {
        final var state = DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.RUNNING).getState();
        assertThat(new DdevImportDatabaseAction().isActive(getProject())).isFalse();
        assertThat(new DdevOpenDatabaseAction().isActive(getProject())).isFalse();
        Mockito.when(state.getDescription()).thenReturn(Description.builder().status(Description.Status.RUNNING)
                .databaseInfo(new DatabaseInfo(DatabaseInfo.Type.MARIADB, "11.8", 3306, "db", "db", "db", "db", 33060))
                .build());
        assertThat(new DdevCreateSnapshotAction().isActive(getProject())).isTrue();
        assertThat(new DdevRestoreSnapshotAction().isActive(getProject())).isTrue();
        assertThat(new DdevImportDatabaseAction().isActive(getProject())).isTrue();
        assertThat(new DdevExportDatabaseAction().isActive(getProject())).isTrue();
        assertThat(new DdevOpenDatabaseAction().isActive(getProject())).isTrue();
        assertThat(new DdevOpenDatabaseWithAction().isActive(getProject())).isTrue();

        DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.STOPPED);
        assertThat(new DdevCreateSnapshotAction().isActive(getProject())).isFalse();
        assertThat(new DdevOpenDatabaseAction().isActive(getProject())).isFalse();
    }

    @Test
    void openDatabaseActionDelegatesToConfiguredManager() {
        DdevSettingsState.getInstance(getProject()).databaseManager = DatabaseManager.DBEAVER.label();

        final DdevOpenDatabaseAction action = new DdevOpenDatabaseAction();
        action.actionPerformed(event(action));

        Mockito.verify(this.runner).runHostCommand(getProject(), null, "dbeaver");
    }

    @Test
    void snapshotChooserLoadsNewestFirstAndNotifiesOnFailure() throws Exception {
        final Snapshot older = new Snapshot("older", "2025-01-01T00:00:00Z");
        final Snapshot newer = new Snapshot("newer", "2026-01-01T00:00:00Z");
        Mockito.when(this.ddev.listSnapshots("ddev", getProject(), null)).thenReturn(List.of(older, newer));

        final List<Snapshot> loaded = SnapshotChooser.loadSnapshots(getProject(), "ddev", null);
        assertThat(loaded).containsExactly(newer, older);

        Mockito.when(this.ddev.listSnapshots("ddev", getProject(), "/broken"))
                .thenThrow(new CommandFailedException("failed"));
        assertThat(SnapshotChooser.loadSnapshots(getProject(), "ddev", "/broken")).isNull();
        Mockito.verify(this.notifier).notifySnapshotListFailed();
    }

    @Test
    @SuppressWarnings("unchecked")
    void restoreAndDeleteSnapshotActionsRunThroughPopupChooser() throws Exception {
        DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.RUNNING);
        final Snapshot snap = new Snapshot("snap-restore", "2026-01-01T00:00:00Z");
        final String root = de.php_perfect.intellij.ddev.util.DdevProjectRoot.of(getProject());
        final Path config = DdevStateStub.writeConfig(getProject(), getTestRootDisposable());
        Mockito.when(this.ddev.listSnapshots(Mockito.anyString(), Mockito.eq(getProject()), Mockito.eq(root)))
                .thenReturn(List.of(snap));

        final JBPopupFactory popupFactory = Mockito.mock(JBPopupFactory.class);
        final IPopupChooserBuilder<Snapshot> builder = Mockito.mock(IPopupChooserBuilder.class);
        final JBPopup popup = Mockito.mock(JBPopup.class);
        Mockito.when(popupFactory.createPopupChooserBuilder(Mockito.anyList())).thenReturn((IPopupChooserBuilder) builder);
        Mockito.when(builder.setTitle(Mockito.anyString())).thenReturn(builder);
        Mockito.when(builder.setRenderer(Mockito.any())).thenReturn(builder);
        Mockito.when(builder.setNamerForFiltering(Mockito.any())).thenReturn(builder);
        Mockito.when(builder.setFilterAlwaysVisible(Mockito.anyBoolean())).thenReturn(builder);
        final ArgumentCaptor<Consumer<Snapshot>> callbackCaptor = ArgumentCaptor.forClass(Consumer.class);
        Mockito.when(builder.setItemChosenCallback(callbackCaptor.capture())).thenReturn(builder);
        Mockito.when(builder.createPopup()).thenReturn(popup);
        ServiceContainerUtil.replaceService(ApplicationManager.getApplication(), JBPopupFactory.class, popupFactory, getTestRootDisposable());

        final DdevRestoreSnapshotAction restoreAction = new DdevRestoreSnapshotAction();
        restoreAction.actionPerformed(event(restoreAction));
        ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);

        Mockito.verify(popup).showCenteredInCurrentWindow(getProject());
        TestDialogManager.setTestDialog(TestDialog.NO);
        callbackCaptor.getValue().consume(snap);
        Mockito.verifyNoInteractions(this.runner);

        TestDialogManager.setTestDialog(TestDialog.YES);
        callbackCaptor.getValue().consume(snap);
        Mockito.verify(this.runner).restoreSnapshot(getProject(), DatabaseTarget.capture(getProject(), null), snap);

        // Also test delete action chooser flow (declined & confirmed)
        TestDialogManager.setTestDialog(TestDialog.NO);
        final DdevDeleteSnapshotAction deleteAction = new DdevDeleteSnapshotAction();
        deleteAction.actionPerformed(event(deleteAction));
        ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);
        callbackCaptor.getValue().consume(snap);
        Mockito.verify(this.runner, Mockito.never()).deleteSnapshot(Mockito.any(), Mockito.any(), Mockito.any());

        TestDialogManager.setTestDialog(TestDialog.YES);
        callbackCaptor.getValue().consume(snap);
        Mockito.verify(this.runner).deleteSnapshot(getProject(), DatabaseTarget.capture(getProject(), null), snap);

        java.nio.file.Files.delete(config);
        callbackCaptor.getValue().consume(snap);
        Mockito.verify(this.runner, Mockito.times(1)).deleteSnapshot(Mockito.any(), Mockito.any(), Mockito.any());

        // Empty snapshot list shows info dialog without creating popup
        DdevStateStub.writeConfig(getProject(), getTestRootDisposable());
        Mockito.when(this.ddev.listSnapshots("ddev", getProject(), root)).thenReturn(List.of());
        TestDialogManager.setTestDialog(TestDialog.OK);
        SnapshotChooser.restore(getProject(), "ddev", root);
        ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);
    }

    @Test
    @SuppressWarnings("unchecked")
    void openDatabaseWithActionShowsPopupAndRunsSelectedManager() {
        final JBPopupFactory popupFactory = Mockito.mock(JBPopupFactory.class);
        final IPopupChooserBuilder<DatabaseManager> builder = Mockito.mock(IPopupChooserBuilder.class);
        final JBPopup popup = Mockito.mock(JBPopup.class);
        Mockito.when(popupFactory.createPopupChooserBuilder(Mockito.anyList())).thenReturn((IPopupChooserBuilder) builder);
        Mockito.when(builder.setTitle(Mockito.anyString())).thenReturn(builder);
        final ArgumentCaptor<Consumer<DatabaseManager>> callbackCaptor = ArgumentCaptor.forClass(Consumer.class);
        Mockito.when(builder.setItemChosenCallback(callbackCaptor.capture())).thenReturn(builder);
        Mockito.when(builder.createPopup()).thenReturn(popup);
        ServiceContainerUtil.replaceService(ApplicationManager.getApplication(), JBPopupFactory.class, popupFactory, getTestRootDisposable());

        final DdevOpenDatabaseWithAction action = new DdevOpenDatabaseWithAction();
        action.actionPerformed(event(action));

        Mockito.verify(popup).showCenteredInCurrentWindow(getProject());
        callbackCaptor.getValue().consume(DatabaseManager.DBEAVER);
        Mockito.verify(this.runner).runHostCommand(getProject(), null, "dbeaver");
    }

    @Test
    void exportDatabaseActionDelegatesChosenFileToRunner() throws Exception {
        DdevStateStub.configure(getProject(), getTestRootDisposable());
        final FileChooserFactory factory = Mockito.mock(FileChooserFactory.class);
        final FileSaverDialog dialog = Mockito.mock(FileSaverDialog.class);
        final File target = this.tempDir.resolve("export.sql.gz").toFile();
        Mockito.when(factory.createSaveFileDialog(Mockito.any(FileSaverDescriptor.class), Mockito.eq(getProject())))
                .thenReturn(dialog);
        Mockito.when(dialog.save((Path) null, "db.sql.gz")).thenReturn(new VirtualFileWrapper(target));
        ServiceContainerUtil.replaceService(ApplicationManager.getApplication(), FileChooserFactory.class, factory, getTestRootDisposable());

        final DdevExportDatabaseAction action = new DdevExportDatabaseAction();
        action.actionPerformed(event(action));

        Mockito.verify(this.runner).exportDatabase(getProject(), DatabaseTarget.capture(getProject(), null), target.getAbsolutePath());
    }

    @Test
    void importDatabaseRequiresConfirmationBeforeRunning() throws Exception {
        DdevStateStub.configure(getProject(), getTestRootDisposable());
        TestDialogManager.setTestDialog(TestDialog.NO);
        DdevImportDatabaseAction.confirmAndImport(getProject(), DatabaseTarget.capture(getProject(), null), "/tmp/dump.sql.gz");
        Mockito.verifyNoInteractions(this.runner);

        TestDialogManager.setTestDialog(TestDialog.YES);
        DdevImportDatabaseAction.confirmAndImport(getProject(), DatabaseTarget.capture(getProject(), null), "/tmp/dump.sql.gz");
        Mockito.verify(this.runner).importDatabase(getProject(), DatabaseTarget.capture(getProject(), null), "/tmp/dump.sql.gz");
    }

    @Test
    void deleteConfirmMessageReflectsDatabaseOmitSnapshotAndDdevFolderSettings() {
        final DdevSettingsState settings = DdevSettingsState.getInstance(getProject());
        final boolean origOmit = settings.omitSnapshotOnDelete;
        final boolean origDelete = settings.deleteDdevFolderOnDelete;
        try {
            settings.omitSnapshotOnDelete = false;
            settings.deleteDdevFolderOnDelete = false;
            assertThat(DdevDeleteAction.confirmMessage(getProject(), "demo"))
                    .contains("database", "snapshot is saved first");

            settings.omitSnapshotOnDelete = true;
            assertThat(DdevDeleteAction.confirmMessage(getProject(), "demo"))
                    .contains("database", "without creating a database snapshot");

            settings.deleteDdevFolderOnDelete = true;
            assertThat(DdevDeleteAction.confirmMessage(getProject(), "demo"))
                    .contains("database", ".ddev folder", "all snapshots");
        } finally {
            settings.omitSnapshotOnDelete = origOmit;
            settings.deleteDdevFolderOnDelete = origDelete;
        }
    }

    private AnActionEvent event(DdevRunAction action) {
        return TestActionEvent.createTestEvent(action, SimpleDataContext.getProjectContext(getProject()));
    }

    @Test
    void reviewAmbiguousNamesCannotBeSelected() throws Exception {
        final Snapshot first = new Snapshot("duplicate", "2026-01-02T00:00:00Z");
        final Snapshot second = new Snapshot("duplicate", "2026-01-01T00:00:00Z");
        final Snapshot unique = new Snapshot("unique", "2026-01-01T00:00:00Z");
        Mockito.when(this.ddev.listSnapshots("ddev", getProject(), null)).thenReturn(List.of(first, second, unique));
        assertThat(SnapshotChooser.loadSnapshots(getProject(), "ddev", null)).containsExactly(unique);
    }

    @Test
    void reviewCancelClearSnapshotsWhenConfigChanges() throws Exception {
        this.changeDuringConfirmation(() -> new DdevClearSnapshotsAction().run(getProject()), java.nio.file.Files::delete);
    }

    @Test
    void reviewCancelDeleteWhenConfigChanges() throws Exception {
        this.changeDuringConfirmation(() -> DdevDeleteAction.confirmAndDelete(getProject()), config -> {
            final var timestamp = java.nio.file.Files.getLastModifiedTime(config);
            java.nio.file.Files.writeString(config, "name: another\n");
            java.nio.file.Files.setLastModifiedTime(config, timestamp);
        });
    }

    @Test
    void reviewCancelImportWhenConfigChanges() throws Exception {
        this.changeDuringConfirmation(() -> DdevImportDatabaseAction.confirmAndImport(getProject(), DatabaseTarget.capture(getProject(), null), "/tmp/test.sql"),
                java.nio.file.Files::delete);
    }

    @Test
    void changingAnOverrideInvalidatesImport() throws Exception {
        this.changeDuringConfirmation(() -> DdevImportDatabaseAction.confirmAndImport(getProject(), DatabaseTarget.capture(getProject(), null), "/tmp/test.sql"),
                config -> java.nio.file.Files.writeString(config.resolveSibling("config.local.yaml"), "name: another\n"));
    }

    @Test
    void changingBinaryInvalidatesClear() throws Exception {
        this.changeDuringConfirmation(() -> new DdevClearSnapshotsAction().run(getProject()), config ->
                Mockito.when(de.php_perfect.intellij.ddev.state.DdevStateManager.getInstance(getProject()).getState()
                        .getDdevBinary()).thenReturn("another-ddev"));
    }

    @Test
    void changingBackupPolicyInvalidatesDelete() throws Exception {
        final var settings = DdevSettingsState.getInstance(getProject());
        final boolean original = settings.omitSnapshotOnDelete;
        try {
            this.changeDuringConfirmation(() -> DdevDeleteAction.confirmAndDelete(getProject()),
                    config -> settings.omitSnapshotOnDelete = !original);
        } finally {
            settings.omitSnapshotOnDelete = original;
        }
    }

    private interface Change {
        void apply(Path config) throws java.io.IOException;
    }

    private void changeDuringConfirmation(Runnable action, Change change) throws Exception {
        final Path config = DdevStateStub.configure(getProject(), getTestRootDisposable());
        final var dialogs = new java.util.ArrayList<String>();
        TestDialogManager.setTestDialog(message -> {
            dialogs.add(message);
            if (dialogs.size() == 1) {
                try {
                    change.apply(config);
                } catch (java.io.IOException e) {
                    throw new java.io.UncheckedIOException(e);
                }
            }
            return 0;
        });
        action.run();
        assertThat(dialogs).hasSize(2);
        assertThat(dialogs.getFirst()).contains(com.intellij.openapi.util.io.FileUtil.toSystemIndependentName(getProject().getBasePath()));
        assertThat(dialogs.getLast()).contains("could not be verified");
        Mockito.verifyNoInteractions(this.runner);
    }
}
