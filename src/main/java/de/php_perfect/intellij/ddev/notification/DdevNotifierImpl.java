package de.php_perfect.intellij.ddev.notification;

import com.intellij.notification.Notification;
import com.intellij.notification.NotificationAction;
import com.intellij.notification.NotificationGroupManager;
import com.intellij.notification.NotificationType;
import com.intellij.openapi.actionSystem.ActionManager;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.options.ShowSettingsUtil;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.text.StringUtil;
import de.php_perfect.intellij.ddev.DdevIntegrationBundle;
import de.php_perfect.intellij.ddev.actions.*;
import de.php_perfect.intellij.ddev.settings.DdevSettingsConfigurable;
import de.php_perfect.intellij.ddev.settings.DdevSettingsState;
import de.php_perfect.intellij.ddev.settings.DdevWorkspaceSettings;
import de.php_perfect.intellij.ddev.state.DdevStateManager;
import org.jetbrains.annotations.NotNull;

public final class DdevNotifierImpl implements DdevNotifier {
    public static final String STICKY = "DdevIntegration.Sticky";
    public static final String NON_STICKY = "DdevIntegration.NonSticky";
    private final @NotNull Project project;
    private Notification migrationPrompt;

    public DdevNotifierImpl(final @NotNull Project project) {
        this.project = project;
    }

    @Override
    public void notifyInstallDdev() {
        ApplicationManager.getApplication().invokeLater(() -> NotificationGroupManager.getInstance()
                .getNotificationGroup(STICKY)
                .createNotification(
                        DdevIntegrationBundle.message("notification.InstallDdev.title"),
                        DdevIntegrationBundle.message("notification.InstallDdev.text"),
                        NotificationType.INFORMATION
                )
                .addAction(new InstallationInstructionsAction())
                .notify(this.project), ModalityState.nonModal());
    }

    @Override
    public void notifyNewVersionAvailable(final @NotNull String currentVersion, final @NotNull String latestVersion) {
        ApplicationManager.getApplication().invokeLater(() -> NotificationGroupManager.getInstance()
                .getNotificationGroup(NON_STICKY)
                .createNotification(
                        DdevIntegrationBundle.message("notification.NewVersionAvailable.title"),
                        DdevIntegrationBundle.message("notification.NewVersionAvailable.text", currentVersion, latestVersion),
                        NotificationType.INFORMATION
                )
                .addAction(new InstallationInstructionsAction())
                .addAction(new DisableCheckForUpdatesAction())
                .notify(this.project), ModalityState.nonModal());
    }

    @Override
    public void notifyAlreadyLatestVersion() {
        ApplicationManager.getApplication().invokeLater(() -> NotificationGroupManager.getInstance()
                .getNotificationGroup(NON_STICKY)
                .createNotification(
                        DdevIntegrationBundle.message("notification.AlreadyLatestVersion.text"),
                        NotificationType.INFORMATION
                )
                .notify(this.project), ModalityState.nonModal());
    }

    @Override
    public void notifyMissingPlugin(final @NotNull String pluginName, final @NotNull String featureName) {
        ApplicationManager.getApplication().invokeLater(() -> NotificationGroupManager.getInstance()
                .getNotificationGroup(STICKY)
                .createNotification(
                        DdevIntegrationBundle.message("notification.MissingPlugin.title"),
                        DdevIntegrationBundle.message("notification.MissingPlugin.withFeature.text", pluginName, featureName),
                        NotificationType.WARNING
                )
                .addAction(new ManagePluginsAction())
                .notify(this.project), ModalityState.nonModal());
    }

    @Override
    public void notifyMissingPlugins(final @NotNull String pluginNames, final @NotNull String featureName) {
        ApplicationManager.getApplication().invokeLater(() -> NotificationGroupManager.getInstance()
                .getNotificationGroup(STICKY)
                .createNotification(
                        DdevIntegrationBundle.message("notification.MissingPlugins.title"),
                        DdevIntegrationBundle.message("notification.MissingPlugins.withFeature.text", pluginNames, featureName),
                        NotificationType.WARNING
                )
                .addAction(new ManagePluginsAction())
                .notify(this.project), ModalityState.nonModal());
    }

    @Override
    public void notifyPhpInterpreterUpdated(final @NotNull String phpVersion) {
        ApplicationManager.getApplication().invokeLater(() -> NotificationGroupManager.getInstance()
                .getNotificationGroup(NON_STICKY)
                .createNotification(
                        DdevIntegrationBundle.message("notification.InterpreterUpdated.title"),
                        DdevIntegrationBundle.message("notification.InterpreterUpdated.text", phpVersion),
                        NotificationType.INFORMATION
                )
                .notify(this.project), ModalityState.nonModal());
    }

