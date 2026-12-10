package de.php_perfect.intellij.ddev.run;

import com.intellij.execution.configurations.ConfigurationTypeBase;
import com.intellij.execution.configurations.ConfigurationTypeUtil;
import com.intellij.openapi.util.NotNullLazyValue;
import de.php_perfect.intellij.ddev.DdevIntegrationBundle;
import de.php_perfect.intellij.ddev.icons.DdevIntegrationIcons;
import org.jetbrains.annotations.NotNull;

public final class DdevCommandConfigurationType extends ConfigurationTypeBase {
    public static final String ID = "DdevCommandRunConfiguration";

    public DdevCommandConfigurationType() {
        super(
                ID,
                DdevIntegrationBundle.message("runConfiguration.ddevCommand.name"),
                DdevIntegrationBundle.message("runConfiguration.ddevCommand.description"),
                NotNullLazyValue.createValue(() -> DdevIntegrationIcons.DdevLogoColor)
        );
        this.addFactory(new DdevCommandConfigurationFactory(this));
    }

    public static @NotNull DdevCommandConfigurationType getInstance() {
        return ConfigurationTypeUtil.findConfigurationType(DdevCommandConfigurationType.class);
    }
}
