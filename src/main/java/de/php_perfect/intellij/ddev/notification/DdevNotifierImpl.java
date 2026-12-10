package de.php_perfect.intellij.ddev.notification;

import com.intellij.ide.BrowserUtil;
import com.intellij.notification.Notification;
import com.intellij.notification.NotificationAction;
import com.intellij.notification.NotificationGroupManager;
import com.intellij.notification.NotificationType;
import com.intellij.openapi.actionSystem.ActionManager;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.ide.CopyPasteManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.text.StringUtil;
import de.php_perfect.intellij.ddev.DdevIntegrationBundle;
import de.php_perfect.intellij.ddev.actions.*;
import de.php_perfect.intellij.ddev.cmd.DdevRunnerImpl;
import de.php_perfect.intellij.ddev.cmd.ShareProviders;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.awt.datatransfer.StringSelection;
import java.util.concurrent.atomic.AtomicLong;

public final class DdevNotifierImpl implements DdevNotifier {
    public static final String STICKY = "DdevIntegration.Sticky";
    public static final String NON_STICKY = "DdevIntegration.NonSticky";
    private final @NotNull Project project;
    private final @NotNull AtomicLong shareUrlGeneration = new AtomicLong();
    private @Nullable Notification activeShareUrlNotification;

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
    public void notifyDdevDetected(final @NotNull String binary) {
        ApplicationManager.getApplication().invokeLater(() -> NotificationGroupManager.getInstance()
                .getNotificationGroup(NON_STICKY)
                .createNotification(
                        DdevIntegrationBundle.message("notification.ddevDetected.title"),
                        DdevIntegrationBundle.message("notification.ddevDetected.text", binary),
                        NotificationType.INFORMATION
                )
                .addAction(new ChangeSettingsAction())
                .notify(this.project), ModalityState.nonModal());
    }

    @Override
    public void notifyDdevCommandFailed(final @NotNull String command, final @NotNull String reason) {
        ApplicationManager.getApplication().invokeLater(() -> NotificationGroupManager.getInstance()
                .getNotificationGroup(NON_STICKY)
                .createNotification(
                        DdevIntegrationBundle.message("notification.ddevCommandFailed.title"),
                        DdevIntegrationBundle.message("notification.ddevCommandFailed.text", command, StringUtil.escapeXmlEntities(reason)),
                        NotificationType.WARNING
                )
                .addAction(new ReloadPluginAction())
                .addAction(new ChangeSettingsAction())
                .notify(this.project), ModalityState.nonModal());
    }

    @Override
    public void notifyShareUrl(final @NotNull String url) {
        final long generation = this.shareUrlGeneration.incrementAndGet();
        ApplicationManager.getApplication().invokeLater(() -> {
            if (this.project.isDisposed() || this.shareUrlGeneration.get() != generation) {
                return;
            }
            this.expireActiveShareUrlOnEdt();
            final Notification notification = NotificationGroupManager.getInstance()
                    .getNotificationGroup(STICKY)
                    .createNotification(
                            DdevIntegrationBundle.message("notification.ShareUrl.title"),
                            DdevIntegrationBundle.message("notification.ShareUrl.text", url),
                            NotificationType.INFORMATION
                    )
                    .addAction(NotificationAction.createSimple(
                            DdevIntegrationBundle.message("notification.ShareUrl.open"),
                            () -> BrowserUtil.browse(url)))
                    .addAction(NotificationAction.createSimple(
                            DdevIntegrationBundle.message("notification.ShareUrl.copy"),
                            () -> CopyPasteManager.getInstance().setContents(new StringSelection(url))));
            this.activeShareUrlNotification = notification;
            notification.notify(this.project);
        }, ModalityState.nonModal());
    }

    @Override
    public void expireShareUrl() {
        this.shareUrlGeneration.incrementAndGet();
        ApplicationManager.getApplication().invokeLater(this::expireActiveShareUrlOnEdt, ModalityState.nonModal());
    }

    private void expireActiveShareUrlOnEdt() {
        final Notification current = this.activeShareUrlNotification;
        this.activeShareUrlNotification = null;
        if (current != null && !current.isExpired()) {
            current.expire();
        }
    }

    @Override
    public void notifyShareFailed(final @NotNull String errorCode) {
        ApplicationManager.getApplication().invokeLater(() -> {
            if (this.project.isDisposed()) {
                return;
            }
            NotificationGroupManager.getInstance()
                    .getNotificationGroup(STICKY)
                    .createNotification(
                            DdevIntegrationBundle.message("notification.ShareFailed.title"),
                            DdevIntegrationBundle.message("notification.ShareFailed.text", errorCode),
                            NotificationType.WARNING
                    )
                    .addAction(NotificationAction.createSimple(
                            DdevIntegrationBundle.message("notification.ShareFailed.getToken"),
                            () -> BrowserUtil.browse("https://dashboard.ngrok.com/get-started/your-authtoken")))
                    .addAction(NotificationAction.createSimple(
                            DdevIntegrationBundle.message("notification.ShareFailed.docs"),
                            () -> BrowserUtil.browse("https://ddev.readthedocs.io/en/stable/users/topics/sharing/")))
                    .notify(this.project);
        }, ModalityState.nonModal());
    }

    @Override
    public void notifyShareToolMissing(final @NotNull String tool) {
        this.notifyShareToolMissing(tool, null);
    }

    @Override
    public void notifyShareToolMissing(final @NotNull String tool, final @Nullable String workingDirectory) {
        final String installUrl = ShareProviders.installUrl(tool);

        ApplicationManager.getApplication().invokeLater(() -> {
            if (this.project.isDisposed()) {
                return;
            }
            final var notification = NotificationGroupManager.getInstance()
                    .getNotificationGroup(STICKY)
                    .createNotification(
                            DdevIntegrationBundle.message("notification.ShareToolMissing.title", tool),
                            DdevIntegrationBundle.message("notification.ShareToolMissing.text", tool),
                            NotificationType.WARNING
                    );
            if (installUrl != null) {
                notification.addAction(NotificationAction.createSimple(
                        DdevIntegrationBundle.message("notification.ShareToolMissing.instructions"),
                        () -> BrowserUtil.browse(installUrl)));
            }
            if (DdevRunnerImpl.supportsShareProvider(this.project)) {
                notification.addAction(NotificationAction.createSimpleExpiring(
                        DdevIntegrationBundle.message("action.DdevIntegration.Run.ShareWith.MainMenu.text"),
                        () -> ShareProviderChooser.share(this.project, workingDirectory)));
            }
            notification.notify(this.project);
        }, ModalityState.nonModal());
    }
}
