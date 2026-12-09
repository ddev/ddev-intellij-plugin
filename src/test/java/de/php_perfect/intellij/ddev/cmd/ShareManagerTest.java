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
        shareManager.setShareProcessHandler(missingToolHandler);
        captureListener(missingToolHandler).onTextAvailable(
                new ProcessEvent(missingToolHandler, "Error: cloudflared not found in PATH\n"), ProcessOutputTypes.STDERR);
        verify(this.notifier).notifyShareToolMissing("cloudflared");

        final ProcessHandler errorHandler = mock(ProcessHandler.class);
        shareManager.setShareProcessHandler(errorHandler);
        captureListener(errorHandler).onTextAvailable(
                new ProcessEvent(errorHandler, "ERROR: authentication failed: ERR_NGROK_4018\n"), ProcessOutputTypes.STDERR);
        verify(this.notifier).notifyShareFailed("ERR_NGROK_4018");
    }

    private static ProcessListener captureListener(ProcessHandler handler) {
        final ArgumentCaptor<ProcessListener> captor = ArgumentCaptor.forClass(ProcessListener.class);
        verify(handler).addProcessListener(captor.capture());
        return captor.getValue();
    }
}
