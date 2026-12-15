package de.php_perfect.intellij.ddev.cmd;

import com.intellij.execution.process.ProcessEvent;
import com.intellij.execution.process.ProcessHandler;
import com.intellij.execution.process.ProcessListener;
import com.intellij.execution.process.ProcessOutputTypes;
import com.intellij.testFramework.ServiceContainerUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import de.php_perfect.intellij.ddev.notification.DdevNotifier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

final class ShareManagerTest extends BasePlatformTestCase {
    private DdevNotifier notifier;
    private ShareManager manager;

    @Override
    @BeforeEach
    protected void setUp() throws Exception {
        super.setUp();
        this.notifier = Mockito.mock(DdevNotifier.class);
        ServiceContainerUtil.replaceService(getProject(), DdevNotifier.class, this.notifier, getTestRootDisposable());
        this.manager = new ShareManager(getProject());
    }

    @Override
    @AfterEach
    protected void tearDown() throws Exception {
        try {
            this.manager.dispose();
        } finally {
            super.tearDown();
        }
    }

    @Test
    void extractsTunnelUrlAcrossProvidersAndStripsAnsi() {
        Assertions.assertEquals(
                "https://abc123.ngrok-free.app",
                ShareManager.extractShareUrl("\u001B[32mTunnel URL: https://abc123.ngrok-free.app\u001B[0m")
        );
        Assertions.assertEquals(
                "https://my-tunnel.ngrok.io",
                ShareManager.extractShareUrl("Forwarding  https://my-tunnel.ngrok.io -> http://127.0.0.1:49239")
        );
        Assertions.assertEquals(
                "https://calm-river.trycloudflare.com",
                ShareManager.extractShareUrl("  https://calm-river.trycloudflare.com  ")
        );
        Assertions.assertNull(ShareManager.extractShareUrl("https://api.trycloudflare.com"));
        Assertions.assertNull(ShareManager.extractShareUrl("Running ngrok http http://127.0.0.1:49239"));
    }

    @Test
    void notifiesOncePerShareSessionAndExpiresOnStop() {
        final ProcessHandler handler = Mockito.mock(ProcessHandler.class);
        Mockito.when(handler.isProcessTerminated()).thenReturn(false);

        this.manager.setShareProcessHandler(handler);
        Assertions.assertTrue(this.manager.isSharing());

        final ArgumentCaptor<ProcessListener> listenerCaptor = ArgumentCaptor.forClass(ProcessListener.class);
        Mockito.verify(handler).addProcessListener(listenerCaptor.capture());
        final ProcessListener listener = listenerCaptor.getValue();

        listener.onTextAvailable(new ProcessEvent(handler, "Tunnel URL: https://demo."), ProcessOutputTypes.STDOUT);
        listener.onTextAvailable(new ProcessEvent(handler, "ngrok-free.app\n"), ProcessOutputTypes.STDOUT);
        listener.onTextAvailable(new ProcessEvent(handler, "Tunnel URL: https://ignored.ngrok-free.app\n"), ProcessOutputTypes.STDOUT);

        Mockito.verify(this.notifier, Mockito.times(1)).notifyShareUrl("https://demo.ngrok-free.app");

        this.manager.stopSharing();
        Assertions.assertFalse(this.manager.isSharing());
        Mockito.verify(handler).destroyProcess();
        Mockito.verify(this.notifier).expireShareUrl();
    }

    @Test
    void replacingShareStopsPreviousSessionAndIgnoresStaleTermination() {
        final ProcessHandler first = Mockito.mock(ProcessHandler.class);
        final ProcessHandler second = Mockito.mock(ProcessHandler.class);
        Mockito.when(first.isProcessTerminated()).thenReturn(false);
        Mockito.when(second.isProcessTerminated()).thenReturn(false);

        this.manager.setShareProcessHandler(first);
        final ArgumentCaptor<ProcessListener> firstListener = ArgumentCaptor.forClass(ProcessListener.class);
        Mockito.verify(first).addProcessListener(firstListener.capture());

        this.manager.setShareProcessHandler(second);
        Mockito.verify(first).destroyProcess();
        Mockito.verify(this.notifier).expireShareUrl();

        // Stale termination from first handler must not stop second session.
        firstListener.getValue().processTerminated(new ProcessEvent(first, 0));
        Assertions.assertTrue(this.manager.isSharing());
        Mockito.verify(second, Mockito.never()).destroyProcess();
    }

    @Test
    void flushesTrailingLineOnTermination() {
        final ProcessHandler handler = Mockito.mock(ProcessHandler.class);
        Mockito.when(handler.isProcessTerminated()).thenReturn(false);

        this.manager.setShareProcessHandler(handler);
        final ArgumentCaptor<ProcessListener> listenerCaptor = ArgumentCaptor.forClass(ProcessListener.class);
        Mockito.verify(handler).addProcessListener(listenerCaptor.capture());

        listenerCaptor.getValue().onTextAvailable(
                new ProcessEvent(handler, "https://tail-only.trycloudflare.com"), ProcessOutputTypes.STDERR);
        listenerCaptor.getValue().processTerminated(new ProcessEvent(handler, 0));

        Mockito.verify(this.notifier).notifyShareUrl("https://tail-only.trycloudflare.com");
        Assertions.assertFalse(this.manager.isSharing());
    }
}
