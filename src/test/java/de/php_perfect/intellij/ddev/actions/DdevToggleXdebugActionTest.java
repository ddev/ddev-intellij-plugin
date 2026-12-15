package de.php_perfect.intellij.ddev.actions;

import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.DataContext;
import com.intellij.openapi.actionSystem.Toggleable;
import com.intellij.openapi.actionSystem.impl.SimpleDataContext;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.testFramework.ServiceContainerUtil;
import com.intellij.testFramework.TestActionEvent;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import de.php_perfect.intellij.ddev.cmd.DdevRunner;
import de.php_perfect.intellij.ddev.cmd.Description;
import de.php_perfect.intellij.ddev.state.DdevStateManager;
import de.php_perfect.intellij.ddev.state.State;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

final class DdevToggleXdebugActionTest extends BasePlatformTestCase {
    private DdevRunner runner;

    @Override
    @BeforeEach
    protected void setUp() throws Exception {
        super.setUp();
        this.runner = Mockito.mock(DdevRunner.class);
        ServiceContainerUtil.replaceService(ApplicationManager.getApplication(), DdevRunner.class, this.runner, getTestRootDisposable());
    }

    @Override
    @AfterEach
    protected void tearDown() throws Exception {
        super.tearDown();
    }

    @Test
    void reflectsRunningXdebugStateAndToggles() {
        final DdevToggleXdebugAction action = new DdevToggleXdebugAction();
        Assertions.assertEquals(ActionUpdateThread.BGT, action.getActionUpdateThread());

        this.installState(true, true, Description.Status.RUNNING, true);
        final AnActionEvent enabledEvent = TestActionEvent.createTestEvent(action, SimpleDataContext.getProjectContext(getProject()));
        action.update(enabledEvent);
        Assertions.assertTrue(enabledEvent.getPresentation().isEnabled());
        Assertions.assertTrue(Toggleable.isSelected(enabledEvent.getPresentation()));

        action.setSelected(enabledEvent, false);
        Mockito.verify(this.runner).setXdebug(getProject(), false);

        this.installState(true, true, Description.Status.RUNNING, false);
        final AnActionEvent disabledXdebugEvent = TestActionEvent.createTestEvent(action, SimpleDataContext.getProjectContext(getProject()));
        action.update(disabledXdebugEvent);
        Assertions.assertTrue(disabledXdebugEvent.getPresentation().isEnabled());
        Assertions.assertFalse(Toggleable.isSelected(disabledXdebugEvent.getPresentation()));

        action.setSelected(disabledXdebugEvent, true);
        Mockito.verify(this.runner).setXdebug(getProject(), true);
    }

    @Test
    void disabledWhenProjectIsStoppedUnconfiguredOrMissing() {
        final DdevToggleXdebugAction action = new DdevToggleXdebugAction();

        final AnActionEvent noProject = TestActionEvent.createTestEvent(action, DataContext.EMPTY_CONTEXT);
        action.update(noProject);
        Assertions.assertFalse(noProject.getPresentation().isEnabled());
        action.setSelected(noProject, true);
        Mockito.verifyNoInteractions(this.runner);

        this.installState(true, true, Description.Status.STOPPED, true);
        final AnActionEvent stopped = TestActionEvent.createTestEvent(action, SimpleDataContext.getProjectContext(getProject()));
        action.update(stopped);
        Assertions.assertFalse(stopped.getPresentation().isEnabled());
        Assertions.assertFalse(Toggleable.isSelected(stopped.getPresentation()));

        this.installState(true, false, Description.Status.RUNNING, true);
        final AnActionEvent unconfigured = TestActionEvent.createTestEvent(action, SimpleDataContext.getProjectContext(getProject()));
        action.update(unconfigured);
        Assertions.assertFalse(unconfigured.getPresentation().isEnabled());
    }

    private void installState(boolean available, boolean configured, Description.Status status, boolean xdebugEnabled) {
        final State state = Mockito.mock(State.class);
        Mockito.when(state.isAvailable()).thenReturn(available);
        Mockito.when(state.isConfigured()).thenReturn(configured);
        Mockito.when(state.getDescription()).thenReturn(
                Description.builder().name("demo").status(status).xdebugEnabled(xdebugEnabled).build()
        );
        final DdevStateManager manager = Mockito.mock(DdevStateManager.class);
        Mockito.when(manager.getState()).thenReturn(state);
        DdevStateStub.install(getProject(), getTestRootDisposable(), manager);
    }
}
