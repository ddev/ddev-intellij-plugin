package de.php_perfect.intellij.ddev.actions;

import com.intellij.execution.process.ProcessHandler;
import com.intellij.openapi.actionSystem.impl.SimpleDataContext;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.testFramework.ServiceContainerUtil;
import com.intellij.testFramework.TestActionEvent;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import de.php_perfect.intellij.ddev.cmd.DdevRunner;
import de.php_perfect.intellij.ddev.cmd.Description;
import de.php_perfect.intellij.ddev.cmd.ShareManager;
import de.php_perfect.intellij.ddev.state.State;
import de.php_perfect.intellij.ddev.version.Version;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import static org.assertj.core.api.Assertions.assertThat;

final class DdevShareActionsTest extends BasePlatformTestCase {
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
        ShareManager.getInstance(getProject()).stopSharing();
        super.tearDown();
    }

    @Test
    void shareAndStopShareToggleBasedOnActiveShare() {
        final DdevShareAction shareAction = new DdevShareAction();
        final DdevShareWithAction shareWithAction = new DdevShareWithAction();
        final DdevShareStopAction stopAction = new DdevShareStopAction();

        final State state = DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.RUNNING).getState();
        Mockito.when(state.getDdevVersion()).thenReturn(new Version("1.24.10"));
        assertThat(shareAction.isActive(getProject())).isTrue();
        assertThat(shareWithAction.isActive(getProject())).isFalse();
        assertThat(stopAction.isActive(getProject())).isFalse();

        Mockito.when(state.getDdevVersion()).thenReturn(new Version("1.25.0"));
        assertThat(shareWithAction.isActive(getProject())).isTrue();

        final ProcessHandler handler = Mockito.mock(ProcessHandler.class);
        ShareManager.getInstance(getProject()).setShareProcessHandler(handler);
        assertThat(shareAction.isActive(getProject())).isFalse();
        assertThat(shareWithAction.isActive(getProject())).isFalse();
        assertThat(stopAction.isActive(getProject())).isTrue();

        shareAction.actionPerformed(TestActionEvent.createTestEvent(shareAction, SimpleDataContext.getProjectContext(getProject())));
        shareWithAction.actionPerformed(TestActionEvent.createTestEvent(shareWithAction, SimpleDataContext.getProjectContext(getProject())));
        Mockito.verifyNoInteractions(this.runner);
        stopAction.actionPerformed(TestActionEvent.createTestEvent(stopAction, SimpleDataContext.getProjectContext(getProject())));
        Mockito.verify(this.runner).stopShare(getProject());
    }

    @Test
    void shareCannotRunAfterTheProjectStops() {
        DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.STOPPED);
        final var action = new DdevShareAction();
        action.actionPerformed(TestActionEvent.createTestEvent(action, SimpleDataContext.getProjectContext(getProject())));
        Mockito.verifyNoInteractions(this.runner);
    }
}
