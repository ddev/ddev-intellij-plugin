package de.php_perfect.intellij.ddev.cmd;

import com.intellij.execution.process.ProcessEvent;
import com.intellij.execution.process.ProcessHandler;
import com.intellij.execution.process.ProcessListener;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Key;
import com.intellij.openapi.util.io.FileUtil;
import de.php_perfect.intellij.ddev.notification.DdevNotifier;
import de.php_perfect.intellij.ddev.util.DdevProjectRoot;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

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
    private static final @NotNull Pattern MISSING_TOOL_PATTERN = Pattern.compile("Error: (\\S+) not found in PATH");
    private static final int MAX_BUFFER_LENGTH = 65_536;

    private final @NotNull Project project;
    private @Nullable ProcessHandler shareProcessHandler;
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
            previous = this.shareProcessHandler;
            this.shareProcessHandler = processHandler;
            this.sharedWorkingDirectory = workingDirectory;
        }

        if (previous != null && previous != processHandler) {
            this.expireShareUrlNotification();
            if (!previous.isProcessTerminated()) {
                previous.destroyProcess();
            }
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
        final ProcessHandler processHandler;
        synchronized (this) {
            processHandler = this.shareProcessHandler;
            this.shareProcessHandler = null;
            this.sharedWorkingDirectory = null;
        }

        if (processHandler != null) {
            this.expireShareUrlNotification();
            if (!processHandler.isProcessTerminated()) {
                processHandler.destroyProcess();
            }
        }
    }

    /**
     * Stops sharing only while {@code processHandler} is still the tracked share, so a finished
     * share never tears down the one that replaced it.
     */
    public void stopSharing(@NotNull ProcessHandler processHandler) {
        final boolean matched;
        synchronized (this) {
            matched = this.shareProcessHandler == processHandler;
            if (matched) {
                this.shareProcessHandler = null;
                this.sharedWorkingDirectory = null;
            }
        }

        if (matched) {
            this.expireShareUrlNotification();
            if (!processHandler.isProcessTerminated()) {
                processHandler.destroyProcess();
            }
        }
    }

    @Override
    public void dispose() {
        this.stopSharing();
    }

    private synchronized boolean isCurrent(@NotNull ProcessHandler handler) {
        return this.shareProcessHandler == handler;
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
            if (matcher.find()) {
                return matcher.group(1);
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

    private final class ShareUrlNotifyingListener implements ProcessListener {
        private final @NotNull ProcessHandler handler;
        private final @Nullable String workingDirectory;
        private final @NotNull StringBuilder pendingLine = new StringBuilder();
        private boolean skippingLongLine;
        private boolean notified = false;

        private ShareUrlNotifyingListener(@NotNull ProcessHandler handler, @Nullable String workingDirectory) {
            this.handler = handler;
            this.workingDirectory = workingDirectory;
        }

        @Override
        public synchronized void onTextAvailable(@NotNull ProcessEvent event, @NotNull Key outputType) {
            if (this.notified || !isCurrent(this.handler)) {
                return;
            }

            final String chunk = event.getText();
            if (chunk == null || chunk.isEmpty()) {
                return;
            }
            // Bound each incomplete line, not the lifetime of a long-running provider.
            for (int i = 0; i < chunk.length(); i++) {
                final char ch = chunk.charAt(i);
                if (ch == '\n' || ch == '\r') {
                    this.skippingLongLine = false;
                    final String line = this.pendingLine.toString();
                    this.pendingLine.setLength(0);
                    if (this.inspectLine(line)) {
                        return;
                    }
                } else if (this.pendingLine.length() >= MAX_BUFFER_LENGTH) {
                    this.pendingLine.setLength(0);
                    this.skippingLongLine = true;
                } else if (!this.skippingLongLine) {
                    this.pendingLine.append(ch);
                }
            }
        }

        @Override
        public void processTerminated(@NotNull ProcessEvent event) {
            synchronized (this) {
                if (!this.notified && !this.pendingLine.isEmpty() && isCurrent(this.handler)) {
                    this.inspectLine(this.pendingLine.toString());
                    this.pendingLine.setLength(0);
                }
            }
            ShareManager.this.stopSharing(this.handler);
        }

        private boolean inspectLine(@NotNull String rawLine) {
            if (rawLine.isBlank() || ShareManager.this.project.isDisposed()) {
                return false;
            }
            final String cleanLine = stripAnsi(rawLine);

            final String shareUrl = extractShareUrl(cleanLine);
            if (shareUrl != null) {
                this.notified = true;
                DdevNotifier.getInstance(ShareManager.this.project).notifyShareUrl(shareUrl);
                return true;
            }

            final String missingTool = extractMissingTool(cleanLine);
            if (missingTool != null) {
                this.notified = true;
                DdevNotifier.getInstance(ShareManager.this.project)
                        .notifyShareToolMissing(missingTool, this.workingDirectory);
                return true;
            }

            final Matcher errorMatcher = SHARE_ERROR_PATTERN.matcher(cleanLine);
            if (errorMatcher.find()) {
                this.notified = true;
                DdevNotifier.getInstance(ShareManager.this.project).notifyShareFailed(errorMatcher.group());
                return true;
            }
            return false;
        }
    }
}
