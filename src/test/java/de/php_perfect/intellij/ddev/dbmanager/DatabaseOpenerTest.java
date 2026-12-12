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
import de.php_perfect.intellij.ddev.cmd.DatabaseTarget;
import de.php_perfect.intellij.ddev.cmd.Ddev;
import de.php_perfect.intellij.ddev.cmd.DdevRunner;
import de.php_perfect.intellij.ddev.cmd.Description;
import de.php_perfect.intellij.ddev.cmd.Service;
import de.php_perfect.intellij.ddev.notification.DdevNotifier;
import de.php_perfect.intellij.ddev.settings.DdevSettingsState;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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

        DatabaseOpener.open(getProject(), null, "/tmp/site");

        Mockito.verify(this.runner).runHostCommand(getProject(), "/tmp/site", "dbeaver");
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

        DatabaseOpener.open(getProject(), null, null, DatabaseManager.IDE);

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
        DatabaseOpener.openAddOn(getProject(), null, null, DatabaseManager.PHPMYADMIN, true, opened::add);

        assertThat(opened).containsExactly("https://my-site.ddev.site:8037");
        Mockito.verifyNoInteractions(this.runner);
    }

    @Test
    void openAddOnOffersInstallWhenServiceIsMissingAndConfirmed() throws Exception {
        final String root = DdevStateStub.configure(getProject(), getTestRootDisposable()).getParent().getParent().toString();
        TestDialogManager.setTestDialog(TestDialog.YES);
        final Description description = Description.builder()
                .name("my-site")
                .services(Map.of())
                .build();
        Mockito.when(this.ddev.describeProject(Mockito.anyString(), Mockito.eq(getProject()), Mockito.eq("my-site")))
                .thenReturn(description);

        DatabaseOpener.openAddOn(getProject(), "my-site", root, DatabaseManager.ADMINER, true, url -> {
        });
        ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);

        final DatabaseTarget expected = DatabaseTarget.capture(getProject(), root);
        Mockito.verify(this.runner).installAddOn(Mockito.eq(getProject()), Mockito.eq(expected),
                Mockito.eq("ddev/ddev-adminer"), Mockito.any(Runnable.class));
    }

    @Test
    void openAddOnHandlesDescribeFailureGracefully() throws Exception {
        Mockito.when(this.ddev.describe(Mockito.anyString(), Mockito.eq(getProject())))
                .thenThrow(new CommandFailedException("boom"));

        final List<String> opened = new ArrayList<>();
        DatabaseOpener.openAddOn(getProject(), null, null, DatabaseManager.PHPMYADMIN, true, opened::add);

        assertThat(opened).isEmpty();
        Mockito.verifyNoInteractions(this.runner);
    }

    @Test
    void preferredUrlFallsBackFromHttpsToHttp() {
        assertThat(DatabaseOpener.preferredUrl(null)).isNull();
        assertThat(DatabaseOpener.preferredUrl(new Service("svc", "", "http://example.ddev.site")))
                .isEqualTo("http://example.ddev.site");
        assertThat(DatabaseOpener.preferredUrl(new Service("svc", "", ""))).isNull();
    }
}
