package de.php_perfect.intellij.ddev.php;

import com.intellij.openapi.project.Project;
import de.php_perfect.intellij.ddev.cmd.Description;
import de.php_perfect.intellij.ddev.settings.DdevSettingsState;
import de.php_perfect.intellij.ddev.util.FeatureRequiredPlugins;
import de.php_perfect.intellij.ddev.util.PluginChecker;
import org.jetbrains.annotations.NotNull;

public final class ConfigurationProviderImpl implements ConfigurationProvider {

    private final @NotNull Project project;

    public ConfigurationProviderImpl(@NotNull Project project) {
        this.project = project;
    }

    @Override
    public void configure(@NotNull Description description) {
        if (this.project.isDisposed() || !DdevSettingsState.getInstance(this.project).autoConfigurePhpInterpreter) {
            return;
        }

        if (description.getStatus() != Description.Status.RUNNING) {
            return;
        }

        if (description.getName() == null || description.getPhpVersion() == null) {
            return;
        }

        if (PluginChecker.isMissingRequiredPlugins(this.project, FeatureRequiredPlugins.PHP_INTERPRETER, "PHP interpreter auto-registration")) {
            return;
        }

        final DdevInterpreterConfig ddevInterpreterConfig = new DdevInterpreterConfig(description.getName(), "php" + description.getPhpVersion());
        PhpInterpreterProvider.getInstance(this.project).registerInterpreter(ddevInterpreterConfig);
    }
}
