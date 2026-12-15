package de.php_perfect.intellij.ddev.actions;

import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.ToggleAction;
import com.intellij.openapi.project.DumbAware;
import com.intellij.openapi.project.Project;
import de.php_perfect.intellij.ddev.cmd.DdevRunner;
import de.php_perfect.intellij.ddev.cmd.Description;
import de.php_perfect.intellij.ddev.state.DdevStateManager;
import de.php_perfect.intellij.ddev.state.State;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

public final class DdevToggleXdebugAction extends ToggleAction implements DumbAware {
    @Override
    public void update(@NotNull AnActionEvent e) {
        super.update(e);
        final Description description = runningDescription(e.getProject());
        e.getPresentation().setEnabled(description != null);
    }

    @Override
    public boolean isSelected(@NotNull AnActionEvent e) {
        final Description description = runningDescription(e.getProject());
        return description != null && description.isXdebugEnabled();
    }

    @Override
    public void setSelected(@NotNull AnActionEvent e, boolean state) {
        final Project project = e.getProject();
        if (project != null) {
            DdevRunner.getInstance().setXdebug(project, state);
        }
    }

    @Override
    public @NotNull ActionUpdateThread getActionUpdateThread() {
        return ActionUpdateThread.BGT;
    }

    private static @Nullable Description runningDescription(@Nullable Project project) {
        if (project == null || project.isDisposed()) {
            return null;
        }
        final State state = DdevStateManager.getInstance(project).getState();
        if (!state.isAvailable() || !state.isConfigured()) {
            return null;
        }
        final Description description = state.getDescription();
        if (description == null || description.getStatus() != Description.Status.RUNNING) {
            return null;
        }
        return description;
    }
}
