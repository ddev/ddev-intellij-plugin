package de.php_perfect.intellij.ddev.state;

import com.intellij.execution.wsl.WSLDistribution;
import com.intellij.execution.wsl.WslPath;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.SystemInfo;
import com.intellij.util.messages.MessageBus;
import de.php_perfect.intellij.ddev.DescriptionChangedListener;
import de.php_perfect.intellij.ddev.StateChangedListener;
import de.php_perfect.intellij.ddev.StateInitializedListener;
import de.php_perfect.intellij.ddev.cmd.*;
import de.php_perfect.intellij.ddev.notification.DdevNotifier;
import de.php_perfect.intellij.ddev.settings.DdevSettingsState;
import de.php_perfect.intellij.ddev.settings.DdevWorkspaceSettings;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

public final class DdevStateManagerImpl implements DdevStateManager {
    private static final @NotNull Logger LOG = Logger.getInstance(DdevStateManagerImpl.class);
    private final @NotNull StateImpl state = new StateImpl();
    private final @NotNull Project project;

    // Concurrency control to prevent multiple status checks from running simultaneously
    private final AtomicBoolean isDescriptionUpdateRunning = new AtomicBoolean(false);
    private final AtomicBoolean isConfigurationUpdateRunning = new AtomicBoolean(false);

    // A failing command is reported once until it succeeds again, since the state watcher retries it every few seconds
    private final AtomicBoolean isVersionFailureReported = new AtomicBoolean(false);
    private final AtomicBoolean isDescriptionFailureReported = new AtomicBoolean(false);
    private final AtomicBoolean isLegacyBinaryPromptShown = new AtomicBoolean(false);

    public DdevStateManagerImpl(@NotNull Project project) {
        this.project = project;
    }

    @Override
    public @NotNull State getState() {
        return state;
    }

    @Override
    public void initialize() {
        this.initialize(false);
    }

    @Override
    public void reinitialize() {
        this.initialize(true);
    }

    public void initialize(boolean reinitialize) {
        if (reinitialize) {
            this.isVersionFailureReported.set(false);
            this.isDescriptionFailureReported.set(false);
            this.isLegacyBinaryPromptShown.set(false);
        }

        this.checkChanged(() -> {
            this.resetState();
            this.checkIsInstalled();
            this.checkVersion();
            this.checkConfiguration();
            this.checkDescription();
        });

        LOG.debug("DDEV state initialised " + this.state);
        MessageBus messageBus = this.project.getMessageBus();
        messageBus.syncPublisher(StateInitializedListener.STATE_INITIALIZED).onStateInitialized(this.state);
    }

    @Override
    public void updateConfiguration() {
        // Prevent concurrent configuration updates
        if (!isConfigurationUpdateRunning.compareAndSet(false, true)) {
            LOG.debug("DDEV configuration update already in progress, skipping");
            return;
        }

        try {
            LOG.debug("Updating DDEV configuration data");
            this.checkChanged(() -> {
                this.checkConfiguration();
                // Only check description if no description update is currently running
                if (!isDescriptionUpdateRunning.get()) {
                    this.checkDescription();
                }
            });
        } finally {
            isConfigurationUpdateRunning.set(false);
        }
    }

    @Override
    public void updateDescription() {
        // Prevent concurrent description updates to avoid multiple 'ddev describe' commands
        if (!isDescriptionUpdateRunning.compareAndSet(false, true)) {
            LOG.debug("DDEV description update already in progress, skipping");
            return;
        }

        try {
            LOG.debug("Updating DDEV description data");
            this.checkChanged(this::checkDescription);
        } finally {
            isDescriptionUpdateRunning.set(false);
        }
    }

    @Override
    public void resetState() {
        this.state.reset();
    }

    private void checkChanged(Runnable runnable) {
        final int oldState = this.state.hashCode();
        final int oldDescription = Objects.hashCode(this.state.getDescription());

        runnable.run();

        if (this.project.isDisposed()) {
            return;
        }

        if (oldState != this.state.hashCode()) {
            LOG.debug("DDEV state changed: " + this.state);
            MessageBus messageBus = this.project.getMessageBus();
            messageBus.syncPublisher(StateChangedListener.DDEV_CHANGED).onDdevChanged(this.state);

            var newDescription = this.state.getDescription();

            if (oldDescription != Objects.hashCode(newDescription)) {
                messageBus.syncPublisher(DescriptionChangedListener.DESCRIPTION_CHANGED).onDescriptionChanged(newDescription);
            }
        }
    }

