package de.php_perfect.intellij.ddev.actions;

import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.impl.SimpleDataContext;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.fileChooser.FileChooserDescriptor;
import com.intellij.openapi.fileChooser.FileChooserDialog;
import com.intellij.openapi.fileChooser.FileChooserFactory;
import com.intellij.openapi.fileChooser.FileSaverDescriptor;
import com.intellij.openapi.fileChooser.FileSaverDialog;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.Messages;
import com.intellij.openapi.ui.TestDialog;
import com.intellij.openapi.ui.TestDialogManager;
import com.intellij.openapi.ui.popup.IPopupChooserBuilder;
import com.intellij.openapi.ui.popup.JBPopup;
import com.intellij.openapi.ui.popup.JBPopupFactory;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.vfs.VirtualFileWrapper;
import com.intellij.testFramework.LightVirtualFile;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.ServiceContainerUtil;
import com.intellij.testFramework.TestActionEvent;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.util.Consumer;
import com.intellij.util.Function;
import de.php_perfect.intellij.ddev.cmd.CommandFailedException;
import de.php_perfect.intellij.ddev.cmd.DatabaseInfo;
import de.php_perfect.intellij.ddev.cmd.Ddev;
import de.php_perfect.intellij.ddev.cmd.DdevRunner;
import de.php_perfect.intellij.ddev.cmd.Description;
import de.php_perfect.intellij.ddev.cmd.Snapshot;
import de.php_perfect.intellij.ddev.notification.DdevNotifier;
import de.php_perfect.intellij.ddev.settings.DdevSettingsState;
import de.php_perfect.intellij.ddev.version.Version;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import javax.swing.*;
import java.io.File;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

final class SnapshotAndDatabaseActionsTest extends BasePlatformTestCase {
    @TempDir
    private Path tempDir;

    private DdevRunner runner;
    private Ddev ddev;
    private DdevNotifier notifier;

