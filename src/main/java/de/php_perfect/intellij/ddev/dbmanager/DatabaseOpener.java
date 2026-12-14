package de.php_perfect.intellij.ddev.dbmanager;

import com.intellij.ide.BrowserUtil;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.progress.Task;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.MessageDialogBuilder;
import com.intellij.openapi.ui.popup.JBPopupFactory;
import com.intellij.openapi.wm.ToolWindow;
import com.intellij.openapi.wm.ToolWindowManager;
import de.php_perfect.intellij.ddev.DdevIntegrationBundle;
import de.php_perfect.intellij.ddev.cmd.CommandFailedException;
import de.php_perfect.intellij.ddev.cmd.DatabaseInfo;
import de.php_perfect.intellij.ddev.cmd.Ddev;
import de.php_perfect.intellij.ddev.cmd.DdevRunner;
import de.php_perfect.intellij.ddev.cmd.Description;
import de.php_perfect.intellij.ddev.cmd.Service;
import de.php_perfect.intellij.ddev.notification.DdevNotifier;
import de.php_perfect.intellij.ddev.settings.DdevWorkspaceSettings;
import de.php_perfect.intellij.ddev.state.DdevStateManager;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;
import java.util.function.Consumer;

/**
 * Opens the project's database with the configured {@link DatabaseManager} or lets the user pick one.
 */
public final class DatabaseOpener {
    private static final @NotNull String DATABASE_TOOL_WINDOW = "Database";

    private DatabaseOpener() {
    }

    public static void open(@NotNull Project project) {
        final DatabaseManager manager = DatabaseManager.fromValue(DdevWorkspaceSettings.getInstance(project).databaseManager);
        final DatabaseInfo.Type databaseType = currentDatabaseType(project);

        if (manager == null || !manager.isSupported(project.getBasePath(), databaseType)) {
            chooseAndOpen(project);
            return;
        }

        open(project, manager);
    }

    public static void chooseAndOpen(@NotNull Project project) {
        final DatabaseInfo.Type databaseType = currentDatabaseType(project);
        JBPopupFactory.getInstance()
                .createPopupChooserBuilder(DatabaseManager.available(project.getBasePath(), databaseType))
                .setTitle(DdevIntegrationBundle.message("database.open.popupTitle"))
                .setItemChosenCallback(manager -> open(project, manager))
                .createPopup()
                .showCenteredInCurrentWindow(project);
    }

    public static void open(@NotNull Project project, @NotNull DatabaseManager manager) {
        switch (manager.kind()) {
            case IDE -> openToolWindow(project, manager);
            case HOST_COMMAND -> DdevRunner.getInstance().runHostCommand(project, Objects.requireNonNull(manager.command()));
            case ADD_ON -> openAddOnInBackground(project, manager, true, BrowserUtil::browse);
        }
    }

    private static void openAddOnInBackground(@NotNull Project project, @NotNull DatabaseManager manager,
                                              boolean offerInstall, @NotNull Consumer<String> urlOpener) {
        if (project.isDisposed()) {
            return;
        }
        new Task.Backgroundable(project, DdevIntegrationBundle.message("database.open.loading", manager.label()), true) {
            @Override
            public void run(@NotNull ProgressIndicator indicator) {
                openAddOn(project, manager, offerInstall, urlOpener);
            }
        }.queue();
    }

    static void openToolWindow(@NotNull Project project, @NotNull DatabaseManager manager) {
        final ToolWindow toolWindow = ToolWindowManager.getInstance(project).getToolWindow(DATABASE_TOOL_WINDOW);

        if (toolWindow == null) {
            DdevNotifier.getInstance(project).notifyMissingPlugin("Database Tools and SQL", manager.label());
            return;
        }

        toolWindow.activate(null);
    }

    static void openAddOn(@NotNull Project project, @NotNull DatabaseManager manager,
                          boolean offerInstall, @NotNull Consumer<String> urlOpener) {
        if (project.isDisposed()) {
            return;
        }
        final Description description = describe(project);
        if (description == null) {
            notifyOpenFailed(project, manager);
            return;
        }

        final Service service = description.getServices().get(manager.command());
        final String url = service == null ? null : service.getPreferredUrl();
        if (url != null) {
            urlOpener.accept(url);
            return;
        }

        final String name = description.getName();
        if (service != null || !offerInstall || name == null) {
            notifyOpenFailed(project, manager);
            return;
        }

        promptAndInstallAddOn(project, manager, name, urlOpener);
    }

    private static void promptAndInstallAddOn(@NotNull Project project, @NotNull DatabaseManager manager,
                                              @NotNull String projectName, @NotNull Consumer<String> urlOpener) {
        ApplicationManager.getApplication().invokeLater(() -> {
            if (project.isDisposed()) {
                return;
            }
            final String title = DdevIntegrationBundle.message("database.addOn.install.title", manager.label());
            final String message = DdevIntegrationBundle.message("database.addOn.install.message", manager.label(), projectName);
            if (!MessageDialogBuilder.yesNo(title, message).ask(project)) {
                return;
            }

            final DdevRunner runner = DdevRunner.getInstance();
            runner.installAddOn(project, Objects.requireNonNull(manager.addOn()), () -> {
                if (!project.isDisposed()) {
                    runner.restart(project, () -> openAddOnInBackground(project, manager, false, urlOpener));
                }
            });
        }, ModalityState.nonModal());
    }

    private static void notifyOpenFailed(@NotNull Project project, @NotNull DatabaseManager manager) {
        if (!project.isDisposed()) {
            DdevNotifier.getInstance(project).notifyOpenDatabaseFailed(manager.label());
        }
    }

    private static @Nullable DatabaseInfo.Type currentDatabaseType(@NotNull Project project) {
        final Description description = DdevStateManager.getInstance(project).getState().getDescription();
        final DatabaseInfo databaseInfo = description == null ? null : description.getDatabaseInfo();
        return databaseInfo == null ? null : databaseInfo.type();
    }

    private static @Nullable Description describe(@NotNull Project project) {
        if (project.isDisposed()) {
            return null;
        }
        final String binary = DdevStateManager.getInstance(project).getState().getDdevBinary();

        if (binary == null) {
            return null;
        }

        try {
            return Ddev.getInstance().describe(binary, project);
        } catch (CommandFailedException exception) {
            return null;
        }
    }
}
