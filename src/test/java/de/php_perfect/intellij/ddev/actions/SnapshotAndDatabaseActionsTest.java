package de.php_perfect.intellij.ddev.actions;

import com.intellij.execution.wsl.WslPath;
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
import de.php_perfect.intellij.ddev.cmd.Service;
import de.php_perfect.intellij.ddev.cmd.Snapshot;
import de.php_perfect.intellij.ddev.notification.DdevNotifier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import javax.swing.*;
import java.io.File;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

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
    void createSnapshotActionInvokesRunner() {
        final DdevCreateSnapshotAction action = new DdevCreateSnapshotAction();
        action.actionPerformed(event(action));

        Mockito.verify(this.runner).createSnapshot(getProject());
    }

    @Test
    void clearSnapshotsActionRespectsConfirmation() {
        final DdevClearSnapshotsAction action = new DdevClearSnapshotsAction();

        TestDialogManager.setTestDialog(TestDialog.NO);
        action.actionPerformed(event(action));
        Mockito.verifyNoInteractions(this.runner);

        TestDialogManager.setTestDialog(TestDialog.YES);
        action.actionPerformed(event(action));
        Mockito.verify(this.runner).clearSnapshots(getProject());
    }

    @Test
    void clearSnapshotsActiveWhenAvailableAndConfigured() {
        DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.STOPPED);
        assertThat(new DdevClearSnapshotsAction().isActive(getProject())).isTrue();

        DdevStateStub.install(getProject(), getTestRootDisposable(), true, false, null);
        assertThat(new DdevClearSnapshotsAction().isActive(getProject())).isFalse();
    }

    @Test
    void databaseActionsActiveOnlyWhenRunningWithDatabase() {
        final var state = DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.RUNNING).getState();
        assertThat(new DdevImportDatabaseAction().isActive(getProject())).isFalse();
        assertThat(new DdevExportDatabaseAction().isActive(getProject())).isFalse();

        final DatabaseInfo dbInfo = new DatabaseInfo(DatabaseInfo.Type.MARIADB, "11.8", 3306, "db", "db", "db", "db", 33060);
        Mockito.when(state.getDescription()).thenReturn(Description.builder().status(Description.Status.RUNNING)
                .databaseInfo(dbInfo)
                .build());
        assertThat(new DdevCreateSnapshotAction().isActive(getProject())).isTrue();
        assertThat(new DdevRestoreSnapshotAction().isActive(getProject())).isTrue();
        assertThat(new DdevImportDatabaseAction().isActive(getProject())).isTrue();
        assertThat(new DdevExportDatabaseAction().isActive(getProject())).isTrue();

        // Unknown/empty database info or stopped/null db service disables database actions.
        Mockito.when(state.getDescription()).thenReturn(Description.builder().status(Description.Status.RUNNING)
                .databaseInfo(new DatabaseInfo(null, null, 0, null, null, null, null, 0))
                .build());
        assertThat(new DdevCreateSnapshotAction().isActive(getProject())).isFalse();

        final Service stoppedDb = Mockito.mock(Service.class);
        Mockito.when(stoppedDb.isTerminalAvailable()).thenReturn(false);
        Mockito.when(state.getDescription()).thenReturn(Description.builder().status(Description.Status.RUNNING)
                .databaseInfo(dbInfo)
                .services(Map.of("db", stoppedDb))
                .build());
        assertThat(new DdevCreateSnapshotAction().isActive(getProject())).isFalse();

        final Map<String, Service> nullDbEntry = new HashMap<>();
        nullDbEntry.put("db", null);
        Mockito.when(state.getDescription()).thenReturn(Description.builder().status(Description.Status.RUNNING)
                .databaseInfo(dbInfo)
                .services(nullDbEntry)
                .build());
        assertThat(new DdevCreateSnapshotAction().isActive(getProject())).isFalse();

        Mockito.when(state.getDescription()).thenReturn(Description.builder().status(Description.Status.RUNNING)
                .databaseInfo(dbInfo)
                .services(Map.of("db", new Service("ddev-site-db", null, null)))
                .build());
        assertThat(new DdevCreateSnapshotAction().isActive(getProject())).isTrue();

        DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.STOPPED);
        assertThat(new DdevCreateSnapshotAction().isActive(getProject())).isFalse();
        assertThat(new DdevImportDatabaseAction().isActive(getProject())).isFalse();
    }

    @Test
    void snapshotChooserLoadsNewestFirstAcrossOffsetsAndNotifiesOnFailure() throws Exception {
        final Snapshot older = new Snapshot("older", "2026-01-01T10:00:00+02:00");
        final Snapshot newer = new Snapshot("newer", "2026-01-01T09:00:00Z");
        final Snapshot blank = new Snapshot("  ", "2026-01-02T00:00:00Z");
        Mockito.when(this.ddev.listSnapshots("ddev", getProject())).thenReturn(List.of(older, blank, newer));

        assertThat(SnapshotChooser.loadSnapshots(getProject(), "ddev")).containsExactly(newer, older);

        Mockito.when(this.ddev.listSnapshots("broken", getProject()))
                .thenThrow(new CommandFailedException("failed"));
        assertThat(SnapshotChooser.loadSnapshots(getProject(), "broken")).isNull();
        Mockito.verify(this.notifier).notifySnapshotListFailed();

        final Project disposedProject = Mockito.mock(Project.class);
        Mockito.when(disposedProject.isDisposed()).thenReturn(true);
        Mockito.when(this.ddev.listSnapshots("broken", disposedProject))
                .thenThrow(new CommandFailedException("failed"));
        assertThat(SnapshotChooser.loadSnapshots(disposedProject, "broken")).isNull();
        Mockito.verify(disposedProject, Mockito.never()).getService(DdevNotifier.class);
    }

    @Test
    @SuppressWarnings("unchecked")
    void worktreeSnapshotsRestoreByPath() throws Exception {
        DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.RUNNING);
        final Snapshot local = new Snapshot("same-name", "2026-01-01T08:00:00Z", "same-name", "same-name");
        final Snapshot sibling = new Snapshot(
                "same-name",
                "2026-01-02T08:00:00Z",
                "same-name (feature-branch)",
                "/repo/feature-branch/.ddev/db_snapshots/same-name-mariadb_11.8.gz"
        );
        Mockito.when(this.ddev.listSnapshots("ddev", getProject())).thenReturn(List.of(local, sibling));

        assertThat(SnapshotChooser.loadSnapshots(getProject(), "ddev")).containsExactly(sibling, local);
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
    }

    @Test
    @SuppressWarnings("unchecked")
    void restoreSnapshotActionRunsThroughPopupChooser() throws Exception {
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

        Mockito.when(this.ddev.listSnapshots("ddev", getProject())).thenReturn(List.of());
        TestDialogManager.setTestDialog(TestDialog.OK);
        SnapshotChooser.restore(getProject(), "ddev");
        ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);
    }

    @Test
    void exportDatabaseActionDelegatesChosenFileAndHandlesCancel() {
        final FileChooserFactory factory = Mockito.mock(FileChooserFactory.class);
        final FileSaverDialog dialog = Mockito.mock(FileSaverDialog.class);
        final File target = this.tempDir.resolve("export.sql.gz").toFile();
        Mockito.when(factory.createSaveFileDialog(Mockito.any(FileSaverDescriptor.class), Mockito.eq(getProject())))
                .thenReturn(dialog);
        Mockito.when(dialog.save((Path) null, "db.sql.gz")).thenReturn(
                new VirtualFileWrapper(target),
                (VirtualFileWrapper) null
        );
        ServiceContainerUtil.replaceService(ApplicationManager.getApplication(), FileChooserFactory.class, factory, getTestRootDisposable());

        final DdevExportDatabaseAction action = new DdevExportDatabaseAction();
        action.actionPerformed(event(action));
        Mockito.verify(this.runner).exportDatabase(getProject(), target.getAbsolutePath());

        Mockito.reset(this.runner);
        action.actionPerformed(event(action));
        Mockito.verifyNoInteractions(this.runner);
    }

    @Test
    void importDatabaseActionChoosesAnyFileAndHandlesCancel() {
        final FileChooserFactory factory = Mockito.mock(FileChooserFactory.class);
        final FileChooserDialog dialog = Mockito.mock(FileChooserDialog.class);
        final VirtualFile dumpFile = new LightVirtualFile("DUMP.SQL", "");
        Mockito.when(factory.createFileChooser(Mockito.any(FileChooserDescriptor.class), Mockito.eq(getProject()), Mockito.isNull()))
                .thenReturn(dialog);
        Mockito.when(dialog.choose(Mockito.eq(getProject()), Mockito.any(VirtualFile[].class)))
                .thenReturn(new VirtualFile[]{dumpFile}, VirtualFile.EMPTY_ARRAY);
        ServiceContainerUtil.replaceService(ApplicationManager.getApplication(), FileChooserFactory.class, factory, getTestRootDisposable());
        TestDialogManager.setTestDialog(TestDialog.YES);

        final DdevImportDatabaseAction action = new DdevImportDatabaseAction();
        action.actionPerformed(event(action));
        Mockito.verify(this.runner).importDatabase(getProject(), dumpFile.getPath());

        Mockito.reset(this.runner);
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
    void resolveCommandPathDispatchesWslProjectsAsyncAndRejectsUnmappedPaths() {
        final List<String> dialogMessages = new ArrayList<>();
        TestDialogManager.setTestDialog(message -> {
            dialogMessages.add(message);
            return Messages.OK;
        });

        final AtomicReference<String> resolved = new AtomicReference<>();
        DdevDatabaseAction.deliverCommandPath(getProject(), null, "Import Database", resolved::set);
        assertThat(dialogMessages).singleElement().asString().contains("WSL");
        assertThat(resolved.get()).isNull();

        final Project disposed = Mockito.mock(Project.class);
        Mockito.when(disposed.isDisposed()).thenReturn(true);
        DdevDatabaseAction.deliverCommandPath(disposed, "/mnt/c/db.sql", "Import Database", resolved::set);
        assertThat(resolved.get()).isNull();

        // MockedStatic is thread-local, so this exercises the async handoff; WslAwareTest covers WSL path conversion.
        final CountDownLatch delivered = new CountDownLatch(1);
        final String basePath = getProject().getBasePath();
        try (MockedStatic<WslPath> wslPath = Mockito.mockStatic(WslPath.class)) {
            wslPath.when(() -> WslPath.parseWindowsUncPath(basePath))
                    .thenReturn(new WslPath("\\\\wsl$\\", "Ubuntu", "/home/user/project"));
            DdevDatabaseAction.resolveCommandPath(getProject(), "/tmp/db.sql", "Export Database", path -> {
                resolved.set(path);
                delivered.countDown();
            });
        }
        awaitLatchDispatchingEdt(delivered);
        assertThat(resolved.get()).isEqualTo("/tmp/db.sql");
    }

    @Test
    @SuppressWarnings("unchecked")
    void snapshotChooserHandlesMissingDatesRendererAndFilter() throws Exception {
        final Snapshot nullDate = new Snapshot("null-date", null);
        final Snapshot isoDate = new Snapshot("iso", "2026-01-01T00:00:00Z");
        final Snapshot blankLabelAndPath = new Snapshot("plain", "not-a-date", "  ", "  ");
        Mockito.when(this.ddev.listSnapshots("ddev", getProject()))
                .thenReturn(List.of(nullDate, isoDate, blankLabelAndPath));

        final List<Snapshot> loaded = SnapshotChooser.loadSnapshots(getProject(), "ddev");
        assertThat(loaded).hasSize(3);
        assertThat(loaded.getFirst()).isEqualTo(isoDate);
        assertThat(loaded.subList(1, 3)).containsExactlyInAnyOrder(nullDate, blankLabelAndPath);

        assertThat(SnapshotChooser.formatEntry(nullDate)).isEqualTo("null-date");
        assertThat(SnapshotChooser.formatEntry(blankLabelAndPath)).isEqualTo("plain");
        assertThat(blankLabelAndPath.displayLabel()).isEqualTo("plain");
        assertThat(blankLabelAndPath.restoreTarget()).isEqualTo("plain");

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

        callbackCaptor.getValue().consume(new Snapshot(null, null));
        Mockito.verifyNoInteractions(this.runner);
    }

    @Test
    void actionsHandleUnavailableStateAndMissingBinary() {
        DdevStateStub.install(getProject(), getTestRootDisposable(), false, false, null);
        assertThat(new DdevClearSnapshotsAction().isActive(getProject())).isFalse();
        assertThat(new DdevCreateSnapshotAction().isActive(getProject())).isFalse();

        final var unavailableBinaryState = DdevStateStub.install(getProject(), getTestRootDisposable(), true, false, null).getState();
        Mockito.when(unavailableBinaryState.getDdevBinary()).thenReturn(null);
        assertThat(new DdevCreateSnapshotAction().isActive(getProject())).isFalse();
        new DdevRestoreSnapshotAction().actionPerformed(event(new DdevRestoreSnapshotAction()));
        Mockito.when(unavailableBinaryState.getDdevBinary()).thenReturn("  ");
        new DdevRestoreSnapshotAction().actionPerformed(event(new DdevRestoreSnapshotAction()));
        Mockito.verifyNoInteractions(this.ddev);

        final var runningState = DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.RUNNING).getState();
        Mockito.when(runningState.getDescription()).thenReturn(null);
        assertThat(new DdevCreateSnapshotAction().isActive(getProject())).isFalse();
    }

    private static void awaitLatchDispatchingEdt(CountDownLatch latch) {
        final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (latch.getCount() > 0 && System.nanoTime() < deadline) {
            ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);
        }
        assertThat(latch.getCount()).isZero();
    }

    private AnActionEvent event(DdevRunAction action) {
        return TestActionEvent.createTestEvent(action, SimpleDataContext.getProjectContext(getProject()));
    }
}
