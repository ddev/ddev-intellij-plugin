package de.php_perfect.intellij.ddev.actions;

import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.notification.Notification;
import com.intellij.notification.NotificationAction;
import com.intellij.notification.NotificationsManager;
import com.intellij.openapi.actionSystem.DataContext;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.openapi.actionSystem.impl.SimpleDataContext;
import com.intellij.testFramework.ServiceContainerUtil;
import com.intellij.testFramework.TestActionEvent;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import de.php_perfect.intellij.ddev.cmd.Runner;
import de.php_perfect.intellij.ddev.notification.DdevNotifierImpl;
import de.php_perfect.intellij.ddev.state.State;
import de.php_perfect.intellij.ddev.util.Homebrew;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

final class UpdateDdevActionTest extends BasePlatformTestCase {
    private Runner runner;

    @Override
    @BeforeEach
    protected void setUp() throws Exception {
        super.setUp();
        this.runner = Mockito.mock(Runner.class);
        ServiceContainerUtil.replaceService(getProject(), Runner.class, this.runner, getTestRootDisposable());
    }

    @Override
    @AfterEach
    protected void tearDown() throws Exception {
        super.tearDown();
    }

    @Test
    void runsBrewUpgradeWhenActiveBinaryIsManagedByHomebrew() {
        final UpdateDdevAction action = new UpdateDdevAction();
        final State state = DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, null).getState();
        Mockito.when(state.getDdevBinary()).thenReturn("/opt/homebrew/bin/ddev");

