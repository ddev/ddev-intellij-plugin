package de.php_perfect.intellij.ddev.run;

import com.intellij.execution.configurations.ConfigurationFactory;
import com.intellij.execution.configurations.ConfigurationType;
import com.intellij.execution.configurations.RunConfiguration;
import com.intellij.openapi.components.BaseState;
import com.intellij.openapi.project.Project;
import de.php_perfect.intellij.ddev.DdevIntegrationBundle;
import org.jetbrains.annotations.NotNull;

public final class DdevCommandConfigurationFactory extends ConfigurationFactory {
    public DdevCommandConfigurationFactory(@NotNull ConfigurationType type) {
        super(type);
    }

    @Override
    public @NotNull String getId() {
        return DdevCommandConfigurationType.ID;
    }

    @Override
    public @NotNull RunConfiguration createTemplateConfiguration(@NotNull Project project) {
        return new DdevCommandRunConfiguration(
                project,
                this,
                DdevIntegrationBundle.message("runConfiguration.ddevCommand.name")
        );
    }

    @Override
    public @NotNull Class<? extends BaseState> getOptionsClass() {
        return DdevCommandRunConfigurationOptions.class;
    }
}