    @Override
    @BeforeEach
    protected void setUp() throws Exception {
        super.setUp();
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
        } finally {
            super.tearDown();
        }
    }

    @Test
    void excludesBlankOptionLikeAndTraversalSnapshotNames() throws Exception {
        final Snapshot blank = new Snapshot("", "2026-01-02T00:00:00Z");
        final Snapshot dot = new Snapshot(".", "2026-01-02T00:00:00Z", ".", ".", "/repo/main");
        final Snapshot dotDot = new Snapshot("..", "2026-01-02T00:00:00Z", "..", "..", "/repo/main");
        final Snapshot withSlash = new Snapshot("sub/snap", "2026-01-02T00:00:00Z", "sub/snap", "sub/snap", "/repo/main");
        final Snapshot withBackslash = new Snapshot("sub\\snap", "2026-01-02T00:00:00Z", "sub\\snap", "sub\\snap", "/repo/main");
        final Snapshot siblingTraversal = new Snapshot("snap", "2026-01-02T00:00:00Z", "snap (feat)", "/repo/feat/.ddev/db_snapshots/..", "/repo/feat");
        final Snapshot keep = new Snapshot("keep", "2026-01-01T00:00:00Z");
        Mockito.when(this.ddev.listSnapshots("ddev", getProject())).thenReturn(List.of(
                blank, new Snapshot("--latest", null), dot, dotDot, withSlash, withBackslash, siblingTraversal, keep
        ));
        assertThat(SnapshotChooser.loadSnapshots(getProject(), "ddev", true)).containsExactly(keep);
        assertThat(SnapshotChooser.loadSnapshots(getProject(), "ddev", false)).containsExactly(keep);
    }

    @Test
    void createSnapshotActionInvokesRunner() {
        final DdevCreateSnapshotAction action = new DdevCreateSnapshotAction();
        action.actionPerformed(event(action));

        Mockito.verify(this.runner).createSnapshot(getProject());
    }

    @Test
    void clearSnapshotsActionRespectsConfirmationAndGuardsUnsafeSnapshots() throws Exception {
        DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.RUNNING);
        final DdevClearSnapshotsAction action = new DdevClearSnapshotsAction();

        Mockito.when(this.ddev.listSnapshots("ddev", getProject()))
                .thenReturn(List.of(new Snapshot("safe-snap", "2026-01-01T00:00:00Z", "safe-snap", "safe-snap", "/repo/main")));

        TestDialogManager.setTestDialog(TestDialog.NO);
        action.actionPerformed(event(action));
        ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);
        Mockito.verifyNoInteractions(this.runner);

        TestDialogManager.setTestDialog(TestDialog.YES);
        action.actionPerformed(event(action));
        ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);
        Mockito.verify(this.runner).clearSnapshots(getProject());

        Mockito.reset(this.runner);
        final List<String> messages = new ArrayList<>();
        TestDialogManager.setTestDialog(message -> {
            messages.add(message);
            return Messages.YES;
        });

        // Unsafe local snapshot name like '..' must block bulk cleanup because DDEV removes '.ddev'.
        Mockito.when(this.ddev.listSnapshots("ddev", getProject())).thenReturn(List.of(
                new Snapshot("safe-snap", "2026-01-01T00:00:00Z", "safe-snap", "safe-snap", "/repo/main"),
                new Snapshot("..", "2026-01-02T00:00:00Z", "..", "..", "/repo/main")
        ));
        action.actionPerformed(event(action));
        ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);
        Mockito.verifyNoInteractions(this.runner);
        assertThat(messages).singleElement().asString().contains("unsafe name", ".ddev/db_snapshots");

        // No local snapshots shows info message and skips cleanup.
        messages.clear();
        Mockito.when(this.ddev.listSnapshots("ddev", getProject())).thenReturn(List.of());
        action.actionPerformed(event(action));
        ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);
        Mockito.verifyNoInteractions(this.runner);
        assertThat(messages).singleElement().asString().contains("no database snapshots");

        // Listing failure fails closed without invoking cleanup.
        messages.clear();
        Mockito.when(this.ddev.listSnapshots("ddev", getProject())).thenThrow(new CommandFailedException("failed"));
        action.actionPerformed(event(action));
        ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);
        Mockito.verifyNoInteractions(this.runner);
        Mockito.verify(this.notifier).notifySnapshotListFailed();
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
    void databaseActionsActiveOnlyWhenRunningWithDatabase() {
        final var state = DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.RUNNING).getState();
        assertThat(new DdevImportDatabaseAction().isActive(getProject())).isFalse();
        assertThat(new DdevExportDatabaseAction().isActive(getProject())).isFalse();

        Mockito.when(state.getDescription()).thenReturn(Description.builder().status(Description.Status.RUNNING)
                .databaseInfo(new DatabaseInfo(DatabaseInfo.Type.MARIADB, "11.8", 3306, "db", "db", "db", "db", 33060))
                .build());
        assertThat(new DdevCreateSnapshotAction().isActive(getProject())).isTrue();
        assertThat(new DdevRestoreSnapshotAction().isActive(getProject())).isTrue();
        assertThat(new DdevImportDatabaseAction().isActive(getProject())).isTrue();
        assertThat(new DdevExportDatabaseAction().isActive(getProject())).isTrue();

        DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.STOPPED);
        assertThat(new DdevCreateSnapshotAction().isActive(getProject())).isFalse();
        assertThat(new DdevImportDatabaseAction().isActive(getProject())).isFalse();
    }

    @Test
    void snapshotChooserLoadsNewestFirstAcrossOffsetsAndNotifiesOnFailure() throws Exception {
        final Snapshot older = new Snapshot("older", "2026-01-01T10:00:00+02:00");
        final Snapshot newer = new Snapshot("newer", "2026-01-01T09:00:00Z");
        Mockito.when(this.ddev.listSnapshots("ddev", getProject())).thenReturn(List.of(older, newer));

        assertThat(SnapshotChooser.loadSnapshots(getProject(), "ddev")).containsExactly(newer, older);

        Mockito.when(this.ddev.listSnapshots("broken", getProject()))
                .thenThrow(new CommandFailedException("failed"));
        assertThat(SnapshotChooser.loadSnapshots(getProject(), "broken")).isNull();
        Mockito.verify(this.notifier).notifySnapshotListFailed();

        final Project disposedProject = Mockito.mock(Project.class);
        Mockito.when(disposedProject.isDisposed()).thenReturn(true);
        Mockito.when(this.ddev.listSnapshots("broken", disposedProject))
                .thenThrow(new CommandFailedException("failed"));
        assertThat(SnapshotChooser.listRawSnapshots(disposedProject, "broken")).isNull();
        Mockito.verify(disposedProject, Mockito.never()).getService(DdevNotifier.class);
    }

    @Test
    @SuppressWarnings("unchecked")
    void worktreeSnapshotsRestoreByPathAndAreExcludedFromDeletion() throws Exception {
        DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.RUNNING);
        final Snapshot local = new Snapshot("same-name", "2026-01-01T08:00:00Z", "same-name", "same-name", "/repo/main");
        final Snapshot sibling = new Snapshot(
                "same-name",
                "2026-01-02T08:00:00Z",
                "same-name (feature-branch)",
                "/repo/feature-branch/.ddev/db_snapshots/same-name-mariadb_11.8.gz",
                "/repo/feature-branch"
        );
        Mockito.when(this.ddev.listSnapshots("ddev", getProject())).thenReturn(List.of(local, sibling));

        assertThat(SnapshotChooser.loadSnapshots(getProject(), "ddev", true)).containsExactly(sibling, local);
        assertThat(SnapshotChooser.loadSnapshots(getProject(), "ddev", false)).containsExactly(local);
        assertThat(SnapshotChooser.formatEntry(sibling)).startsWith("same-name (feature-branch) · ");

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

        TestDialogManager.setTestDialog(TestDialog.YES);
        callbackCaptor.getValue().consume(sibling);
        Mockito.verify(this.runner).restoreSnapshot(
                getProject(),
                "/repo/feature-branch/.ddev/db_snapshots/same-name-mariadb_11.8.gz"
        );

        final DdevDeleteSnapshotAction deleteAction = new DdevDeleteSnapshotAction();
        deleteAction.actionPerformed(event(deleteAction));
        ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);

        // Even if invoked with a sibling snapshot directly, delete refuses to target the local project.
        callbackCaptor.getValue().consume(sibling);
        Mockito.verify(this.runner, Mockito.never()).deleteSnapshot(Mockito.any(), Mockito.anyString());

        callbackCaptor.getValue().consume(local);
        Mockito.verify(this.runner).deleteSnapshot(getProject(), "same-name");
    }

    @Test
    @SuppressWarnings("unchecked")
    void restoreAndDeleteSnapshotActionsRunThroughPopupChooser() throws Exception {
        DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.RUNNING);
        final Snapshot snap = new Snapshot("snap-restore", "2026-01-01T00:00:00Z");
        Mockito.when(this.ddev.listSnapshots("ddev", getProject())).thenReturn(List.of(snap));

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
        Mockito.verify(this.runner).restoreSnapshot(getProject(), "snap-restore");

        TestDialogManager.setTestDialog(TestDialog.NO);
        final DdevDeleteSnapshotAction deleteAction = new DdevDeleteSnapshotAction();
        deleteAction.actionPerformed(event(deleteAction));
        ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);
        callbackCaptor.getValue().consume(snap);
        Mockito.verify(this.runner, Mockito.never()).deleteSnapshot(Mockito.any(), Mockito.anyString());

        TestDialogManager.setTestDialog(TestDialog.YES);
        callbackCaptor.getValue().consume(snap);
        Mockito.verify(this.runner).deleteSnapshot(getProject(), "snap-restore");

        Mockito.when(this.ddev.listSnapshots("ddev", getProject())).thenReturn(List.of());
        TestDialogManager.setTestDialog(TestDialog.OK);
        SnapshotChooser.restore(getProject(), "ddev");
        ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);
    }

    @Test
    void exportDatabaseActionDelegatesChosenFileToRunnerAndRejectsUnsafeExtensions() {
        final var state = DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.RUNNING).getState();
        Mockito.when(state.getDdevVersion()).thenReturn(new Version("v1.25.6"));

        final FileChooserFactory factory = Mockito.mock(FileChooserFactory.class);
        final FileSaverDialog dialog = Mockito.mock(FileSaverDialog.class);
        final File validTarget = this.tempDir.resolve("export.sql.gz").toFile();
        final File unsafeTarget = this.tempDir.resolve("backup.gz").toFile();
        Mockito.when(factory.createSaveFileDialog(Mockito.any(FileSaverDescriptor.class), Mockito.eq(getProject())))
                .thenReturn(dialog);
        Mockito.when(dialog.save((Path) null, "db.sql.gz")).thenReturn(
                new VirtualFileWrapper(validTarget),
                new VirtualFileWrapper(unsafeTarget),
                (VirtualFileWrapper) null
        );
        ServiceContainerUtil.replaceService(ApplicationManager.getApplication(), FileChooserFactory.class, factory, getTestRootDisposable());

        final DdevExportDatabaseAction action = new DdevExportDatabaseAction();
        action.actionPerformed(event(action));
        Mockito.verify(this.runner).exportDatabase(getProject(), validTarget.getAbsolutePath());

        Mockito.reset(this.runner);
        final List<String> errors = new ArrayList<>();
        TestDialogManager.setTestDialog(message -> {
            errors.add(message);
            return Messages.OK;
        });
        action.actionPerformed(event(action));
        Mockito.verifyNoInteractions(this.runner);
        assertThat(errors).singleElement().asString().contains(".sql.gz");

        action.actionPerformed(event(action));
        Mockito.verifyNoInteractions(this.runner);
    }

    @Test
    void importDatabaseActionChoosesFileRejectsUnsafeExtensionsAndHandlesCancel() {
        final var state = DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.RUNNING).getState();
        Mockito.when(state.getDdevVersion()).thenReturn(new Version("v1.25.6"));

        final FileChooserFactory factory = Mockito.mock(FileChooserFactory.class);
        final FileChooserDialog dialog = Mockito.mock(FileChooserDialog.class);
        final VirtualFile dumpFile = new LightVirtualFile("dump.sql.gz", "");
        final VirtualFile unsafeFile = new LightVirtualFile("backup.gz", "");
        Mockito.when(factory.createFileChooser(Mockito.any(FileChooserDescriptor.class), Mockito.eq(getProject()), Mockito.isNull()))
                .thenReturn(dialog);
        Mockito.when(dialog.choose(Mockito.eq(getProject()), Mockito.any(VirtualFile[].class)))
                .thenReturn(new VirtualFile[]{dumpFile}, new VirtualFile[]{unsafeFile}, VirtualFile.EMPTY_ARRAY);
        ServiceContainerUtil.replaceService(ApplicationManager.getApplication(), FileChooserFactory.class, factory, getTestRootDisposable());
        TestDialogManager.setTestDialog(TestDialog.YES);

        final DdevImportDatabaseAction action = new DdevImportDatabaseAction();
        action.actionPerformed(event(action));
        Mockito.verify(this.runner).importDatabase(getProject(), dumpFile.getPath());

        Mockito.reset(this.runner);
        final List<String> errors = new ArrayList<>();
        TestDialogManager.setTestDialog(message -> {
            errors.add(message);
            return Messages.YES;
        });
        action.actionPerformed(event(action));
        Mockito.verifyNoInteractions(this.runner);
        assertThat(errors).singleElement().asString().contains("not recognized by DDEV import-db");

        action.actionPerformed(event(action));
        Mockito.verifyNoInteractions(this.runner);
    }

    @Test
    void importDatabaseRequiresConfirmationBeforeRunning() {
        TestDialogManager.setTestDialog(TestDialog.NO);
        DdevImportDatabaseAction.confirmAndImport(getProject(), "/tmp/dump.sql.gz");
        Mockito.verifyNoInteractions(this.runner);

        TestDialogManager.setTestDialog(TestDialog.YES);
        DdevImportDatabaseAction.confirmAndImport(getProject(), "/tmp/dump.sql.gz");
        Mockito.verify(this.runner).importDatabase(getProject(), "/tmp/dump.sql.gz");
    }

    @Test
    void importDatabaseConfirmsMappedWslFileAndRejectsUnmappedBeforeConfirmation() {
        final List<String> dialogMessages = new ArrayList<>();
        final CountDownLatch errorShown = new CountDownLatch(1);
        TestDialogManager.setTestDialog(message -> {
            dialogMessages.add(message);
            errorShown.countDown();
            return Messages.OK;
        });

        DdevImportDatabaseAction.confirmAndImport(getProject(), "Z:\\unmapped.sql", true, (path, workDir) -> null);

        final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (errorShown.getCount() > 0 && System.nanoTime() < deadline) {
            ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);
        }
        assertThat(errorShown.getCount()).isZero();
        assertThat(dialogMessages).hasSize(1);
        assertThat(dialogMessages.getFirst()).contains("WSL");
        Mockito.verifyNoInteractions(this.runner);

        final CountDownLatch confirmShown = new CountDownLatch(1);
        TestDialogManager.setTestDialog(message -> {
            confirmShown.countDown();
            return Messages.YES;
        });
        DdevImportDatabaseAction.confirmAndImport(getProject(), "C:\\dumps\\db.sql", true, (path, workDir) -> "/mnt/c/dumps/db.sql");
        final long confirmDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (confirmShown.getCount() > 0 && System.nanoTime() < confirmDeadline) {
            ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);
        }
        assertThat(confirmShown.getCount()).isZero();
        Mockito.verify(this.runner).importDatabase(getProject(), "C:\\dumps\\db.sql");
    }

    @Test
    @SuppressWarnings("unchecked")
    void snapshotChooserHandlesNullDatesNonIsoFallbackRendererFilterAndInvalidTargets() throws Exception {
        final Snapshot nullDateA = new Snapshot("null-a", null);
        final Snapshot nullDateB = new Snapshot("null-b", null);
        final Snapshot rawDateOld = new Snapshot("raw-old", "2024/01/01");
        final Snapshot rawDateNew = new Snapshot("raw-new", "2025/01/01");
        final Snapshot isoDate = new Snapshot("iso", "2026-01-01T00:00:00Z");
        final Snapshot blankLabelAndPath = new Snapshot("plain", "", "  ", "  ", null);
        Mockito.when(this.ddev.listSnapshots("ddev", getProject()))
                .thenReturn(Arrays.asList(null, nullDateA, rawDateOld, isoDate, nullDateB, rawDateNew, blankLabelAndPath));

        final List<Snapshot> loaded = SnapshotChooser.loadSnapshots(getProject(), "ddev", true);
        assertThat(loaded).hasSize(6);
        assertThat(loaded.subList(0, 3)).containsExactly(isoDate, rawDateNew, rawDateOld);
        assertThat(loaded.subList(3, 6)).containsExactlyInAnyOrder(nullDateA, nullDateB, blankLabelAndPath);

        assertThat(SnapshotChooser.formatEntry(nullDateA)).isEqualTo("null-a");
        assertThat(SnapshotChooser.formatEntry(blankLabelAndPath)).isEqualTo("plain");
        assertThat(SnapshotChooser.formatEntry(rawDateNew)).isEqualTo("raw-new · 2025/01/01");
        assertThat(blankLabelAndPath.isLocal()).isTrue();
        assertThat(blankLabelAndPath.displayLabel()).isEqualTo("plain");
        assertThat(blankLabelAndPath.restoreTarget()).isEqualTo("plain");
        assertThat(new Snapshot(null, null).hasUsableName()).isFalse();

        final JBPopupFactory popupFactory = Mockito.mock(JBPopupFactory.class);
        final IPopupChooserBuilder<Snapshot> builder = Mockito.mock(IPopupChooserBuilder.class);
        final JBPopup popup = Mockito.mock(JBPopup.class);
        final ArgumentCaptor<ListCellRenderer<? super Snapshot>> rendererCaptor = ArgumentCaptor.forClass(ListCellRenderer.class);
        final ArgumentCaptor<Function<Snapshot, String>> namerCaptor = ArgumentCaptor.forClass(Function.class);
        final ArgumentCaptor<Consumer<Snapshot>> callbackCaptor = ArgumentCaptor.forClass(Consumer.class);
        Mockito.when(popupFactory.createPopupChooserBuilder(Mockito.anyList())).thenReturn((IPopupChooserBuilder) builder);
        Mockito.when(builder.setTitle(Mockito.anyString())).thenReturn(builder);
        Mockito.when(builder.setRenderer(rendererCaptor.capture())).thenReturn(builder);
        Mockito.when(builder.setNamerForFiltering(namerCaptor.capture())).thenReturn(builder);
        Mockito.when(builder.setFilterAlwaysVisible(Mockito.anyBoolean())).thenReturn(builder);
        Mockito.when(builder.setItemChosenCallback(callbackCaptor.capture())).thenReturn(builder);
        Mockito.when(builder.createPopup()).thenReturn(popup);
        ServiceContainerUtil.replaceService(ApplicationManager.getApplication(), JBPopupFactory.class, popupFactory, getTestRootDisposable());

        SnapshotChooser.restore(getProject(), "ddev");
        ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);

        final JList<Snapshot> list = new JList<>();
        rendererCaptor.getValue().getListCellRendererComponent(list, isoDate, 0, false, false);
        rendererCaptor.getValue().getListCellRendererComponent(list, null, 0, false, false);
        assertThat(namerCaptor.getValue().fun(isoDate)).isEqualTo("iso");
        assertThat(namerCaptor.getValue().fun(new Snapshot(null, null))).isEmpty();

        // Invalid snapshot targets are ignored safely.
        callbackCaptor.getValue().consume(new Snapshot("--latest", null));
        Mockito.verifyNoInteractions(this.runner);
    }

    @Test
    @SuppressWarnings("unchecked")
    void worktreeSnapshotsWithCollidingLabelsIncludeSourceRootInPickerAndConfirmation() throws Exception {
        DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.RUNNING);
        final Snapshot wtA = new Snapshot(
                "backup",
                "2026-12-01T09:00:00Z",
                "backup (app)",
                "/repos/feat-a/app/.ddev/db_snapshots/backup-mariadb_11.8.zst",
                "/repos/feat-a/app"
        );
        final Snapshot wtB = new Snapshot(
                "backup",
                "2026-12-01T09:00:00Z",
                "backup (app)",
                "/repos/feat-b/app/.ddev/db_snapshots/backup-mariadb_11.8.zst",
                "/repos/feat-b/app"
        );
        final Snapshot distinct = new Snapshot("local-only", "2026-12-01T08:00:00Z", "local-only", "local-only", "/repos/main/app");
        Mockito.when(this.ddev.listSnapshots("ddev", getProject())).thenReturn(List.of(wtA, wtB, distinct));

        assertThat(SnapshotChooser.findAmbiguousTargets(List.of(wtA, wtB, distinct), true)).isEmpty();
        assertThat(SnapshotChooser.findCollidingLabels(List.of(wtA, wtB, distinct))).containsExactly("backup (app)");

        final JBPopupFactory popupFactory = Mockito.mock(JBPopupFactory.class);
        final IPopupChooserBuilder<Snapshot> builder = Mockito.mock(IPopupChooserBuilder.class);
        final JBPopup popup = Mockito.mock(JBPopup.class);
        final ArgumentCaptor<ListCellRenderer<? super Snapshot>> rendererCaptor = ArgumentCaptor.forClass(ListCellRenderer.class);
        final ArgumentCaptor<Function<Snapshot, String>> namerCaptor = ArgumentCaptor.forClass(Function.class);
        final ArgumentCaptor<Consumer<Snapshot>> callbackCaptor = ArgumentCaptor.forClass(Consumer.class);
        Mockito.when(popupFactory.createPopupChooserBuilder(Mockito.anyList())).thenReturn((IPopupChooserBuilder) builder);
        Mockito.when(builder.setTitle(Mockito.anyString())).thenReturn(builder);
        Mockito.when(builder.setRenderer(rendererCaptor.capture())).thenReturn(builder);
        Mockito.when(builder.setNamerForFiltering(namerCaptor.capture())).thenReturn(builder);
        Mockito.when(builder.setFilterAlwaysVisible(Mockito.anyBoolean())).thenReturn(builder);
        Mockito.when(builder.setItemChosenCallback(callbackCaptor.capture())).thenReturn(builder);
        Mockito.when(builder.createPopup()).thenReturn(popup);
        ServiceContainerUtil.replaceService(ApplicationManager.getApplication(), JBPopupFactory.class, popupFactory, getTestRootDisposable());

        SnapshotChooser.restore(getProject(), "ddev");
        ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);

        final JList<Snapshot> list = new JList<>();
        final String renderedA = ((JLabel) rendererCaptor.getValue().getListCellRendererComponent(list, wtA, 0, false, false)).getText();
        final String renderedB = ((JLabel) rendererCaptor.getValue().getListCellRendererComponent(list, wtB, 1, false, false)).getText();
        final String renderedLocal = ((JLabel) rendererCaptor.getValue().getListCellRendererComponent(list, distinct, 2, false, false)).getText();
        assertThat(renderedA).startsWith("backup (app) [/repos/feat-a/app] · ");
        assertThat(renderedB).startsWith("backup (app) [/repos/feat-b/app] · ");
        assertThat(renderedLocal).startsWith("local-only · ");
        assertThat(namerCaptor.getValue().fun(wtA)).isEqualTo("backup (app) [/repos/feat-a/app]");
        assertThat(namerCaptor.getValue().fun(wtB)).isEqualTo("backup (app) [/repos/feat-b/app]");

        final List<String> confirmMessages = new ArrayList<>();
        TestDialogManager.setTestDialog(message -> {
            confirmMessages.add(message);
            return Messages.YES;
        });
        callbackCaptor.getValue().consume(wtB);
        assertThat(confirmMessages).singleElement().asString().contains("backup (app) [/repos/feat-b/app]");
        Mockito.verify(this.runner).restoreSnapshot(getProject(), "/repos/feat-b/app/.ddev/db_snapshots/backup-mariadb_11.8.zst");
    }

    @Test
    void snapshotChooserSortsOffsetTimestampsAndUnparseableDatesTransitively() throws Exception {
        final Snapshot earlierUtcHigherClock = new Snapshot("offset", "2026-01-01T10:00:00+02:00");
        final Snapshot laterUtcLowerClock = new Snapshot("utc", "2026-01-01T09:00:00Z");
        final Snapshot unparseableBetween = new Snapshot("raw", "2026-01-01T09:30");
        final Snapshot blank = new Snapshot("blank", "   ");

        for (List<Snapshot> input : List.of(
                List.of(earlierUtcHigherClock, laterUtcLowerClock, unparseableBetween, blank),
                List.of(unparseableBetween, blank, earlierUtcHigherClock, laterUtcLowerClock),
                List.of(blank, unparseableBetween, laterUtcLowerClock, earlierUtcHigherClock)
        )) {
            Mockito.when(this.ddev.listSnapshots("ddev", getProject())).thenReturn(input);
            assertThat(SnapshotChooser.loadSnapshots(getProject(), "ddev", true))
                    .containsExactly(laterUtcLowerClock, earlierUtcHigherClock, unparseableBetween, blank);
        }
    }

    @Test
    void actionsHandleUnavailableStateMissingBinaryAndDeleteNameFallbacks() {
        DdevStateStub.install(getProject(), getTestRootDisposable(), false, false, null);
        assertThat(new DdevDeleteSnapshotAction().isActive(getProject())).isFalse();
        assertThat(new DdevClearSnapshotsAction().isActive(getProject())).isFalse();
        assertThat(new DdevCreateSnapshotAction().isActive(getProject())).isFalse();

        final var unavailableBinaryState = DdevStateStub.install(getProject(), getTestRootDisposable(), true, false, null).getState();
        Mockito.when(unavailableBinaryState.getDdevBinary()).thenReturn(null);
        assertThat(new DdevCreateSnapshotAction().isActive(getProject())).isFalse();
        new DdevRestoreSnapshotAction().actionPerformed(event(new DdevRestoreSnapshotAction()));
        new DdevDeleteSnapshotAction().actionPerformed(event(new DdevDeleteSnapshotAction()));
        new DdevClearSnapshotsAction().actionPerformed(event(new DdevClearSnapshotsAction()));
        Mockito.when(unavailableBinaryState.getDdevBinary()).thenReturn("  ");
        new DdevRestoreSnapshotAction().actionPerformed(event(new DdevRestoreSnapshotAction()));
        new DdevDeleteSnapshotAction().actionPerformed(event(new DdevDeleteSnapshotAction()));
        new DdevClearSnapshotsAction().actionPerformed(event(new DdevClearSnapshotsAction()));
        Mockito.verifyNoInteractions(this.ddev);

        final var runningState = DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.RUNNING).getState();
        Mockito.when(runningState.getDescription()).thenReturn(null);
        assertThat(new DdevCreateSnapshotAction().isActive(getProject())).isFalse();
        assertThat(new DdevDeleteAction().isActive(getProject())).isTrue();
    }

    @Test
    void deleteActionResolvesCurrentProjectBeforeConfirmationAndBindsTarget() throws Exception {
        final var state = DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.RUNNING).getState();
        // Cached state still has the stale name "project-a", while live `ddev describe` reports "project-b".
        Mockito.when(state.getDescription()).thenReturn(Description.builder().name("project-a").status(Description.Status.RUNNING).build());
        Mockito.when(this.ddev.describe("ddev", getProject())).thenReturn(Description.builder().name("project-b").status(Description.Status.RUNNING).build());

        final List<String> dialogMessages = new ArrayList<>();
        TestDialogManager.setTestDialog(message -> {
            dialogMessages.add(message);
            return Messages.NO;
        });

        final DdevDeleteAction action = new DdevDeleteAction();
        action.actionPerformed(event(action));
        ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);
        assertThat(dialogMessages).singleElement().asString().contains("project-b").doesNotContain("project-a");
        Mockito.verifyNoInteractions(this.runner);

        dialogMessages.clear();
        TestDialogManager.setTestDialog(message -> {
            dialogMessages.add(message);
            return Messages.YES;
        });
        action.actionPerformed(event(action));
        ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);
        assertThat(dialogMessages).singleElement().asString().contains("project-b");
        Mockito.verify(this.runner).delete(getProject(), "project-b");

        // When live resolution fails or returns an unsafe name, delete aborts without calling the runner.
        Mockito.reset(this.runner);
        dialogMessages.clear();
        Mockito.when(this.ddev.describe("ddev", getProject())).thenThrow(new CommandFailedException("broken config"));
        action.actionPerformed(event(action));
        ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);
        Mockito.verifyNoInteractions(this.runner);
        assertThat(dialogMessages).singleElement().asString().contains("Could not determine the current DDEV project name");

        assertThat(DdevDeleteAction.resolveCurrentProjectName(getProject(), "ddev")).isNull();
        Mockito.doReturn(Description.builder().name("--all").build()).when(this.ddev).describe("ddev", getProject());
        assertThat(DdevDeleteAction.resolveCurrentProjectName(getProject(), "ddev")).isNull();
        Mockito.doReturn(Description.builder().name("   ").build()).when(this.ddev).describe("ddev", getProject());
        assertThat(DdevDeleteAction.resolveCurrentProjectName(getProject(), "ddev")).isNull();

        Mockito.when(state.getDdevBinary()).thenReturn("  ");
        action.actionPerformed(event(action));
        Mockito.verifyNoInteractions(this.runner);
    }

    @Test
    void deleteConfirmMessageReflectsSettings() {
        final DdevSettingsState settings = DdevSettingsState.getInstance(getProject());
        final boolean origOmit = settings.omitSnapshotOnDelete;
        try {
            settings.omitSnapshotOnDelete = false;
            assertThat(DdevDeleteAction.confirmMessage(getProject(), "demo"))
                    .contains("database", "snapshot is saved first");

            settings.omitSnapshotOnDelete = true;
            assertThat(DdevDeleteAction.confirmMessage(getProject(), "demo"))
                    .contains("database", "without creating a database snapshot");
        } finally {
            settings.omitSnapshotOnDelete = origOmit;
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void snapshotChooserBlocksAmbiguousDuplicateTargetsForRestoreAndDelete() throws Exception {
        DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.RUNNING);
        final Snapshot baselineGz = new Snapshot("baseline", "2026-01-01T08:00:00Z", "baseline", "baseline", "/repo/main");
        final Snapshot baselineZst = new Snapshot("baseline", "2026-01-02T08:00:00Z", "baseline", "baseline", "/repo/main");
        final Snapshot unique = new Snapshot("unique", "2026-01-03T08:00:00Z", "unique", "unique", "/repo/main");
        final Snapshot siblingDupA = new Snapshot("shared", "2026-01-01T09:00:00Z", "shared (feat)", "/repo/feat/.ddev/db_snapshots/shared-mariadb_10.11.gz", "/repo/feat");
        final Snapshot siblingDupB = new Snapshot("shared", "2026-01-02T09:00:00Z", "shared (feat)", "/repo/feat/.ddev/db_snapshots/shared-mariadb_10.11.gz", "/repo/feat");
        Mockito.when(this.ddev.listSnapshots("ddev", getProject()))
                .thenReturn(List.of(baselineGz, baselineZst, unique, siblingDupA, siblingDupB));

        assertThat(SnapshotChooser.findAmbiguousTargets(List.of(baselineGz, baselineZst, unique, siblingDupA, siblingDupB), true))
                .containsExactlyInAnyOrder("baseline", "/repo/feat/.ddev/db_snapshots/shared-mariadb_10.11.gz");
        assertThat(SnapshotChooser.findAmbiguousTargets(List.of(baselineGz, baselineZst, unique), false))
                .containsExactly("baseline");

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

        final List<String> messages = new ArrayList<>();
        TestDialogManager.setTestDialog(message -> {
            messages.add(message);
            return Messages.YES;
        });

        SnapshotChooser.restore(getProject(), "ddev");
        ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);

        callbackCaptor.getValue().consume(baselineZst);
        callbackCaptor.getValue().consume(siblingDupB);
        Mockito.verifyNoInteractions(this.runner);
        assertThat(messages).hasSize(2);
        assertThat(messages.get(0)).contains("baseline", ".ddev/db_snapshots");
        assertThat(messages.get(1)).contains("shared (feat)", ".ddev/db_snapshots");

        callbackCaptor.getValue().consume(unique);
        Mockito.verify(this.runner).restoreSnapshot(getProject(), "unique");

        Mockito.reset(this.runner);
        messages.clear();
        SnapshotChooser.delete(getProject(), "ddev");
        ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);

        callbackCaptor.getValue().consume(baselineGz);
        Mockito.verifyNoInteractions(this.runner);
        assertThat(messages).singleElement().asString().contains("baseline", ".ddev/db_snapshots");

        callbackCaptor.getValue().consume(unique);
        Mockito.verify(this.runner).deleteSnapshot(getProject(), "unique");
    }

    private AnActionEvent event(DdevRunAction action) {
        return TestActionEvent.createTestEvent(action, SimpleDataContext.getProjectContext(getProject()));
    }
}
