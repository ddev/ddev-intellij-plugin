package de.php_perfect.intellij.ddev.notification;

import com.intellij.notification.Notification;
import com.intellij.notification.NotificationAction;
import com.intellij.notification.NotificationsManager;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.impl.SimpleDataContext;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.project.Project;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.ServiceContainerUtil;
import com.intellij.testFramework.TestActionEvent;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import de.php_perfect.intellij.ddev.settings.DdevWorkspaceSettings;
import de.php_perfect.intellij.ddev.state.DdevStateManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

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
    }

    @Test
    void notifyLegacyBinaryIgnoredEscapesPathAndAppliesOverrideOnAction() {
        Project project = getProject();
        final DdevStateManager stateManager = Mockito.mock(DdevStateManager.class);
        ServiceContainerUtil.replaceService(project, DdevStateManager.class, stateManager, getTestRootDisposable());
        DdevWorkspaceSettings workspaceSettings = DdevWorkspaceSettings.getInstance(project);
        workspaceSettings.ddevBinary = "";
        workspaceSettings.legacyBinaryMigrated = false;
        workspaceSettings.pendingLegacyBinary = "/opt/<custom>/ddev";

        NotificationsManager notificationManager = NotificationsManager.getNotificationsManager();
        Notification[] notifications = notificationManager.getNotificationsOfType(Notification.class, project);
        assertEmpty(notifications);

        new DdevNotifierImpl(project).notifyLegacyBinaryIgnored("/opt/<custom>/ddev");

        this.waitForEventQueue();

        notifications = notificationManager.getNotificationsOfType(Notification.class, project);
        assertSize(1, notifications);
        assertTrue(notifications[0].getContent().contains("/opt/&lt;custom&gt;/ddev"));
        assertSize(3, notifications[0].getActions());

        AnAction useAction = notifications[0].getActions().get(0);
        ((NotificationAction) useAction).actionPerformed(
                TestActionEvent.createTestEvent(useAction, SimpleDataContext.getProjectContext(project)),
                notifications[0]
        );

        Mockito.verify(stateManager, Mockito.timeout(10_000)).reinitialize();
        assertEquals("/opt/<custom>/ddev", workspaceSettings.ddevBinary);
        assertTrue(workspaceSettings.legacyBinaryMigrated);
        assertEquals("", workspaceSettings.pendingLegacyBinary);

        workspaceSettings.ddevBinary = "";
        workspaceSettings.legacyBinaryMigrated = false;
        workspaceSettings.pendingLegacyBinary = "/opt/<custom>/ddev";

        AnAction ignoreAction = notifications[0].getActions().get(1);
        ((NotificationAction) ignoreAction).actionPerformed(
                TestActionEvent.createTestEvent(ignoreAction, SimpleDataContext.getProjectContext(project)),
                notifications[0]
        );
        assertTrue(workspaceSettings.legacyBinaryMigrated);
        assertEquals("", workspaceSettings.pendingLegacyBinary);
        workspaceSettings.legacyBinaryMigrated = false;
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

    @Test
    void staleIgnoreCannotDismissAnotherPendingBinary() {
        final Project project = getProject();
        final var workspace = DdevWorkspaceSettings.getInstance(project);
        workspace.ddevBinary = "";
        workspace.legacyBinaryMigrated = false;
        workspace.pendingLegacyBinary = "/first/ddev";
        try {
            new DdevNotifierImpl(project).notifyLegacyBinaryIgnored("/first/ddev");
            this.waitForEventQueue();
            final var notification = NotificationsManager.getNotificationsManager()
                    .getNotificationsOfType(Notification.class, project)[0];
            workspace.pendingLegacyBinary = "/second/ddev";
            final var action = (NotificationAction) notification.getActions().get(1);
            action.actionPerformed(TestActionEvent.createTestEvent(action, SimpleDataContext.getProjectContext(project)), notification);
            assertEquals("/second/ddev", workspace.pendingLegacyBinary);
            assertFalse(workspace.legacyBinaryMigrated);
        } finally {
            workspace.pendingLegacyBinary = "";
            workspace.legacyBinaryMigrated = false;
        }
    }
}