        try (MockedStatic<Homebrew> homebrew = Mockito.mockStatic(Homebrew.class)) {
            homebrew.when(() -> Homebrew.findManagingDdev("/opt/homebrew/bin/ddev")).thenReturn("/opt/homebrew/bin/brew");

            assertThat(UpdateDdevAction.isAvailable(getProject())).isTrue();

            action.actionPerformed(TestActionEvent.createTestEvent(action, DataContext.EMPTY_CONTEXT));
            Mockito.verifyNoInteractions(this.runner);

            action.actionPerformed(TestActionEvent.createTestEvent(action, SimpleDataContext.getProjectContext(getProject())));

            final ArgumentCaptor<GeneralCommandLine> cmd = ArgumentCaptor.forClass(GeneralCommandLine.class);
            final ArgumentCaptor<Runnable> callback = ArgumentCaptor.forClass(Runnable.class);
            Mockito.verify(this.runner).runOnSuccess(cmd.capture(), Mockito.anyString(), callback.capture());
            assertThat(cmd.getValue().getExePath()).isEqualTo("/opt/homebrew/bin/brew");
            assertThat(cmd.getValue().getParametersList().getList()).containsExactly("upgrade", "ddev/ddev/ddev");
            assertThat(callback.getValue()).isNotNull();
        }
    }

    @Test
    void unavailableForCustomOrNonHomebrewBinary() {
        final UpdateDdevAction action = new UpdateDdevAction();
        final State state = DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, null).getState();
        Mockito.when(state.getDdevBinary()).thenReturn("/custom/bin/ddev");

        try (MockedStatic<Homebrew> homebrew = Mockito.mockStatic(Homebrew.class)) {
            homebrew.when(() -> Homebrew.findManagingDdev("/custom/bin/ddev")).thenReturn(null);

            assertThat(UpdateDdevAction.isAvailable(getProject())).isFalse();
            action.actionPerformed(TestActionEvent.createTestEvent(action, SimpleDataContext.getProjectContext(getProject())));
            Mockito.verifyNoInteractions(this.runner);
        }
    }

    @Test
    void unchangedTargetUpgradesAndRefreshesTheProject() {
        final var manager = DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, null);
        final var target = new UpdateDdevAction.UpgradeTarget("/opt/homebrew/bin/ddev", "/opt/homebrew/bin/brew");
        Mockito.when(manager.getState().getDdevBinary()).thenReturn(target.ddevBinary());
        try (MockedStatic<Homebrew> brew = Mockito.mockStatic(Homebrew.class)) {
            brew.when(() -> Homebrew.findManagingDdev(target.ddevBinary())).thenReturn(target.brewBinary());
            target.recheckOnWorker(getProject());
            ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);
        }
        final var callback = ArgumentCaptor.forClass(Runnable.class);
        Mockito.verify(this.runner).runOnSuccess(Mockito.argThat(command -> target.brewBinary().equals(command.getExePath())),
                Mockito.anyString(), callback.capture());
        callback.getValue().run();
        Mockito.verify(manager, Mockito.timeout(5000)).reinitialize();
    }

    @Test
    void changedManagerOrBinaryAtDispatchCancelsTheUpgrade() {
        final State state = DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, null).getState();
        final var target = new UpdateDdevAction.UpgradeTarget("/opt/homebrew/bin/ddev", "/opt/homebrew/bin/brew");
        Mockito.when(state.getDdevBinary()).thenReturn(target.ddevBinary());
        try (MockedStatic<Homebrew> brew = Mockito.mockStatic(Homebrew.class)) {
            brew.when(() -> Homebrew.findManagingDdev(target.ddevBinary())).thenReturn("/usr/local/bin/brew");
            target.recheckOnWorker(getProject());
            ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);
            Mockito.verifyNoInteractions(this.runner);

            // The state changes after the worker check and before the queued UI callback.
            brew.when(() -> Homebrew.findManagingDdev(target.ddevBinary())).thenReturn(target.brewBinary());
            Mockito.when(state.getDdevBinary()).thenReturn(target.ddevBinary(), "/custom/ddev");
            target.recheckOnWorker(getProject());
            ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);
            Mockito.verifyNoInteractions(this.runner);
        }
    }

    @Test
    void notificationChecksTheActiveBinaryAgainOnAWorker() throws Exception {
        var project = getProject();
        State state = DdevStateStub.install(project, getTestRootDisposable(), true, true, null).getState();
        Mockito.when(state.getDdevBinary()).thenReturn("/opt/homebrew/bin/ddev");
        try (MockedStatic<Homebrew> brew = Mockito.mockStatic(Homebrew.class)) {
            brew.when(() -> Homebrew.findManagingDdev("/opt/homebrew/bin/ddev")).thenReturn("/opt/homebrew/bin/brew");
            new DdevNotifierImpl(project)
                    .notifyNewVersionAvailable("1.0.0", "2.0.0");
            ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);
            var items = NotificationsManager.getNotificationsManager().getNotificationsOfType(Notification.class, project);
            assertThat(items).hasSize(1);
            final CountDownLatch checked = new CountDownLatch(1);
            Mockito.when(state.getDdevBinary()).thenAnswer(invocation -> {
                if (!ApplicationManager.getApplication().isDispatchThread()) {
                    checked.countDown();
                }
                return "/custom/ddev";
            });
            var action = (NotificationAction) items[0].getActions().getFirst();
            ApplicationManager.getApplication().invokeAndWait(() -> action.actionPerformed(
                    TestActionEvent.createTestEvent(action, SimpleDataContext.getProjectContext(project)), items[0]));
            assertThat(checked.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(items[0].isExpired()).isTrue();
            Mockito.verifyNoInteractions(this.runner);
        }
    }

    @Test
    void anUnavailableInstallationCannotBeUpgradedByAnOldNotification() {
        final State state = DdevStateStub.install(getProject(), getTestRootDisposable(), false, true, null).getState();
        final var target = new UpdateDdevAction.UpgradeTarget("/opt/homebrew/bin/ddev", "/opt/homebrew/bin/brew");
        Mockito.when(state.getDdevBinary()).thenReturn(target.ddevBinary());
        try (MockedStatic<Homebrew> brew = Mockito.mockStatic(Homebrew.class)) {
            brew.when(() -> Homebrew.findManagingDdev(target.ddevBinary())).thenReturn(target.brewBinary());
            target.recheckOnWorker(getProject());
            ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);
            Mockito.verifyNoInteractions(this.runner);
        }
    }
}
