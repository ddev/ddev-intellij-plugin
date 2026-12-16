package de.php_perfect.intellij.ddev.notification;

import com.intellij.ide.browsers.BrowserLauncher;
import com.intellij.notification.Notification;
import com.intellij.notification.NotificationAction;
import com.intellij.notification.NotificationsManager;
import com.intellij.openapi.actionSystem.impl.SimpleDataContext;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.ide.CopyPasteManager;
import com.intellij.openapi.project.Project;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.ServiceContainerUtil;
import com.intellij.testFramework.TestActionEvent;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import de.php_perfect.intellij.ddev.actions.ChangeSettingsAction;
import de.php_perfect.intellij.ddev.actions.DisableCheckForUpdatesAction;
import de.php_perfect.intellij.ddev.actions.InstallationInstructionsAction;
import de.php_perfect.intellij.ddev.actions.UpgradeInstructionsAction;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.awt.datatransfer.DataFlavor;

final class DdevNotifierTest extends BasePlatformTestCase {
    @Override
    @BeforeEach
    protected void setUp() throws Exception {
        super.setUp();
    }

    @Test
    void notifyInstallDdev() {
        Project project = getProject();

        NotificationsManager notificationManager = NotificationsManager.getNotificationsManager();
        Notification[] notifications = notificationManager.getNotificationsOfType(Notification.class, project);
        assertEmpty(notifications);

        new DdevNotifierImpl(project).notifyInstallDdev();

        this.waitForEventQueue();

        notifications = notificationManager.getNotificationsOfType(Notification.class, project);
        assertSize(1, notifications);
        assertSize(2, notifications[0].getActions());
        assertInstanceOf(notifications[0].getActions().get(0), InstallationInstructionsAction.class);
        assertInstanceOf(notifications[0].getActions().get(1), ChangeSettingsAction.class);
    }

    @Test
    void notifyNewVersionAvailable() {
        Project project = getProject();

        NotificationsManager notificationManager = NotificationsManager.getNotificationsManager();
        Notification[] notifications = notificationManager.getNotificationsOfType(Notification.class, project);
        assertEmpty(notifications);

        new DdevNotifierImpl(project).notifyNewVersionAvailable("1.0.0", "2.0.0");

        this.waitForEventQueue();

        notifications = notificationManager.getNotificationsOfType(Notification.class, project);
        assertSize(1, notifications);
        assertSize(2, notifications[0].getActions());
        assertInstanceOf(notifications[0].getActions().get(0), UpgradeInstructionsAction.class);
        assertInstanceOf(notifications[0].getActions().get(1), DisableCheckForUpdatesAction.class);
    }

    @Test
    void notifyAlreadyLatestVersion() {
        Project project = getProject();

        NotificationsManager notificationManager = NotificationsManager.getNotificationsManager();
        Notification[] notifications = notificationManager.getNotificationsOfType(Notification.class, project);
        assertEmpty(notifications);

        new DdevNotifierImpl(project).notifyAlreadyLatestVersion();

        this.waitForEventQueue();

        notifications = notificationManager.getNotificationsOfType(Notification.class, project);
        assertSize(1, notifications);
    }

    @Test
    void notifyMissingPlugin() {
        Project project = getProject();

        NotificationsManager notificationManager = NotificationsManager.getNotificationsManager();
        Notification[] notifications = notificationManager.getNotificationsOfType(Notification.class, project);
        assertEmpty(notifications);

        new DdevNotifierImpl(project).notifyMissingPlugin("Some Plugin", "Test Feature");

        this.waitForEventQueue();

        notifications = notificationManager.getNotificationsOfType(Notification.class, project);
        assertSize(1, notifications);
    }

    @Test
    void notifyMissingPlugins() {
        Project project = getProject();

        NotificationsManager notificationManager = NotificationsManager.getNotificationsManager();
        Notification[] notifications = notificationManager.getNotificationsOfType(Notification.class, project);
        assertEmpty(notifications);

        new DdevNotifierImpl(project).notifyMissingPlugins("First Plugin, Second Plugin", "Test Feature");

        this.waitForEventQueue();

        notifications = notificationManager.getNotificationsOfType(Notification.class, project);
        assertSize(1, notifications);
        assertTrue(notifications[0].getContent().contains("First Plugin, Second Plugin"));
    }

    @Test
    void notifyDdevCommandFailedEscapesReason() {
        Project project = getProject();

        NotificationsManager notificationManager = NotificationsManager.getNotificationsManager();
        Notification[] notifications = notificationManager.getNotificationsOfType(Notification.class, project);
        assertEmpty(notifications);

        new DdevNotifierImpl(project).notifyDdevCommandFailed("ddev start", "<failed>");

        this.waitForEventQueue();

        notifications = notificationManager.getNotificationsOfType(Notification.class, project);
        assertSize(1, notifications);
        assertTrue(notifications[0].getContent().contains("&lt;failed&gt;"));
        assertSize(2, notifications[0].getActions());
    }

