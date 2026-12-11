package de.php_perfect.intellij.ddev.cmd;

import com.intellij.execution.process.ProcessEvent;
import com.intellij.execution.process.ProcessHandler;
import com.intellij.execution.process.ProcessListener;
import com.intellij.execution.process.ProcessOutputTypes;
import com.intellij.testFramework.ServiceContainerUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import de.php_perfect.intellij.ddev.notification.DdevNotifier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

final class ShareManagerTest extends BasePlatformTestCase {
    private DdevNotifier notifier;

    @Override
    @BeforeEach
    protected void setUp() throws Exception {
        super.setUp();
        this.notifier = mock(DdevNotifier.class);
        ServiceContainerUtil.replaceService(getProject(), DdevNotifier.class, this.notifier, getTestRootDisposable());
    }

    @Override
    @AfterEach
    protected void tearDown() throws Exception {
        ShareManager.getInstance(getProject()).stopSharing();
        super.tearDown();
    }

    @Test
    void extractsCurrentDdevTunnelOutput() {
        assertThat(ShareManager.extractShareUrl("Starting cloudflared...\nTunnel URL: https://demo.example.net\n"))
                .isEqualTo("https://demo.example.net");
    }

    @Test
    void extractsNgrokAndCloudflareProviderOutput() {
        assertThat(ShareManager.extractShareUrl("Forwarding https://abc.ngrok-free.app -> http://web:80"))
                .isEqualTo("https://abc.ngrok-free.app");
        assertThat(ShareManager.extractShareUrl("connected at https://random-name.trycloudflare.com"))
                .isEqualTo("https://random-name.trycloudflare.com");
    }

    @Test
    void ignoresProviderErrorsUntilTheActualTunnelIsReady() {
        final ProcessHandler handler = mock(ProcessHandler.class);
        ShareManager.getInstance(getProject()).setShareProcessHandler(handler);
        final ProcessListener listener = captureListener(handler);
        listener.onTextAvailable(new ProcessEvent(handler,
                "failed to request quick Tunnel: Post https://api.trycloudflare.com/tunnel: timed out\n"), ProcessOutputTypes.STDERR);
        listener.onTextAvailable(new ProcessEvent(handler, "https://api.trycloudflare.com\n"), ProcessOutputTypes.STDERR);
        verify(this.notifier, never()).notifyShareUrl(anyString());

        listener.onTextAvailable(new ProcessEvent(handler, "Tunnel URL: http://demo.example.test\n"), ProcessOutputTypes.STDOUT);
        verify(this.notifier).notifyShareUrl("http://demo.example.test");
    }

    @Test
    void detectsAMissingTunnelBinary() {
        assertThat(ShareManager.extractMissingTool("Error: cloudflared not found in PATH.\n")).isEqualTo("cloudflared");
        assertThat(ShareManager.extractMissingTool(
                "Error: ngrok not found in PATH. Install from https://ngrok.com/download")).isEqualTo("ngrok");
        assertThat(ShareManager.extractMissingTool("Tunnel URL: https://demo.example.net")).isNull();
    }

    @Test
    void aFinishedShareNeverStopsTheShareThatReplacedIt() {
        final ShareManager shareManager = new ShareManager(getProject());
        final ProcessHandler first = mock(ProcessHandler.class);
        final ProcessHandler second = mock(ProcessHandler.class);

        shareManager.setShareProcessHandler(first, "/project");
        shareManager.setShareProcessHandler(second, "/project");
        verify(first).destroyProcess();

        when(first.isProcessTerminated()).thenReturn(true);
        shareManager.stopSharing(first);
        verify(second, never()).destroyProcess();
        assertThat(shareManager.isSharing("/project")).isTrue();
        assertThat(shareManager.isSharing("/other")).isFalse();

        shareManager.stopSharing(second);
        verify(second).destroyProcess();
        assertThat(shareManager.isSharing()).isFalse();
    }

