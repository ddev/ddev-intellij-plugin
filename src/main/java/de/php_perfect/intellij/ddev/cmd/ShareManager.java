package de.php_perfect.intellij.ddev.cmd;

import com.intellij.execution.process.ProcessEvent;
import com.intellij.execution.process.ProcessHandler;
import com.intellij.execution.process.ProcessListener;
import com.intellij.execution.process.ProcessOutputType;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Key;
import com.intellij.openapi.util.io.FileUtil;
import de.php_perfect.intellij.ddev.notification.DdevNotifier;
import de.php_perfect.intellij.ddev.util.DdevProjectRoot;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Tracks the running {@code ddev share} process of a project so it can be stopped again
 * and notifies about the public share URL or tunnel errors as soon as output arrives.
 */
@Service(Service.Level.PROJECT)
public final class ShareManager implements Disposable {
    private static final @NotNull Pattern ANSI_ESCAPE_PATTERN = Pattern.compile("\\u001B\\[[;?0-9]*[ -/]*[@-~]");
    private static final @NotNull Pattern TUNNEL_URL_PATTERN = Pattern.compile(
            "Tunnel URL:\\s*(https?://[^\\s]+)");
    private static final @NotNull Pattern FORWARDING_URL_PATTERN = Pattern.compile(
            "Forwarding\\s+(https?://[^\\s]+)\\s+->");
    private static final @NotNull Pattern PROVIDER_URL_PATTERN = Pattern.compile(
            "(?im)^\\h*(?:connected at\\h+)?(https://(?!api\\.trycloudflare\\.com\\b)"
                    + "[a-z0-9-]+(?:\\.[a-z0-9-]+){0,10}(?:\\.ngrok(?:-free)?\\.(?:io|app|dev)|\\.trycloudflare\\.com))\\h*$");
    private static final @NotNull Pattern SHARE_ERROR_PATTERN = Pattern.compile(
            "ERR_NGROK_\\d+");
    // Printed by DDEV's built-in share provider scripts when their tunnel binary is missing.
    private static final @NotNull Pattern MISSING_TOOL_PATTERN = Pattern.compile("Error: ([a-zA-Z0-9._-]+) not found in PATH");
    private static final int MAX_BUFFER_LENGTH = 65_536;

    private final @NotNull Project project;
    private @Nullable ProcessHandler shareProcessHandler;
    private boolean disposed;
    private @Nullable String sharedWorkingDirectory;

    public ShareManager(@NotNull Project project) {
        this.project = project;
    }

    public void setShareProcessHandler(@Nullable ProcessHandler processHandler) {
        this.setShareProcessHandler(processHandler, DdevProjectRoot.of(this.project));
    }

    /**
     * Only one share is tracked per project, so a still running previous share is stopped before
     * the new one takes over.
     */
    public void setShareProcessHandler(@Nullable ProcessHandler processHandler,
                                       @Nullable String workingDirectory) {
        final ProcessHandler previous;
        synchronized (this) {
            if (this.disposed) {
                if (processHandler != null && !processHandler.isProcessTerminated()) {
                    processHandler.destroyProcess();
                }
                return;
            }
            previous = this.shareProcessHandler;
            if (previous == processHandler) {
                return;
            }
            if (previous != null) {
                this.expireShareUrlNotification();
            }
            this.shareProcessHandler = processHandler;
            this.sharedWorkingDirectory = workingDirectory;
        }

        if (previous != null && !previous.isProcessTerminated()) {
            previous.destroyProcess();
        }
        if (processHandler != null) {
            processHandler.addProcessListener(new ShareUrlNotifyingListener(processHandler, workingDirectory));
        }
    }

    public synchronized boolean isSharing() {
        return this.shareProcessHandler != null && !this.shareProcessHandler.isProcessTerminated();
    }

    public synchronized boolean isSharing(@Nullable String workingDirectory) {
        return this.isSharing() && FileUtil.pathsEqual(this.sharedWorkingDirectory, workingDirectory);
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
            this.sharedWorkingDirectory = null;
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
        final String clean = stripAnsi(text);
        for (Pattern pattern : List.of(TUNNEL_URL_PATTERN, FORWARDING_URL_PATTERN, PROVIDER_URL_PATTERN)) {
            final Matcher matcher = pattern.matcher(clean);
            while (matcher.find()) {
                final String candidate = matcher.group(1);
                try {
                    final URI uri = new URI(candidate);
                    if (uri.getHost() != null && uri.getRawUserInfo() == null && uri.getPort() <= 65535
                            && !uri.getRawAuthority().endsWith(":") && !"api.trycloudflare.com".equalsIgnoreCase(uri.getHost())) {
                        return candidate;
                    }
                } catch (URISyntaxException ignored) {
                    // Provider diagnostics may precede the usable URL.
                }
            }
        }
        return null;
    }

    static @Nullable String extractMissingTool(@NotNull CharSequence text) {
        final Matcher matcher = MISSING_TOOL_PATTERN.matcher(stripAnsi(text));
        return matcher.find() ? matcher.group(1) : null;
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

        String finish() {
            final String line = this.pending.toString();
            this.pending.setLength(0);
            this.oversized = false;
            return line;
        }
    }

    private final class ShareUrlNotifyingListener implements ProcessListener {
        private final @NotNull ProcessHandler handler;
        private final @Nullable String workingDirectory;
        private final LineBuffer stdout = new LineBuffer();
        private final LineBuffer stderr = new LineBuffer();
        private boolean notified = false;

        private ShareUrlNotifyingListener(@NotNull ProcessHandler handler, @Nullable String workingDirectory) {
            this.handler = handler;
            this.workingDirectory = workingDirectory;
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
            // ANSI-colored keys share their base stream. IDE status messages belong to neither.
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
            synchronized (this) {
                if (!this.notified && !this.inspectLine(this.stdout.finish())) {
                    this.inspectLine(this.stderr.finish());
                }
            }
            ShareManager.this.stopSharing(this.handler);
        }

        private boolean inspectLine(@NotNull String rawLine) {
            if (rawLine.isBlank() || ShareManager.this.project.isDisposed()) {
                return false;
            }
            synchronized (ShareManager.this) {
                if (!this.isCurrent()) {
                    return true;
                }
                this.notified = this.publish(rawLine);
                return this.notified;
            }
        }

        private boolean publish(@NotNull String rawLine) {
            final String cleanLine = stripAnsi(rawLine);

            final String shareUrl = extractShareUrl(cleanLine);
            if (shareUrl != null) {
                DdevNotifier.getInstance(ShareManager.this.project).notifyShareUrl(shareUrl);
                return true;
            }

            final String missingTool = extractMissingTool(cleanLine);
            if (missingTool != null) {
                DdevNotifier.getInstance(ShareManager.this.project)
                        .notifyShareToolMissing(missingTool, this.workingDirectory);
                return true;
            }

            final Matcher errorMatcher = SHARE_ERROR_PATTERN.matcher(cleanLine);
            if (errorMatcher.find()) {
                DdevNotifier.getInstance(ShareManager.this.project).notifyShareFailed(errorMatcher.group());
                return true;
            }
            return false;
        }
    }
}
