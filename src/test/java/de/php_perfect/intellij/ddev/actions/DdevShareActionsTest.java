package de.php_perfect.intellij.ddev.actions;

import com.intellij.execution.process.ProcessHandler;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.impl.SimpleDataContext;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.ui.popup.IPopupChooserBuilder;
import com.intellij.openapi.ui.popup.JBPopup;
import com.intellij.openapi.ui.popup.JBPopupFactory;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.ServiceContainerUtil;
import com.intellij.testFramework.TestActionEvent;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.util.Consumer;
import de.php_perfect.intellij.ddev.cmd.DdevRunner;
import de.php_perfect.intellij.ddev.cmd.Description;
import de.php_perfect.intellij.ddev.cmd.ShareManager;
import de.php_perfect.intellij.ddev.state.DdevStateManager;
import de.php_perfect.intellij.ddev.state.State;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

final class DdevShareActionsTest extends BasePlatformTestCase {
    private DdevRunner runner;
    private ShareManager shareManager;

    @Override
    @BeforeEach
    protected void setUp() throws Exception {
        super.setUp();
        this.runner = Mockito.mock(DdevRunner.class);
        ServiceContainerUtil.replaceService(ApplicationManager.getApplication(), DdevRunner.class, this.runner, getTestRootDisposable());
        this.shareManager = ShareManager.getInstance(getProject());
        this.shareManager.stopSharing();
        this.installState(true, Description.Status.RUNNING);
    }

    @Override
    @AfterEach
    protected void tearDown() throws Exception {
        try {
            this.shareManager.stopSharing();
        } finally {
            super.tearDown();
        }
    }

    @Test
    void shareAndShareWithDisableWhileSharingAndStopEnables() {
        final DdevShareAction shareAction = new DdevShareAction();
        final DdevShareWithAction shareWithAction = new DdevShareWithAction();
        final DdevShareStopAction stopAction = new DdevShareStopAction();

        Assertions.assertTrue(this.isEnabled(shareAction));
        Assertions.assertTrue(this.isEnabled(shareWithAction));
        Assertions.assertFalse(this.isEnabled(stopAction));

        final ProcessHandler handler = Mockito.mock(ProcessHandler.class);
        Mockito.when(handler.isProcessTerminated()).thenReturn(false);
        this.shareManager.setShareProcessHandler(handler);

        Assertions.assertFalse(this.isEnabled(shareAction));
        Assertions.assertFalse(this.isEnabled(shareWithAction));
        Assertions.assertTrue(this.isEnabled(stopAction));

        stopAction.actionPerformed(TestActionEvent.createTestEvent(stopAction, SimpleDataContext.getProjectContext(getProject())));
        Mockito.verify(this.runner).stopShare(getProject());
    }

    @Test
    void shareWithIsDisabledWhenProjectIsStoppedOrUnavailable() {
        this.installState(true, Description.Status.STOPPED);
        Assertions.assertFalse(this.isEnabled(new DdevShareWithAction()));

        this.installState(false, Description.Status.RUNNING);
        Assertions.assertFalse(this.isEnabled(new DdevShareWithAction()));

        this.installState(true, null);
        Assertions.assertFalse(this.isEnabled(new DdevShareWithAction()));
    }

    @Test
    @SuppressWarnings("unchecked")
    void shareWithShowsProviderChooserAndRunsSelectedProvider() throws InterruptedException {
        final JBPopupFactory popupFactory = Mockito.mock(JBPopupFactory.class);
        final IPopupChooserBuilder<String> builder = Mockito.mock(IPopupChooserBuilder.class);
        final JBPopup popup = Mockito.mock(JBPopup.class);
        final CountDownLatch shown = new CountDownLatch(1);
        final ArgumentCaptor<Consumer<String>> callbackCaptor = ArgumentCaptor.forClass(Consumer.class);

        Mockito.when(popupFactory.createPopupChooserBuilder(Mockito.anyList())).thenReturn((IPopupChooserBuilder) builder);
        Mockito.when(builder.setTitle(Mockito.anyString())).thenReturn(builder);
        Mockito.when(builder.setItemChosenCallback(callbackCaptor.capture())).thenReturn(builder);
        Mockito.when(builder.createPopup()).thenReturn(popup);
        Mockito.doAnswer(invocation -> {
            shown.countDown();
            return null;
        }).when(popup).showCenteredInCurrentWindow(getProject());
        ServiceContainerUtil.replaceService(ApplicationManager.getApplication(), JBPopupFactory.class, popupFactory, getTestRootDisposable());

        final DdevShareWithAction action = new DdevShareWithAction();
        action.actionPerformed(TestActionEvent.createTestEvent(action, SimpleDataContext.getProjectContext(getProject())));

        final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (shown.getCount() > 0 && System.nanoTime() < deadline) {
            ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);
        }
        Assertions.assertEquals(0, shown.getCount());

        callbackCaptor.getValue().consume("cloudflared");
        Mockito.verify(this.runner).share(getProject(), "cloudflared");

        // Callback does nothing if a share is already active.
        final ProcessHandler active = Mockito.mock(ProcessHandler.class);
        Mockito.when(active.isProcessTerminated()).thenReturn(false);
        this.shareManager.setShareProcessHandler(active);
        callbackCaptor.getValue().consume("ngrok");
        Mockito.verify(this.runner, Mockito.never()).share(getProject(), "ngrok");
    }

    private boolean isEnabled(DdevRunAction action) {
        final AnActionEvent event = TestActionEvent.createTestEvent(action, SimpleDataContext.getProjectContext(getProject()));
        action.update(event);
        return event.getPresentation().isEnabled();
    }

    private void installState(boolean available, Description.Status status) {
        final State state = Mockito.mock(State.class);
        Mockito.when(state.isAvailable()).thenReturn(available);
        Mockito.when(state.getDescription()).thenReturn(status == null ? null : Description.builder().name("demo").status(status).build());
        final DdevStateManager manager = Mockito.mock(DdevStateManager.class);
        Mockito.when(manager.getState()).thenReturn(state);
        DdevStateStub.install(getProject(), getTestRootDisposable(), manager);
    }
}