    @Test
    void notifiesOnceForShareUrlMissingToolAndNgrokError() {
        final ShareManager shareManager = ShareManager.getInstance(getProject());

        final ProcessHandler urlHandler = mock(ProcessHandler.class);
        shareManager.setShareProcessHandler(urlHandler);
        final ProcessListener urlListener = captureListener(urlHandler);
        urlListener.onTextAvailable(new ProcessEvent(urlHandler, "Tunnel URL: https://demo.example.net\n"), ProcessOutputTypes.STDOUT);
        urlListener.onTextAvailable(new ProcessEvent(urlHandler, "Tunnel URL: https://second.example.net\n"), ProcessOutputTypes.STDOUT);
        verify(this.notifier, times(1)).notifyShareUrl("https://demo.example.net");

        final ProcessHandler missingToolHandler = mock(ProcessHandler.class);
        shareManager.setShareProcessHandler(missingToolHandler, "/project");
        captureListener(missingToolHandler).onTextAvailable(
                new ProcessEvent(missingToolHandler, "Error: cloudflared not found in PATH\n"), ProcessOutputTypes.STDERR);
        verify(this.notifier).notifyShareToolMissing("cloudflared", "/project");

        final ProcessHandler errorHandler = mock(ProcessHandler.class);
        shareManager.setShareProcessHandler(errorHandler);
        captureListener(errorHandler).onTextAvailable(
                new ProcessEvent(errorHandler, "ERROR: authentication failed: ERR_NGROK_4018\n"), ProcessOutputTypes.STDERR);
        verify(this.notifier).notifyShareFailed("ERR_NGROK_4018");
    }

    @Test
    void expiresShareUrlNotificationOnStopReplacementAndTerminationAndHandlesChunkedAnsiOutput() {
        final ShareManager shareManager = ShareManager.getInstance(getProject());

        final ProcessHandler first = mock(ProcessHandler.class);
        shareManager.setShareProcessHandler(first, "/project");
        final ProcessListener firstListener = captureListener(first);

        // Chunked PTY output with ANSI escape codes does not emit a truncated URL.
        firstListener.onTextAvailable(new ProcessEvent(first, "Tunnel URL: \u001B[32mhttps://abc"), ProcessOutputTypes.STDOUT);
        verify(this.notifier, never()).notifyShareUrl(anyString());
        firstListener.onTextAvailable(new ProcessEvent(first, "def.trycloudflare.com\u001B[0m\n"), ProcessOutputTypes.STDOUT);
        verify(this.notifier).notifyShareUrl("https://abcdef.trycloudflare.com");

        // Process termination expires the sticky notification and clears share state.
        firstListener.processTerminated(new ProcessEvent(first, 0));
        verify(this.notifier).expireShareUrl();
        assertThat(shareManager.isSharing()).isFalse();

        // Superseded handler output is ignored.
        final ProcessHandler second = mock(ProcessHandler.class);
        final ProcessHandler third = mock(ProcessHandler.class);
        shareManager.setShareProcessHandler(second, "/project");
        final ProcessListener secondListener = captureListener(second);
        shareManager.setShareProcessHandler(third, "/project");
        secondListener.onTextAvailable(new ProcessEvent(second, "Tunnel URL: https://stale.example.net\n"), ProcessOutputTypes.STDOUT);
        verify(this.notifier, never()).notifyShareUrl("https://stale.example.net");
    }

    private static ProcessListener captureListener(ProcessHandler handler) {
        final ArgumentCaptor<ProcessListener> captor = ArgumentCaptor.forClass(ProcessListener.class);
        verify(handler).addProcessListener(captor.capture());
        return captor.getValue();
    }

    @Test
    void stillDetectsShareEventsAfterVerboseOrOversizedOutput() {
        final ProcessHandler handler = mock(ProcessHandler.class);
        ShareManager.getInstance(getProject()).setShareProcessHandler(handler);
        final ProcessListener listener = captureListener(handler);
        listener.onTextAvailable(new ProcessEvent(handler, "waiting\n".repeat(9000)), ProcessOutputTypes.STDERR);
        listener.onTextAvailable(new ProcessEvent(handler, "x".repeat(70000)), ProcessOutputTypes.STDERR);
        listener.onTextAvailable(new ProcessEvent(handler, "\rTunnel URL: https://ready.test\n"), ProcessOutputTypes.STDOUT);
        verify(this.notifier).notifyShareUrl("https://ready.test");
    }
}
