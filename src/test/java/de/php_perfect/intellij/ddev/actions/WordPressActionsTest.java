package de.php_perfect.intellij.ddev.actions;

import com.intellij.execution.process.ProcessOutput;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.impl.SimpleDataContext;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.ui.TestDialog;
import com.intellij.openapi.ui.TestDialogManager;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.ServiceContainerUtil;
import com.intellij.testFramework.TestActionEvent;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import de.php_perfect.intellij.ddev.cmd.Ddev;
import de.php_perfect.intellij.ddev.cmd.Description;
import de.php_perfect.intellij.ddev.cmd.ProcessExecutor;
import de.php_perfect.intellij.ddev.cmd.Runner;
import de.php_perfect.intellij.ddev.notification.DdevNotifier;
import de.php_perfect.intellij.ddev.settings.DdevSettingsState;
import de.php_perfect.intellij.ddev.wordpress.WordPressConfigManager;
import de.php_perfect.intellij.ddev.wordpress.WordPressImportReconciler;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;

import static org.assertj.core.api.Assertions.assertThat;

final class WordPressActionsTest extends BasePlatformTestCase {
    private Path projectRoot;
    private Path wpConfig;
    private Path wpConfigDdev;
    private Path debugLog;

    @Override
    @BeforeEach
    protected void setUp() throws Exception {
        super.setUp();
        this.projectRoot = Path.of(Objects.requireNonNull(getProject().getBasePath()));
        Files.createDirectories(this.projectRoot);
        this.wpConfig = this.projectRoot.resolve("wp-config.php");
        this.wpConfigDdev = this.projectRoot.resolve("wp-config-ddev.php");
        this.debugLog = this.projectRoot.resolve("wp-content/debug.log");
        DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.RUNNING);
    }

    @Override
    @AfterEach
    protected void tearDown() throws Exception {
        try {
            TestDialogManager.setTestDialog(TestDialog.DEFAULT);
            Files.deleteIfExists(this.wpConfig);
            Files.deleteIfExists(this.wpConfigDdev);
            Files.deleteIfExists(this.debugLog);
            Files.deleteIfExists(this.debugLog.getParent());
        } finally {
            super.tearDown();
        }
    }

    @Test
    void openWordPressFileActionsCheckPresenceAndOpenFiles() throws Exception {
        final DdevOpenWordPressConfigAction openConfig = new DdevOpenWordPressConfigAction();
        final DdevOpenWordPressDdevConfigAction openDdevConfig = new DdevOpenWordPressDdevConfigAction();
        final DdevOpenWordPressDebugLogAction openDebugLog = new DdevOpenWordPressDebugLogAction();

        assertThat(openConfig.isActive(getProject())).isFalse();
        assertThat(openDdevConfig.isActive(getProject())).isFalse();
        assertThat(openDebugLog.isActive(getProject())).isFalse();

        Files.writeString(this.wpConfig, "<?php\n");
        Files.writeString(this.wpConfigDdev, "<?php\n");
        Files.createDirectories(this.debugLog.getParent());
        Files.writeString(this.debugLog, "log\n");

        assertThat(openConfig.isActive(getProject())).isTrue();
        assertThat(openDdevConfig.isActive(getProject())).isTrue();
        assertThat(openDebugLog.isActive(getProject())).isTrue();

        ApplicationManager.getApplication().invokeAndWait(() -> {
            openConfig.actionPerformed(event(openConfig));
            openDdevConfig.actionPerformed(event(openDdevConfig));
            openDebugLog.actionPerformed(event(openDebugLog));
        });

        assertThat(FileEditorManager.getInstance(getProject()).getOpenFiles())
                .extracting(VirtualFile::getName)
                .contains("wp-config.php", "wp-config-ddev.php", "debug.log");
    }

    @Test
    void debugActionsToggleBetweenDisabledEnabledAndSilent() throws Exception {
        Files.writeString(this.wpConfig, "<?php\ndefine( 'WP_DEBUG', false );\n");

        final DdevWordPressEnableDebugAction enable = new DdevWordPressEnableDebugAction();
        final DdevWordPressDisableDebugAction disable = new DdevWordPressDisableDebugAction();
        final DdevWordPressEnableSilentDebugAction enableSilent = new DdevWordPressEnableSilentDebugAction();
        final DdevWordPressDisableSilentDebugAction disableSilent = new DdevWordPressDisableSilentDebugAction();

        assertThat(enable.isActive(getProject())).isTrue();
        assertThat(disable.isActive(getProject())).isFalse();
        assertThat(enableSilent.isActive(getProject())).isTrue();
        assertThat(disableSilent.isActive(getProject())).isFalse();

        enable.actionPerformed(event(enable));
        awaitDebugState(true, false);
        assertThat(enable.isActive(getProject())).isFalse();
        assertThat(disable.isActive(getProject())).isTrue();
        assertThat(enableSilent.isActive(getProject())).isTrue();
        assertThat(disableSilent.isActive(getProject())).isFalse();

        enableSilent.actionPerformed(event(enableSilent));
        awaitDebugState(true, true);
        assertThat(enableSilent.isActive(getProject())).isFalse();
        assertThat(disable.isActive(getProject())).isFalse();
        assertThat(disableSilent.isActive(getProject())).isTrue();

        disableSilent.actionPerformed(event(disableSilent));
        awaitDebugState(false, false);
        assertThat(enable.isActive(getProject())).isTrue();
        assertThat(disableSilent.isActive(getProject())).isFalse();

        enable.actionPerformed(event(enable));
        awaitDebugState(true, false);
        disable.actionPerformed(event(disable));
        awaitDebugState(false, false);
    }

    @Test
    void debugActionPreservesUnsavedDocumentEditsAndNotifiesOnOwnershipTakeover() throws Exception {
        final DdevNotifier notifier = Mockito.mock(DdevNotifier.class);
        ServiceContainerUtil.replaceService(getProject(), DdevNotifier.class, notifier, getTestRootDisposable());
        Files.writeString(this.wpConfig, "<?php\n// #ddev-generated\ndefine( 'WP_DEBUG', false );\n");

        final VirtualFile vFile = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(this.wpConfig);
        assertThat(vFile).isNotNull();
        vFile.refresh(false, false);
        ApplicationManager.getApplication().invokeAndWait(() -> {
            FileDocumentManager.getInstance().reloadFiles(vFile);
            final Document document = FileDocumentManager.getInstance().getDocument(vFile);
            assertThat(document).isNotNull();
            // Unsaved in-memory edit must survive debug toggle.
            WriteCommandAction.runWriteCommandAction(getProject(),
                    () -> document.insertString(document.getTextLength(), "// unsaved-editor-note\n"));
        });

        final DdevWordPressEnableDebugAction enable = new DdevWordPressEnableDebugAction();
        enable.actionPerformed(event(enable));
        awaitDebugState(true, false);

        assertThat(Files.readString(this.wpConfig))
                .contains("define( 'WP_DEBUG', true );")
                .contains("// unsaved-editor-note")
                .doesNotContain("#ddev-generated");
        Mockito.verify(notifier).notifyWordPressConfigOwnershipTaken();
    }

    @Test
    void reconcilerInspectsDatabaseAndHandlesFailures() throws Exception {
        final ProcessExecutor executor = Mockito.mock(ProcessExecutor.class);
        final Ddev ddev = Mockito.mock(Ddev.class);
        final Runner runner = Mockito.mock(Runner.class);
        ServiceContainerUtil.replaceService(ApplicationManager.getApplication(), ProcessExecutor.class, executor, getTestRootDisposable());
        ServiceContainerUtil.replaceService(ApplicationManager.getApplication(), Ddev.class, ddev, getTestRootDisposable());
        ServiceContainerUtil.replaceService(getProject(), Runner.class, runner, getTestRootDisposable());

        Mockito.when(executor.executeCommandLine(Mockito.any(), Mockito.anyInt(), Mockito.eq(false)))
                .thenReturn(new ProcessOutput("wp_options\nwp_posts\n", "", 0, false, false))
                .thenReturn(new ProcessOutput("wp_\n", "", 0, false, false))
                .thenReturn(new ProcessOutput("https://local.ddev.site\n", "", 0, false, false))
                .thenReturn(new ProcessOutput("", "mysql failed", 1, false, false));
        Mockito.when(ddev.describeProject(Mockito.anyString(), Mockito.eq(getProject()), Mockito.eq("wp-site")))
                .thenReturn(Description.builder().name("wp-site").primaryUrl("https://local.ddev.site").build());

        final CountDownLatch flushed = new CountDownLatch(1);
        Mockito.doAnswer(inv -> {
            flushed.countDown();
            return null;
        }).when(runner).runOnSuccess(Mockito.any(), Mockito.anyString(), Mockito.any());

        DdevSettingsState.getInstance(getProject()).wordpressUrlImportPolicy = "Never";
        WordPressImportReconciler.reconcile(getProject(), this.projectRoot.toString(), "wp-site");
        Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> {
            ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);
            return flushed.getCount() == 0;
        });

        final CountDownLatch errorShown = new CountDownLatch(1);
        TestDialogManager.setTestDialog(msg -> {
            errorShown.countDown();
            return 0;
        });
        WordPressImportReconciler.reconcile(getProject(), this.projectRoot.toString(), "wp-site");
        Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> {
            ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);
            return errorShown.getCount() == 0;
        });
    }

    private void awaitDebugState(boolean expectedEnabled, boolean expectedSilent) {
        Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> {
            final WordPressConfigManager.DebugState state = WordPressConfigManager.readDebugState(this.projectRoot);
            return state != null && state.enabled() == expectedEnabled && state.silent() == expectedSilent;
        });
        ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);
    }

    private AnActionEvent event(DdevRunAction action) {
        return TestActionEvent.createTestEvent(action, SimpleDataContext.getProjectContext(getProject()));
    }
}
