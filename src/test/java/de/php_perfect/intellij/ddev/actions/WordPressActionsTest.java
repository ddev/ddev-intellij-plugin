package de.php_perfect.intellij.ddev.actions;

import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.impl.SimpleDataContext;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.TestActionEvent;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import de.php_perfect.intellij.ddev.cmd.Description;
import de.php_perfect.intellij.ddev.wordpress.WordPressConfigManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;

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
                .extracting(file -> file.getName())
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

    private void awaitDebugState(boolean expectedEnabled, boolean expectedSilent) throws Exception {
        final long deadline = System.currentTimeMillis() + 5000;
        while (System.currentTimeMillis() < deadline) {
            final WordPressConfigManager.DebugState state = WordPressConfigManager.readDebugState(this.projectRoot);
            if (state != null && state.enabled() == expectedEnabled && state.silent() == expectedSilent) {
                ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);
                return;
            }
            Thread.sleep(25);
        }
        final WordPressConfigManager.DebugState actual = WordPressConfigManager.readDebugState(this.projectRoot);
        assertThat(actual).isEqualTo(new WordPressConfigManager.DebugState(expectedEnabled, expectedSilent));
    }

    private AnActionEvent event(DdevRunAction action) {
        return TestActionEvent.createTestEvent(action, SimpleDataContext.getProjectContext(getProject()));
    }
}
