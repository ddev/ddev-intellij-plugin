package de.php_perfect.intellij.ddev.cmd;

import com.intellij.execution.process.ProcessEvent;
import com.intellij.execution.process.ProcessHandler;
import com.intellij.execution.process.ProcessListener;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Key;
import com.intellij.openapi.util.io.FileUtil;
import de.php_perfect.intellij.ddev.notification.DdevNotifier;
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
public final class ShareManager {
    private static final @NotNull Pattern TUNNEL_URL_PATTERN = Pattern.compile(
            "Tunnel URL:\\s*(https://[^\\s]+)");
    private static final @NotNull Pattern FORWARDING_URL_PATTERN = Pattern.compile(
            "Forwarding\\s+(https://[^\\s]+)\\s+->");
    private static final @NotNull Pattern PROVIDER_URL_PATTERN = Pattern.compile(
            "https://[A-Za-z0-9-]+(?:\\.[A-Za-z0-9-]+){0,10}(?:\\.ngrok(?:-free)?\\.(?:io|app|dev)|\\.trycloudflare\\.com)");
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
        this.setShareProcessHandler(processHandler, this.project.getBasePath());
    }

    /**
     * Only one share is tracked per project, so a still running previous share is stopped before
     * the new one takes over.
     */
    public synchronized void setShareProcessHandler(@Nullable ProcessHandler processHandler,
                                                    @Nullable String workingDirectory) {
        final ProcessHandler previous = this.shareProcessHandler;
        this.shareProcessHandler = processHandler;
        this.sharedWorkingDirectory = workingDirectory;

        if (previous != null && previous != processHandler && !previous.isProcessTerminated()) {
            previous.destroyProcess();
        }
        if (processHandler != null) {
            processHandler.addProcessListener(new ShareUrlNotifyingListener());
        }
    }

    public synchronized boolean isSharing() {
        return this.shareProcessHandler != null && !this.shareProcessHandler.isProcessTerminated();
    }

    public synchronized boolean isSharing(@Nullable String workingDirectory) {
        return this.isSharing() && FileUtil.pathsEqual(this.sharedWorkingDirectory, workingDirectory);
    }

    public synchronized void stopSharing() {
        final ProcessHandler processHandler = this.shareProcessHandler;

        if (processHandler != null && !processHandler.isProcessTerminated()) {
            processHandler.destroyProcess();
        }

        this.shareProcessHandler = null;
        this.sharedWorkingDirectory = null;
    }

    /**
     * Stops sharing only while {@code processHandler} is still the tracked share, so a finished
     * share never tears down the one that replaced it.
     */
    public synchronized void stopSharing(@NotNull ProcessHandler processHandler) {
        if (this.shareProcessHandler == processHandler) {
            this.stopSharing();
        }
    }

    static @Nullable String extractShareUrl(@NotNull CharSequence text) {
        for (Pattern pattern : List.of(TUNNEL_URL_PATTERN, FORWARDING_URL_PATTERN)) {
            final Matcher matcher = pattern.matcher(text);
            if (matcher.find()) {
                return matcher.group(1);
            }
        }
        final Matcher matcher = PROVIDER_URL_PATTERN.matcher(text);
        return matcher.find() ? matcher.group() : null;
    }

    static @Nullable String extractMissingTool(@NotNull CharSequence text) {
        final Matcher matcher = MISSING_TOOL_PATTERN.matcher(text);
        return matcher.find() ? matcher.group(1) : null;
    }

    public static @NotNull ShareManager getInstance(@NotNull Project project) {
        return project.getService(ShareManager.class);
    }

    private final class ShareUrlNotifyingListener implements ProcessListener {
        private final @NotNull StringBuilder buffer = new StringBuilder();
        private boolean notified = false;

        @Override
        public synchronized void onTextAvailable(@NotNull ProcessEvent event, @NotNull Key outputType) {
            if (this.notified || this.buffer.length() > MAX_BUFFER_LENGTH) {
                return;
            }

            this.buffer.append(event.getText());

            final String shareUrl = extractShareUrl(this.buffer);
            if (shareUrl != null) {
                this.notified = true;
                DdevNotifier.getInstance(ShareManager.this.project).notifyShareUrl(shareUrl);
                return;
            }

            final String missingTool = extractMissingTool(this.buffer);
            if (missingTool != null) {
                this.notified = true;
                DdevNotifier.getInstance(ShareManager.this.project).notifyShareToolMissing(missingTool);
                return;
            }

            final Matcher errorMatcher = SHARE_ERROR_PATTERN.matcher(this.buffer);
            if (errorMatcher.find()) {
                this.notified = true;
                DdevNotifier.getInstance(ShareManager.this.project).notifyShareFailed(errorMatcher.group());
            }
        }
    }
}
