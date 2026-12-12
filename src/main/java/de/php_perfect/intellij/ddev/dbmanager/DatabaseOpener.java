package de.php_perfect.intellij.ddev.dbmanager;

import com.intellij.ide.BrowserUtil;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.popup.JBPopupFactory;
import com.intellij.openapi.wm.ToolWindow;
import com.intellij.openapi.wm.ToolWindowManager;
import de.php_perfect.intellij.ddev.DdevIntegrationBundle;
import de.php_perfect.intellij.ddev.cmd.CommandFailedException;
import de.php_perfect.intellij.ddev.cmd.DatabaseTarget;
import de.php_perfect.intellij.ddev.cmd.Ddev;
import de.php_perfect.intellij.ddev.cmd.DdevRunner;
import de.php_perfect.intellij.ddev.cmd.Description;
import de.php_perfect.intellij.ddev.cmd.Service;
import de.php_perfect.intellij.ddev.notification.DdevNotifier;
import de.php_perfect.intellij.ddev.settings.DdevSettingsState;
import de.php_perfect.intellij.ddev.state.DdevStateManager;
import de.php_perfect.intellij.ddev.util.DdevProjectRoot;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;
import java.util.function.Consumer;

/**
 * Opens a project's database with the configured {@link DatabaseManager}. A {@code null} project
 * name and working directory target the IDE project; otherwise that DDEV project is used.
 */
public final class DatabaseOpener {
    private static final @NotNull String DATABASE_TOOL_WINDOW = "Database";

    private DatabaseOpener() {
    }

    public static void open(@NotNull Project project, @Nullable String projectName, @Nullable String workingDirectory) {
        final DatabaseManager manager = DatabaseManager.fromValue(DdevSettingsState.getInstance(project).databaseManager);

        if (manager == null || !manager.isSupported(workingDirectory != null ? workingDirectory : DdevProjectRoot.of(project))) {
            chooseAndOpen(project, projectName, workingDirectory);
            return;
        }

        open(project, projectName, workingDirectory, manager);
    }

    public static void chooseAndOpen(@NotNull Project project, @Nullable String projectName, @Nullable String workingDirectory) {
        JBPopupFactory.getInstance()
                .createPopupChooserBuilder(DatabaseManager.available(workingDirectory != null ? workingDirectory : DdevProjectRoot.of(project)))
                .setTitle(DdevIntegrationBundle.message("database.open.popupTitle"))
                .setItemChosenCallback(manager -> open(project, projectName, workingDirectory, manager))
                .createPopup()
                .showCenteredInCurrentWindow(project);
    }

    public static void open(@NotNull Project project, @Nullable String projectName, @Nullable String workingDirectory,
                            @NotNull DatabaseManager manager) {
        switch (manager.kind()) {
            case IDE -> openToolWindow(project, manager);
            case HOST_COMMAND -> DdevRunner.getInstance().runHostCommand(project, workingDirectory,
                    Objects.requireNonNull(manager.command()));
            case ADD_ON -> ApplicationManager.getApplication().executeOnPooledThread(
                    () -> openAddOn(project, projectName, workingDirectory, manager, true, BrowserUtil::browse));
        }
    }

    static void openToolWindow(@NotNull Project project, @NotNull DatabaseManager manager) {
        final ToolWindow toolWindow = ToolWindowManager.getInstance(project).getToolWindow(DATABASE_TOOL_WINDOW);

        if (toolWindow == null) {
            DdevNotifier.getInstance(project).notifyMissingPlugin("Database Tools and SQL", manager.label());
            return;
        }

        toolWindow.activate(null);
    }

    static void openAddOn(@NotNull Project project, @Nullable String projectName, @Nullable String workingDirectory,
                          @NotNull DatabaseManager manager, boolean offerInstall, @NotNull Consumer<String> urlOpener) {
        final DatabaseTarget target = DatabaseTarget.capture(project, workingDirectory);
        final Description description = describe(project, projectName);

        if (description == null) {
            return;
        }

        final Service service = description.getServices().get(manager.command());
        final String url = preferredUrl(service);

        if (url != null) {
            urlOpener.accept(url);
            return;
        }

        final String name = description.getName();
        if (!offerInstall || name == null || target == null) {
            return;
        }

        ApplicationManager.getApplication().invokeLater(() -> {
            if (project.isDisposed()) {
                return;
            }
            if (!target.confirm(project, DdevIntegrationBundle.message("database.addOn.install.title", manager.label()),
                    DdevIntegrationBundle.message("database.addOn.install.message", manager.label(), name))) {
                return;
            }

            final DdevRunner runner = DdevRunner.getInstance();
            runner.installAddOn(project, target, Objects.requireNonNull(manager.addOn()),
                    () -> runner.restartDatabaseProject(project, target, () -> ApplicationManager.getApplication().executeOnPooledThread(
                            () -> openAddOn(project, name, workingDirectory, manager, false, urlOpener))));
        });
    }

    static @Nullable String preferredUrl(@Nullable Service service) {
        if (service == null) {
            return null;
        }
        final String httpsUrl = service.getHttpsUrl();
        if (httpsUrl != null && !httpsUrl.isBlank()) {
            return httpsUrl;
        }
        final String httpUrl = service.getHttpUrl();
        if (httpUrl != null && !httpUrl.isBlank()) {
            return httpUrl;
        }
        return null;
    }

    private static @Nullable Description describe(@NotNull Project project, @Nullable String projectName) {
        final String binary = DdevStateManager.getInstance(project).getState().getDdevBinary();

        if (binary == null) {
            return null;
        }

        try {
            return projectName == null
                    ? Ddev.getInstance().describe(binary, project)
                    : Ddev.getInstance().describeProject(binary, project, projectName);
        } catch (CommandFailedException exception) {
            return null;
        }
    }
}
