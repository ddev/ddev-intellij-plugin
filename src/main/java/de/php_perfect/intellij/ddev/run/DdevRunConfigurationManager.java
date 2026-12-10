package de.php_perfect.intellij.ddev.run;

import com.intellij.openapi.project.Project;
import de.php_perfect.intellij.ddev.state.State;
import org.jetbrains.annotations.NotNull;

public interface DdevRunConfigurationManager {
    static @NotNull DdevRunConfigurationManager getInstance(@NotNull Project project) {
        return project.getService(DdevRunConfigurationManager.class);
    }

    void sync(@NotNull State state);
}
