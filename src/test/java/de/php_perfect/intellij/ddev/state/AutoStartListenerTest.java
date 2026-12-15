package de.php_perfect.intellij.ddev.state;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.testFramework.ServiceContainerUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import de.php_perfect.intellij.ddev.cmd.DdevRunner;
import de.php_perfect.intellij.ddev.cmd.Description;
import de.php_perfect.intellij.ddev.settings.DdevWorkspaceSettings;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

final class AutoStartListenerTest extends BasePlatformTestCase {
    private DdevRunner runner;
    private boolean originalAutoStart;

    @Override
    @BeforeEach
    protected void setUp() throws Exception {
        super.setUp();
        this.runner = Mockito.mock(DdevRunner.class);
        ServiceContainerUtil.replaceService(ApplicationManager.getApplication(), DdevRunner.class, this.runner, getTestRootDisposable());
        this.originalAutoStart = DdevWorkspaceSettings.getInstance(getProject()).autoStart;
        DdevWorkspaceSettings.getInstance(getProject()).autoStart = true;
        getProject().putUserData(AutoStartListener.CHECKED, null);
    }

    @Override
    @AfterEach
    protected void tearDown() throws Exception {
        try {
            DdevWorkspaceSettings.getInstance(getProject()).autoStart = this.originalAutoStart;
            getProject().putUserData(AutoStartListener.CHECKED, null);
        } finally {
            super.tearDown();
        }
    }

    @Test
    void doesNothingWhenSettingIsDisabled() {
        DdevWorkspaceSettings.getInstance(getProject()).autoStart = false;

        new AutoStartListener(getProject(), project -> true).onStateInitialized(state(true, true, Description.Status.STOPPED));

        Mockito.verifyNoInteractions(this.runner);
    }

    @Test
    void doesNothingWhenProjectIsNotTrusted() {
        new AutoStartListener(getProject(), project -> false).onStateInitialized(state(true, true, Description.Status.STOPPED));

        Mockito.verifyNoInteractions(this.runner);
    }

    @Test
    void startsStoppedProjectOncePerOpen() {
        final AutoStartListener listener = new AutoStartListener(getProject(), project -> true);

        listener.onStateInitialized(state(true, true, Description.Status.STOPPED));
        listener.onStateInitialized(state(true, true, Description.Status.STOPPED));

        Mockito.verify(this.runner, Mockito.times(1)).start(getProject());
    }

    @Test
    void startsPausedProject() {
        new AutoStartListener(getProject(), project -> true).onStateInitialized(state(true, true, Description.Status.PAUSED));

        Mockito.verify(this.runner).start(getProject());
    }

    @Test
    void doesNotStartRunningOrUnconfiguredOrUnavailableProject() {
        final AutoStartListener listener = new AutoStartListener(getProject(), project -> true);

        listener.onStateInitialized(state(false, true, Description.Status.STOPPED));
        listener.onStateInitialized(state(true, false, Description.Status.STOPPED));
        listener.onStateInitialized(state(true, true, Description.Status.RUNNING));
        // Even if stopped later, re-initialization should not auto-start again in the same session.
        listener.onStateInitialized(state(true, true, Description.Status.STOPPED));

        Mockito.verifyNoInteractions(this.runner);
    }

    private static State state(boolean available, boolean configured, Description.Status status) {
        final State state = Mockito.mock(State.class);
        Mockito.when(state.isAvailable()).thenReturn(available);
        Mockito.when(state.isConfigured()).thenReturn(configured);
        Mockito.when(state.getDescription()).thenReturn(Description.builder().name("demo").status(status).build());
        return state;
    }
}
