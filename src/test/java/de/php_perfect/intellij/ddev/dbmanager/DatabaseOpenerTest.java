package de.php_perfect.intellij.ddev.dbmanager;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.ui.TestDialog;
import com.intellij.openapi.ui.TestDialogManager;
import com.intellij.openapi.wm.ToolWindow;
import com.intellij.openapi.wm.ToolWindowManager;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.ServiceContainerUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import de.php_perfect.intellij.ddev.actions.DdevStateStub;
import de.php_perfect.intellij.ddev.cmd.CommandFailedException;
import de.php_perfect.intellij.ddev.cmd.Ddev;
import de.php_perfect.intellij.ddev.cmd.DdevRunner;
import de.php_perfect.intellij.ddev.cmd.Description;
import de.php_perfect.intellij.ddev.cmd.Service;
import de.php_perfect.intellij.ddev.notification.DdevNotifier;
import de.php_perfect.intellij.ddev.settings.DdevSettingsState;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

final class DatabaseOpenerTest extends BasePlatformTestCase {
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
        DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.RUNNING);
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
    void openUsesConfiguredHostCommandManager() {
        DdevSettingsState.getInstance(getProject()).databaseManager = DatabaseManager.DBEAVER.label();

        DatabaseOpener.open(getProject());

        Mockito.verify(this.runner).runHostCommand(getProject(), "dbeaver");
    }

    @Test
    void openToolWindowNotifiesWhenDatabasePluginIsMissing() {
        final ToolWindowManager toolWindowManager = Mockito.mock(ToolWindowManager.class);
        ServiceContainerUtil.replaceService(getProject(), ToolWindowManager.class, toolWindowManager, getTestRootDisposable());

        DatabaseOpener.openToolWindow(getProject(), DatabaseManager.IDE);

        Mockito.verify(this.notifier).notifyMissingPlugin("Database Tools and SQL", DatabaseManager.IDE.label());
    }

    @Test
    void openToolWindowActivatesExistingToolWindow() {
        final ToolWindowManager toolWindowManager = Mockito.mock(ToolWindowManager.class);
        final ToolWindow toolWindow = Mockito.mock(ToolWindow.class);
        Mockito.when(toolWindowManager.getToolWindow("Database")).thenReturn(toolWindow);
        ServiceContainerUtil.replaceService(getProject(), ToolWindowManager.class, toolWindowManager, getTestRootDisposable());

        DatabaseOpener.open(getProject(), DatabaseManager.IDE);

        Mockito.verify(toolWindow).activate(null);
    }

    @Test
    void openAddOnBrowsesPreferredUrlWhenInstalled() throws Exception {
        final Description description = Description.builder()
                .name("my-site")
                .services(Map.of("phpmyadmin", new Service("ddev-my-site-phpmyadmin", "https://my-site.ddev.site:8037", "http://my-site.ddev.site:8036")))
                .build();
        Mockito.when(this.ddev.describe(Mockito.anyString(), Mockito.eq(getProject()))).thenReturn(description);

        final List<String> opened = new ArrayList<>();
        DatabaseOpener.openAddOn(getProject(), DatabaseManager.PHPMYADMIN, true, opened::add);

        assertThat(opened).containsExactly("https://my-site.ddev.site:8037");
        Mockito.verifyNoInteractions(this.runner);
    }

    @Test
    void openAddOnOffersInstallAndRestartsWhenConfirmed() throws Exception {
        TestDialogManager.setTestDialog(TestDialog.YES);
        final Description description = Description.builder()
                .name("my-site")
                .services(Map.of())
                .build();
        Mockito.when(this.ddev.describe(Mockito.anyString(), Mockito.eq(getProject())))
                .thenReturn(description);

        DatabaseOpener.openAddOn(getProject(), DatabaseManager.ADMINER, true, url -> {
        });
        ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);

        final ArgumentCaptor<Runnable> afterInstall = ArgumentCaptor.forClass(Runnable.class);
        Mockito.verify(this.runner).installAddOn(Mockito.eq(getProject()), Mockito.eq("ddev/ddev-adminer"), afterInstall.capture());
        afterInstall.getValue().run();
        Mockito.verify(this.runner).restart(Mockito.eq(getProject()), Mockito.any(Runnable.class));
    }

    @Test
    void openAddOnSkipsInstallWhenDeclined() throws Exception {
        TestDialogManager.setTestDialog(TestDialog.NO);
        final Description description = Description.builder()
                .name("my-site")
                .services(Map.of())
                .build();
        Mockito.when(this.ddev.describe(Mockito.anyString(), Mockito.eq(getProject())))
                .thenReturn(description);

        DatabaseOpener.openAddOn(getProject(), DatabaseManager.ADMINER, true, url -> {
        });
        ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);

        Mockito.verifyNoInteractions(this.runner);
    }

    @Test
    void openAddOnHandlesDescribeFailureGracefully() throws Exception {
        Mockito.when(this.ddev.describe(Mockito.anyString(), Mockito.eq(getProject())))
                .thenThrow(new CommandFailedException("boom"));

        final List<String> opened = new ArrayList<>();
        DatabaseOpener.openAddOn(getProject(), DatabaseManager.PHPMYADMIN, true, opened::add);

        assertThat(opened).isEmpty();
        Mockito.verifyNoInteractions(this.runner);
    }
}
