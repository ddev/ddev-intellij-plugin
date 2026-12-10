package de.php_perfect.intellij.ddev.run;

import com.intellij.openapi.project.Project;
import de.php_perfect.intellij.ddev.StateChangedListener;
import de.php_perfect.intellij.ddev.StateInitializedListener;
import de.php_perfect.intellij.ddev.state.State;
import org.jetbrains.annotations.NotNull;

public final class AutoConfigureRunConfigurationsListener implements StateInitializedListener, StateChangedListener {
    private final @NotNull Project project;

    public AutoConfigureRunConfigurationsListener(@NotNull Project project) {
        this.project = project;
    }

    @Override
    public void onStateInitialized(@NotNull State state) {
        DdevRunConfigurationManager.getInstance(this.project).sync(state);
    }

    @Override
    public void onDdevChanged(@NotNull State state) {
        DdevRunConfigurationManager.getInstance(this.project).sync(state);
    }
}