    @Override
    public void notifyUnknownStateEntered() {
        ApplicationManager.getApplication().invokeLater(() -> NotificationGroupManager.getInstance()
                .getNotificationGroup(STICKY)
                .createNotification(
                        DdevIntegrationBundle.message("notification.UnknownStateEntered.title"),
                        DdevIntegrationBundle.message("notification.UnknownStateEntered.text"),
                        NotificationType.WARNING
                )
                .addAction(ActionManager.getInstance().getAction("DdevIntegration.SyncState"))
                .addAction(new ReportIssueAction())
                .notify(this.project), ModalityState.nonModal());
    }

    @Override
    public void notifyErrorReportSent(final @NotNull String reportId) {
        ApplicationManager.getApplication().invokeLater(() -> NotificationGroupManager.getInstance()
                .getNotificationGroup(NON_STICKY)
                .createNotification(
                        DdevIntegrationBundle.message("errorReporting.success.title"),
                        DdevIntegrationBundle.message("errorReporting.success.text", reportId),
                        NotificationType.INFORMATION
                )
                .addAction(new ReportIssueAction())
                .notify(this.project), ModalityState.nonModal());
    }

    @Override
    public void notifyDdevCommandFailed(final @NotNull String command, final @NotNull String reason) {
        ApplicationManager.getApplication().invokeLater(() -> {
            if (this.project.isDisposed()) {
                return;
            }
            NotificationGroupManager.getInstance()
                    .getNotificationGroup(NON_STICKY)
                    .createNotification(
                            DdevIntegrationBundle.message("notification.ddevCommandFailed.title"),
                            DdevIntegrationBundle.message("notification.ddevCommandFailed.text", command, StringUtil.escapeXmlEntities(reason)),
                            NotificationType.WARNING
                    )
                    .addAction(new ReloadPluginAction())
                    .addAction(NotificationAction.createSimpleExpiring(
                            DdevIntegrationBundle.message("notification.ddevCommandFailed.settings"),
                            () -> ShowSettingsUtil.getInstance().showSettingsDialog(this.project, DdevSettingsConfigurable.class)))
                    .notify(this.project);
        }, ModalityState.nonModal());
    }

    private boolean isPending(@NotNull String legacyBinary) {
        if (this.project.isDisposed()) {
            return false;
        }
        final var workspace = DdevWorkspaceSettings.getInstance(this.project);
        return !workspace.legacyBinaryMigrated && workspace.ddevBinary.isBlank()
                && legacyBinary.equals(workspace.pendingLegacyBinary);
    }

    @Override
    public void notifyLegacyBinaryIgnored(final @NotNull String legacyBinary) {
        ApplicationManager.getApplication().invokeLater(() -> {
            if (!this.isPending(legacyBinary)) {
                return;
            }
            if (this.migrationPrompt != null) {
                this.migrationPrompt.expire();
            }
            this.migrationPrompt = NotificationGroupManager.getInstance()
                    .getNotificationGroup(STICKY)
                    .createNotification(
                            DdevIntegrationBundle.message("notification.legacyBinaryIgnored.title"),
                            DdevIntegrationBundle.message("notification.legacyBinaryIgnored.text", StringUtil.escapeXmlEntities(legacyBinary)),
                            NotificationType.INFORMATION
                    )
                    .addAction(NotificationAction.createSimpleExpiring(
                            DdevIntegrationBundle.message("notification.legacyBinaryIgnored.use"),
                            () -> {
                                if (!this.isPending(legacyBinary)) {
                                    return;
                                }
                                DdevSettingsState.setConfiguredBinary(this.project, legacyBinary);
                                ApplicationManager.getApplication().executeOnPooledThread(
                                        () -> {
                                            if (!this.project.isDisposed()) {
                                                DdevStateManager.getInstance(this.project).reinitialize();
                                            }
                                        });
                            }))
                    .addAction(NotificationAction.createSimpleExpiring(
                            DdevIntegrationBundle.message("notification.legacyBinaryIgnored.ignore"),
                            () -> {
                                if (!this.isPending(legacyBinary)) {
                                    return;
                                }
                                DdevWorkspaceSettings.getInstance(this.project).finishBinaryMigration();
                                DdevSettingsState.getInstance(this.project).clearLegacyDdevBinary();
                            }))
                    .addAction(NotificationAction.createSimpleExpiring(
                            DdevIntegrationBundle.message("notification.ddevCommandFailed.settings"),
                            () -> ShowSettingsUtil.getInstance().showSettingsDialog(this.project, DdevSettingsConfigurable.class)));
            this.migrationPrompt.notify(this.project);
        }, ModalityState.nonModal());
    }
}