    @Test
    void notifyDdevCommandFailedSkipsDisposedProject() {
        Project disposedProject = Mockito.mock(Project.class);
        Mockito.when(disposedProject.isDisposed()).thenReturn(true);

        new DdevNotifierImpl(disposedProject).notifyDdevCommandFailed("ddev start", "failed");

        this.waitForEventQueue();

        Mockito.verify(disposedProject).isDisposed();
        Mockito.verifyNoMoreInteractions(disposedProject);
    }

    @Test
    void notifyPhpInterpreterUpdated() {
        Project project = getProject();

        NotificationsManager notificationManager = NotificationsManager.getNotificationsManager();
        Notification[] notifications = notificationManager.getNotificationsOfType(Notification.class, project);
        assertEmpty(notifications);

        new DdevNotifierImpl(project).notifyPhpInterpreterUpdated("php99.9");

        this.waitForEventQueue();

        notifications = notificationManager.getNotificationsOfType(Notification.class, project);
        assertSize(1, notifications);
    }

    @Test
    void notifyUnknownStateEntered() {
        Project project = getProject();

        NotificationsManager notificationManager = NotificationsManager.getNotificationsManager();
        Notification[] notifications = notificationManager.getNotificationsOfType(Notification.class, project);
        assertEmpty(notifications);

        new DdevNotifierImpl(project).notifyUnknownStateEntered();

        this.waitForEventQueue();

        notifications = notificationManager.getNotificationsOfType(Notification.class, project);
        assertSize(1, notifications);
    }

    @Test
    void notifyErrorReportSent() {
        Project project = getProject();

        NotificationsManager notificationManager = NotificationsManager.getNotificationsManager();
        Notification[] notifications = notificationManager.getNotificationsOfType(Notification.class, project);
        assertEmpty(notifications);

        new DdevNotifierImpl(project).notifyErrorReportSent("cc83481fd7b74744afdd7f36ba827f7b");

        this.waitForEventQueue();

        notifications = notificationManager.getNotificationsOfType(Notification.class, project);
        assertSize(1, notifications);
        assertTrue(notifications[0].getContent().contains("cc83481fd7b74744afdd7f36ba827f7b"));
    }

    @Test
    void notifySnapshotListFailed() {
        Project project = getProject();

        NotificationsManager notificationManager = NotificationsManager.getNotificationsManager();
        Notification[] notifications = notificationManager.getNotificationsOfType(Notification.class, project);
        assertEmpty(notifications);

        new DdevNotifierImpl(project).notifySnapshotListFailed();

        this.waitForEventQueue();

        notifications = notificationManager.getNotificationsOfType(Notification.class, project);
        assertSize(1, notifications);
    }

    @Test
    void notifyAndExpireShareUrl() {
        Project project = getProject();
        final BrowserLauncher browserLauncher = Mockito.mock(BrowserLauncher.class);
        ServiceContainerUtil.replaceService(ApplicationManager.getApplication(), BrowserLauncher.class, browserLauncher, getTestRootDisposable());
        NotificationsManager notificationManager = NotificationsManager.getNotificationsManager();
        final DdevNotifierImpl notifier = new DdevNotifierImpl(project);

        notifier.notifyShareUrl("https://demo.ngrok-free.app");
        this.waitForEventQueue();

        Notification[] notifications = notificationManager.getNotificationsOfType(Notification.class, project);
        assertSize(1, notifications);
        assertTrue(notifications[0].getContent().contains("https://demo.ngrok-free.app"));
        assertSize(2, notifications[0].getActions());

        final NotificationAction openAction = (NotificationAction) notifications[0].getActions().get(0);
        openAction.actionPerformed(TestActionEvent.createTestEvent(openAction, SimpleDataContext.getProjectContext(project)), notifications[0]);
        Mockito.verify(browserLauncher).browse(Mockito.eq("https://demo.ngrok-free.app"), Mockito.any(), Mockito.any());

        final NotificationAction copyAction = (NotificationAction) notifications[0].getActions().get(1);
        copyAction.actionPerformed(TestActionEvent.createTestEvent(copyAction, SimpleDataContext.getProjectContext(project)), notifications[0]);
        assertEquals("https://demo.ngrok-free.app", CopyPasteManager.getInstance().getContents(DataFlavor.stringFlavor));

        notifier.expireShareUrl();
        this.waitForEventQueue();
        assertTrue(notifications[0].isExpired());
    }

    private void waitForEventQueue() {
        ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);
    }

    @Override
    @AfterEach
    protected void tearDown() throws Exception {
        NotificationsManager notificationManager = NotificationsManager.getNotificationsManager();
        Notification[] notifications = notificationManager.getNotificationsOfType(Notification.class, getProject());
        for (Notification notification : notifications) {
            notificationManager.expire(notification);
        }

        super.tearDown();
    }
}
