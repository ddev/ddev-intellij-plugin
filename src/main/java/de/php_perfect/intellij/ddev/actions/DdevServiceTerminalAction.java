package de.php_perfect.intellij.ddev.actions;

import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.popup.JBPopupFactory;
import de.php_perfect.intellij.ddev.DdevIntegrationBundle;
import de.php_perfect.intellij.ddev.cmd.Description;
import de.php_perfect.intellij.ddev.state.DdevStateManager;
import de.php_perfect.intellij.ddev.state.State;
import de.php_perfect.intellij.ddev.terminal.DdevTerminalRunner;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.plugins.terminal.TerminalTabState;
import org.jetbrains.plugins.terminal.TerminalToolWindowManager;

import java.util.List;
import java.util.Map;
import java.util.Set;

public final class DdevServiceTerminalAction extends DdevAwareAction {
    // Mailpit and MailHog are synthetic browser-URL entries that run inside the web container rather than separate containers.
    private static final @NotNull Set<String> NON_CONTAINER_SERVICES = Set.of("mailhog", "mailpit");
    @Override
    public void actionPerformed(@NotNull AnActionEvent e) {
        Project project = e.getProject();

        if (project == null) {
            return;
        }

        final var target = DdevTerminalTarget.current(project);
        if (target == null) {
            return;
        }

        final List<String> services = getServiceNames(project);

        if (services.isEmpty()) {
            return;
        }

        JBPopupFactory.getInstance()
                .createPopupChooserBuilder(services)
                .setTitle(DdevIntegrationBundle.message("serviceTerminal.popupTitle"))
                .setNamerForFiltering(serviceName -> serviceName)
                .setFilterAlwaysVisible(true)
                .setItemChosenCallback(serviceName -> openServiceTerminal(project, target, serviceName))
                .createPopup()
                .showCenteredInCurrentWindow(project);
    }

    static void openServiceTerminal(@NotNull Project project, @NotNull DdevTerminalTarget target, @NotNull String serviceName) {
        final java.util.function.BooleanSupplier available = () -> target.equals(DdevTerminalTarget.current(project))
                && getServiceNames(project).contains(serviceName);
        if (!available.getAsBoolean()) {
            return;
        }
        final String tabTitle = "DDEV " + serviceName;

        DdevTerminalRunner runner = DdevTerminalRunner.forSession(project, List.of("ssh", "-s", serviceName), tabTitle, available);
        TerminalTabState tabState = new TerminalTabState();
        tabState.myTabName = tabTitle;

        TerminalToolWindowManager.getInstance(project).createNewSession(runner, tabState);
    }

    @Override
    protected boolean isActive(@NotNull Project project) {
        return DdevTerminalTarget.current(project) != null && !getServiceNames(project).isEmpty();
    }

    static @NotNull List<String> getServiceNames(@NotNull Project project) {
        final State state = DdevStateManager.getInstance(project).getState();

        if (!state.isAvailable() || !state.isConfigured()) {
            return List.of();
        }

        final Description description = state.getDescription();

        if (description == null || description.getStatus() != Description.Status.RUNNING) {
            return List.of();
        }

        return description.getServices().entrySet().stream()
                .filter(entry -> entry.getValue() != null && entry.getValue().isTerminalAvailable())
                .map(Map.Entry::getKey)
                .filter(name -> name != null && !name.isBlank() && !name.startsWith("-") && !NON_CONTAINER_SERVICES.contains(name))
                .sorted()
                .toList();
    }

    @Override
    public @NotNull ActionUpdateThread getActionUpdateThread() {
        return ActionUpdateThread.BGT;
    }
}
