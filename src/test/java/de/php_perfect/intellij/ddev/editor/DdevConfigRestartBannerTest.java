package de.php_perfect.intellij.ddev.editor;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.fileEditor.FileEditor;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.testFramework.ServiceContainerUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.ui.EditorNotificationPanel;
import de.php_perfect.intellij.ddev.cmd.DdevRunnerImpl;
import de.php_perfect.intellij.ddev.cmd.Description;
import de.php_perfect.intellij.ddev.cmd.Runner;
import de.php_perfect.intellij.ddev.state.DdevStateManager;
import de.php_perfect.intellij.ddev.state.State;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import javax.swing.*;
import java.util.function.Function;

final class DdevConfigRestartBannerTest extends BasePlatformTestCase {
    private DdevConfigRestartTracker tracker;

    @Override
    @BeforeEach
    protected void setUp() throws Exception {
        super.setUp();
        this.tracker = DdevConfigRestartTracker.getInstance(getProject());
        this.tracker.clearRestartRequired();
    }

    @Override
    @AfterEach
    protected void tearDown() throws Exception {
        try {
            this.tracker.clearRestartRequired();
        } finally {
            super.tearDown();
        }
    }

    @Test
    void identifiesDdevConfigFiles() {
        Assertions.assertTrue(DdevConfigRestartTracker.isDdevConfigFile("/repo/app", "/repo/app/.ddev/config.yaml"));
        Assertions.assertTrue(DdevConfigRestartTracker.isDdevConfigFile("/repo/app/", "/repo/app/.ddev/php/custom.ini"));
        Assertions.assertTrue(DdevConfigRestartTracker.isDdevConfigFile("C:\\repo\\app", "C:\\repo\\app\\.ddev\\docker-compose.redis.yaml"));

        Assertions.assertFalse(DdevConfigRestartTracker.isDdevConfigFile("/repo/app", "/repo/app/src/index.php"));
        Assertions.assertFalse(DdevConfigRestartTracker.isDdevConfigFile("/repo/app", "/repo/app/.ddev/db_snapshots/snap.gz"));
        Assertions.assertFalse(DdevConfigRestartTracker.isDdevConfigFile("/repo/app", "/repo/app/.ddev/.ddev-docker-compose-full.yaml"));
        Assertions.assertFalse(DdevConfigRestartTracker.isDdevConfigFile("/repo/app", "/repo/app/.ddev/.gitignore"));
        Assertions.assertFalse(DdevConfigRestartTracker.isDdevConfigFile(null, "/repo/app/.ddev/config.yaml"));
    }

    @Test
    void showsBannerAfterSavingDdevConfigWhileRunningAndClearsOnStopOrClear() {
        this.installState(Description.Status.RUNNING);
        final String basePath = getProject().getBasePath();
        Assertions.assertNotNull(basePath);

        final VirtualFile configFile = Mockito.mock(VirtualFile.class);
        Mockito.when(configFile.getPath()).thenReturn(basePath + "/.ddev/config.yaml");
        final VirtualFile nonConfigFile = Mockito.mock(VirtualFile.class);
        Mockito.when(nonConfigFile.getPath()).thenReturn(basePath + "/src/index.php");

        final DdevConfigRestartBannerProvider provider = new DdevConfigRestartBannerProvider();
        Assertions.assertNull(provider.collectNotificationData(getProject(), configFile));

        // Saving a non-.ddev file does not trigger the banner.
        this.tracker.onFileSaved(nonConfigFile);
        Assertions.assertFalse(this.tracker.isRestartRequired());

        // Saving a .ddev config file while running enables the banner.
        this.tracker.onFileSaved(configFile);
        Assertions.assertTrue(this.tracker.isRestartRequired());

        final Function<? super FileEditor, ? extends JComponent> factory = provider.collectNotificationData(getProject(), configFile);
        Assertions.assertNotNull(factory);
        final JComponent panel = factory.apply(Mockito.mock(FileEditor.class));
        Assertions.assertInstanceOf(EditorNotificationPanel.class, panel);
        Assertions.assertNull(provider.collectNotificationData(getProject(), nonConfigFile));

        // Transitioning out of RUNNING clears the flag.
        this.tracker.onDescriptionChanged(Description.builder().name("demo").status(Description.Status.STOPPED).build());
        Assertions.assertFalse(this.tracker.isRestartRequired());
        Assertions.assertNull(provider.collectNotificationData(getProject(), configFile));
    }

    @Test
    void doesNotTriggerBannerWhileProjectIsStopped() {
        this.installState(Description.Status.STOPPED);
        final VirtualFile configFile = Mockito.mock(VirtualFile.class);
        Mockito.when(configFile.getPath()).thenReturn(getProject().getBasePath() + "/.ddev/config.yaml");

        this.tracker.onFileSaved(configFile);

        Assertions.assertFalse(this.tracker.isRestartRequired());
        Assertions.assertNull(new DdevConfigRestartBannerProvider().collectNotificationData(getProject(), configFile));
    }

    @Test
    void restartClearsBannerFlag() {
        this.installState(Description.Status.RUNNING);
        final VirtualFile configFile = Mockito.mock(VirtualFile.class);
        Mockito.when(configFile.getPath()).thenReturn(getProject().getBasePath() + "/.ddev/config.yaml");
        this.tracker.onFileSaved(configFile);
        Assertions.assertTrue(this.tracker.isRestartRequired());

        final Runner runner = Mockito.mock(Runner.class);
        ServiceContainerUtil.replaceService(getProject(), Runner.class, runner, getTestRootDisposable());
        new DdevRunnerImpl().restart(getProject());

        Assertions.assertFalse(this.tracker.isRestartRequired());
    }

    private void installState(Description.Status status) {
        final State state = Mockito.mock(State.class);
        Mockito.when(state.isAvailable()).thenReturn(true);
        Mockito.when(state.isConfigured()).thenReturn(true);
        Mockito.when(state.getDdevBinary()).thenReturn("ddev");
        Mockito.when(state.getDescription()).thenReturn(Description.builder().name("demo").status(status).build());
        final DdevStateManager manager = Mockito.mock(DdevStateManager.class);
        Mockito.when(manager.getState()).thenReturn(state);
        ServiceContainerUtil.replaceService(getProject(), DdevStateManager.class, manager, getTestRootDisposable());
    }
}
