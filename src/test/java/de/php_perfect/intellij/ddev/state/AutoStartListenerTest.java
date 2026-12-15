package de.php_perfect.intellij.ddev.state;

import com.intellij.ide.impl.TrustedProjects;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.testFramework.ServiceContainerUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import de.php_perfect.intellij.ddev.cmd.DdevRunner;
import de.php_perfect.intellij.ddev.cmd.Description;
import de.php_perfect.intellij.ddev.settings.DdevWorkspaceSettings;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

final class AutoStartListenerTest extends BasePlatformTestCase {
    private DdevRunner runner;
    private MockedStatic<TrustedProjects> trustedProjects;
    private boolean originalAutoStart;

    @Override
    @BeforeEach
    @SuppressWarnings("deprecation")
    protected void setUp() throws Exception {
        super.setUp();
        this.runner = Mockito.mock(DdevRunner.class);
        ServiceContainerUtil.replaceService(ApplicationManager.getApplication(), DdevRunner.class, this.runner, getTestRootDisposable());
        this.trustedProjects = Mockito.mockStatic(TrustedProjects.class);
        this.trustedProjects.when(() -> TrustedProjects.isTrusted(getProject())).thenReturn(true);
        this.originalAutoStart = DdevWorkspaceSettings.getInstance(getProject()).autoStart;
        DdevWorkspaceSettings.getInstance(getProject()).autoStart = true;
    }

    @Override
    @AfterEach
    protected void tearDown() throws Exception {
        try {
            DdevWorkspaceSettings.getInstance(getProject()).autoStart = this.originalAutoStart;
        } finally {
            try {
                if (this.trustedProjects != null) {
                    this.trustedProjects.close();
                }
            } finally {
                super.tearDown();
            }
        }
    }

    @Test
    void doesNothingWhenSettingIsDisabledEvenIfEnabledLater() {
        DdevWorkspaceSettings.getInstance(getProject()).autoStart = false;
        final AutoStartListener listener = new AutoStartListener(getProject());

        listener.onStateInitialized(state(true, true, Description.Status.STOPPED));
        // Enabling auto-start in settings triggers reinitialize(), which should not start DDEV mid-session.
        DdevWorkspaceSettings.getInstance(getProject()).autoStart = true;
        listener.onStateInitialized(state(true, true, Description.Status.STOPPED));

        Mockito.verifyNoInteractions(this.runner);
    }

    @Test
    @SuppressWarnings("deprecation")
    void doesNothingWhenProjectIsNotTrusted() {
        this.trustedProjects.when(() -> TrustedProjects.isTrusted(getProject())).thenReturn(false);

        new AutoStartListener(getProject()).onStateInitialized(state(true, true, Description.Status.STOPPED));

        Mockito.verifyNoInteractions(this.runner);
    }

    @Test
    void startsStoppedProjectOncePerOpen() {
        final AutoStartListener listener = new AutoStartListener(getProject());

        listener.onStateInitialized(state(true, true, Description.Status.STOPPED));
        listener.onStateInitialized(state(true, true, Description.Status.STOPPED));

        Mockito.verify(this.runner, Mockito.times(1)).startInBackground(getProject());
    }

    @Test
    void startsPausedProject() {
        new AutoStartListener(getProject()).onStateInitialized(state(true, true, Description.Status.PAUSED));

        Mockito.verify(this.runner).startInBackground(getProject());
    }

    @Test
    void doesNotStartUnavailableUnconfiguredOrMissingDescriptionProject() {
        new AutoStartListener(getProject()).onStateInitialized(state(false, true, Description.Status.STOPPED));
        new AutoStartListener(getProject()).onStateInitialized(state(true, false, Description.Status.STOPPED));
        new AutoStartListener(getProject()).onStateInitialized(state(true, true, null));

        Mockito.verifyNoInteractions(this.runner);
    }

    @Test
    void doesNotStartRunningProjectOrLaterReinitialization() {
        final AutoStartListener listener = new AutoStartListener(getProject());

        listener.onStateInitialized(state(true, true, Description.Status.RUNNING));
        // Even if stopped later, re-initialization should not auto-start again in the same session.
        listener.onStateInitialized(state(true, true, Description.Status.STOPPED));

        Mockito.verifyNoInteractions(this.runner);
    }

    private static State state(boolean available, boolean configured, @Nullable Description.Status status) {
        final State state = Mockito.mock(State.class);
        Mockito.when(state.isAvailable()).thenReturn(available);
        Mockito.when(state.isConfigured()).thenReturn(configured);
        Mockito.when(state.getDescription()).thenReturn(
                status == null ? null : Description.builder().name("demo").status(status).build()
        );
        return state;
    }
}
