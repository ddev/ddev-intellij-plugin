package de.php_perfect.intellij.ddev.cmd;

import com.intellij.execution.process.ProcessEvent;
import com.intellij.execution.process.ProcessHandler;
import com.intellij.execution.process.ProcessListener;
import com.intellij.execution.process.ProcessOutputType;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Key;
import de.php_perfect.intellij.ddev.notification.DdevNotifier;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Tracks the running {@code ddev share} process for a project so it can be stopped
 * and notifies when the public tunnel URL appears in its output.
 */
@Service(Service.Level.PROJECT)
public final class ShareManager implements Disposable {
    private static final @NotNull Pattern ANSI_ESCAPE_PATTERN = Pattern.compile("\\u001B\\[[;?0-9]*[ -/]*[@-~]");
    private static final @NotNull Pattern TUNNEL_URL_PATTERN = Pattern.compile("Tunnel URL:\\s*(https?://[^\\s]+)");
    private static final int MAX_BUFFER_LENGTH = 65_536;

    private final @NotNull Project project;
    private @Nullable ProcessHandler shareProcessHandler;
    private boolean disposed;

    public ShareManager(@NotNull Project project) {
        this.project = project;
    }

    /**
     * Only one share is tracked per project; any active share is stopped before replacing it.
     */
    public void setShareProcessHandler(@Nullable ProcessHandler processHandler) {
        final boolean alreadyDisposed;
        final ProcessHandler previous;
        synchronized (this) {
            alreadyDisposed = this.disposed;
            if (alreadyDisposed) {
                previous = null;
            } else {
                previous = this.shareProcessHandler;
                if (previous == processHandler) {
                    return;
                }
                if (previous != null) {
                    this.expireShareUrlNotification();
                }
                this.shareProcessHandler = processHandler;
            }
        }

        if (alreadyDisposed) {
            if (processHandler != null && !processHandler.isProcessTerminated()) {
                processHandler.destroyProcess();
            }
            return;
        }
        if (previous != null && !previous.isProcessTerminated()) {
            previous.destroyProcess();
        }
        if (processHandler != null) {
            processHandler.addProcessListener(new ShareUrlNotifyingListener(processHandler));
        }
    }

    public synchronized boolean isSharing() {
        return this.shareProcessHandler != null && !this.shareProcessHandler.isProcessTerminated();
    }

    public void stopSharing() {
        this.stopSharing(null);
    }

    /** Passing a handler only stops that exact session, even after a replacement. */
    public void stopSharing(@Nullable ProcessHandler expected) {
        final ProcessHandler current;
        synchronized (this) {
            current = this.shareProcessHandler;
            if (current == null || (expected != null && current != expected)) {
                return;
            }
            this.shareProcessHandler = null;
            this.expireShareUrlNotification();
        }
        if (!current.isProcessTerminated()) {
            current.destroyProcess();
        }
    }

    @Override
    public void dispose() {
        synchronized (this) {
            this.disposed = true;
        }
        this.stopSharing();
    }

    private void expireShareUrlNotification() {
        if (!this.project.isDisposed()) {
            DdevNotifier.getInstance(this.project).expireShareUrl();
        }
    }

    static @NotNull String stripAnsi(@NotNull CharSequence text) {
        return ANSI_ESCAPE_PATTERN.matcher(text).replaceAll("");
    }

    static @Nullable String extractShareUrl(@NotNull CharSequence text) {
        final Matcher matcher = TUNNEL_URL_PATTERN.matcher(stripAnsi(text));
        while (matcher.find()) {
            final String candidate = matcher.group(1);
            try {
                final URI uri = new URI(candidate);
                if (uri.getHost() != null && uri.getRawUserInfo() == null
                        && uri.getPort() <= 65535 && !uri.getRawAuthority().endsWith(":")) {
                    return candidate;
                }
            } catch (URISyntaxException ignored) {
                // Continue checking remaining matches.
            }
        }
        return null;
    }

    public static @NotNull ShareManager getInstance(@NotNull Project project) {
        return project.getService(ShareManager.class);
    }

    private static final class LineBuffer {
        private final StringBuilder pending = new StringBuilder();
        private boolean oversized;

        @Nullable String push(char ch) {
            if (ch == '\n' || ch == '\r') {
                return this.finish();
            }
            if (this.pending.length() >= MAX_BUFFER_LENGTH) {
                this.pending.setLength(0);
                this.oversized = true;
            }
            if (!this.oversized) {
                this.pending.append(ch);
            }
            return null;
        }

        private @NotNull String finish() {
            final String line = this.pending.toString();
            this.pending.setLength(0);
            this.oversized = false;
            return line;
        }
    }

    private final class ShareUrlNotifyingListener implements ProcessListener {
        private final @NotNull ProcessHandler handler;
        private final LineBuffer stdout = new LineBuffer();
        private final LineBuffer stderr = new LineBuffer();
        private boolean notified;

        private ShareUrlNotifyingListener(@NotNull ProcessHandler handler) {
            this.handler = handler;
        }

        private boolean isCurrent() {
            synchronized (ShareManager.this) {
                return !ShareManager.this.disposed && ShareManager.this.shareProcessHandler == this.handler;
            }
        }

        @Override
        public synchronized void onTextAvailable(@NotNull ProcessEvent event, @NotNull Key outputType) {
            if (this.notified || !this.isCurrent()) {
                return;
            }
            final String chunk = event.getText();
            if (chunk == null || chunk.isEmpty()) {
                return;
            }
            final LineBuffer buffer;
            if (ProcessOutputType.isStdout(outputType)) {
                buffer = this.stdout;
            } else if (ProcessOutputType.isStderr(outputType)) {
                buffer = this.stderr;
            } else {
                return;
            }
            for (int i = 0; i < chunk.length(); i++) {
                final String line = buffer.push(chunk.charAt(i));
                if (line != null && this.inspectLine(line)) {
                    return;
                }
            }
        }

        @Override
        public void processTerminated(@NotNull ProcessEvent event) {
            ShareManager.this.stopSharing(this.handler);
        }

        private boolean inspectLine(@NotNull String rawLine) {
            if (rawLine.isBlank() || ShareManager.this.project.isDisposed()) {
                return false;
            }
            final String shareUrl = extractShareUrl(rawLine);
            if (shareUrl == null) {
                return false;
            }
            synchronized (ShareManager.this) {
                if (!this.isCurrent()) {
                    return true;
                }
                DdevNotifier.getInstance(ShareManager.this.project).notifyShareUrl(shareUrl);
                this.notified = true;
                return true;
            }
        }
    }
}