    private void checkIsInstalled() {
        final DdevWorkspaceSettings workspaceSettings = DdevWorkspaceSettings.getInstance(this.project);
        final DdevSettingsState sharedSettings = DdevSettingsState.getInstance(this.project);
        String ddevBinary = DdevSettingsState.getConfiguredBinary(this.project);
        String pathBinary = null;

        if (!workspaceSettings.legacyBinaryMigrated) {
            final String legacyBinary = workspaceSettings.pendingLegacyBinary.isEmpty()
                    ? sharedSettings.getLegacyDdevBinary().trim() : workspaceSettings.pendingLegacyBinary;
            if (ddevBinary.isEmpty() && !legacyBinary.isEmpty()) {
                pathBinary = BinaryLocator.getInstance().findInPath(this.project);
                final WSLDistribution wslDistribution = resolveWslDistribution(this.project.getBasePath());
                if (!matchesPathBinary(legacyBinary, pathBinary, wslDistribution)
                        && isExistingBinary(legacyBinary, wslDistribution)) {
                    workspaceSettings.pendingLegacyBinary = legacyBinary;
                    if (this.isLegacyBinaryPromptShown.compareAndSet(false, true)) {
                        DdevNotifier.getInstance(this.project).notifyLegacyBinaryIgnored(legacyBinary);
                    }
                } else {
                    workspaceSettings.finishBinaryMigration();
                    sharedSettings.clearLegacyDdevBinary();
                }
            } else {
                workspaceSettings.finishBinaryMigration();
                sharedSettings.clearLegacyDdevBinary();
            }
        }

        // An explicit local override is used strictly; only an empty override resolves from PATH.
        if (ddevBinary.isEmpty()) {
            if (pathBinary == null) {
                pathBinary = BinaryLocator.getInstance().findInPath(this.project);
            }
            ddevBinary = Objects.requireNonNullElse(pathBinary, "");
        }

        this.state.setDdevBinary(ddevBinary);
    }

    static boolean matchesPathBinary(@NotNull String legacyBinary, @Nullable String pathBinary,
                                     @Nullable WSLDistribution wslDistribution) {
        if (pathBinary == null || pathBinary.isBlank()) {
            return false;
        }
        if (legacyBinary.equals(pathBinary)) {
            return true;
        }
        final String legacyHost = resolveHostPath(legacyBinary, wslDistribution);
        final String resolvedHost = resolveHostPath(pathBinary, wslDistribution);
        try {
            final Path legacyPath = normalizeExisting(Path.of(legacyHost));
            final Path resolvedPath = normalizeExisting(Path.of(resolvedHost));
            return legacyPath.equals(resolvedPath);
        } catch (InvalidPathException ignored) {
            return false;
        }
    }

    private static @NotNull Path normalizeExisting(@NotNull Path path) {
        try {
            return path.toRealPath();
        } catch (IOException ignored) {
            return path.toAbsolutePath().normalize();
        }
    }

    static boolean isExistingBinary(@NotNull String binaryPath, @Nullable WSLDistribution wslDistribution) {
        final String hostPath = resolveHostPath(binaryPath, wslDistribution);
        try {
            final Path path = Path.of(hostPath);
            return path.isAbsolute()
                    && !Files.isDirectory(path)
                    && (Files.isRegularFile(path) || Files.isSymbolicLink(path));
        } catch (InvalidPathException ignored) {
            return false;
        }
    }

    private static @NotNull String resolveHostPath(@NotNull String binaryPath,
                                                   @Nullable WSLDistribution wslDistribution) {
        if (wslDistribution != null && binaryPath.startsWith("/")) {
            return wslDistribution.getWindowsPath(binaryPath);
        }
        return binaryPath;
    }

    private static @Nullable WSLDistribution resolveWslDistribution(@Nullable String basePath) {
        if (!SystemInfo.isWindows || basePath == null || basePath.isBlank()) {
            return null;
        }
        return WslPath.getDistributionByWindowsUncPath(basePath);
    }

    private void checkVersion() {
        if (!this.state.isBinaryConfigured()) {
            this.state.setDdevVersion(null);
            this.state.setDescription(null);
            return;
        }

        try {
            this.state.setDdevVersion(Ddev.getInstance().version(Objects.requireNonNull(this.state.getDdevBinary()), this.project));
            this.isVersionFailureReported.set(false);
        } catch (CommandFailedException exception) {
            this.state.setDdevVersion(null);
            this.reportFailure("--version", exception, this.isVersionFailureReported);
        }
    }

    private void checkConfiguration() {
        this.state.setConfigured(DdevConfigLoader.getInstance(this.project).exists());
    }

    private void checkDescription() {
        if (!this.state.isAvailable() || !this.state.isConfigured()) {
            this.state.setDescription(null);
            return;
        }

        try {
            this.state.setDescription(Ddev.getInstance().describe(Objects.requireNonNull(this.state.getDdevBinary()), this.project));
            this.isDescriptionFailureReported.set(false);
        } catch (CommandFailedException exception) {
            this.state.setDescription(null);
            this.reportFailure("describe", exception, this.isDescriptionFailureReported);
        }
    }

    /**
     * Command failures are caused by the local DDEV or Docker setup, so they are shown to the user as a
     * notification instead of being logged as IDE errors.
     */
    private void reportFailure(@NotNull String command, @NotNull CommandFailedException exception, @NotNull AtomicBoolean reported) {
        if (!reported.compareAndSet(false, true)) {
            LOG.debug(exception);
            return;
        }

        LOG.warn(exception);
        final String reason = Objects.requireNonNullElse(exception.getDdevMessage(), exception.getMessage());
        DdevNotifier.getInstance(this.project).notifyDdevCommandFailed(command, reason);
    }
}
