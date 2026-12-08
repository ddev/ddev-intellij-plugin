package de.php_perfect.intellij.ddev.remote.target;

import com.intellij.execution.target.LanguageRuntimeType;
import com.intellij.execution.target.TargetEnvironmentRequest;
import com.intellij.execution.target.TargetEnvironmentType;
import com.intellij.openapi.components.PersistentStateComponent;
import com.intellij.openapi.options.Configurable;
import com.intellij.openapi.project.Project;
import com.intellij.ui.components.JBTextField;
import com.intellij.util.ui.FormBuilder;
import de.php_perfect.intellij.ddev.DdevIntegrationBundle;
import de.php_perfect.intellij.ddev.icons.DdevIntegrationIcons;
import de.php_perfect.intellij.ddev.remote.DdevCredentialsType;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.Icon;
import javax.swing.JComponent;

public final class DdevTargetEnvironmentType extends TargetEnvironmentType<DdevTargetEnvironmentConfiguration> {
    public static final @NotNull String TYPE_ID = "ddev";

    public DdevTargetEnvironmentType() {
        super(TYPE_ID);
    }

    @Override
    public @NotNull String getDisplayName() {
        return DdevCredentialsType.NAME;
    }

    @Override
    public @NotNull Icon getIcon() {
        return DdevIntegrationIcons.DdevLogoColor;
    }

    @Override
    public @NotNull PersistentStateComponent<?> createSerializer(@NotNull DdevTargetEnvironmentConfiguration config) {
        return config;
    }

    @Override
    public @NotNull DdevTargetEnvironmentConfiguration createDefaultConfig() {
        return new DdevTargetEnvironmentConfiguration();
    }

    @Override
    public @NotNull DdevTargetEnvironmentConfiguration duplicateConfig(@NotNull DdevTargetEnvironmentConfiguration config) {
        return duplicatePersistentComponent(this, config);
    }

    @Override
    public @NotNull TargetEnvironmentRequest createEnvironmentRequest(
            @Nullable Project project,
            @NotNull DdevTargetEnvironmentConfiguration config
    ) {
        return new DdevTargetEnvironmentRequest(project, config);
    }

    @Override
    public @NotNull Configurable createConfigurable(
            @NotNull Project project,
            @NotNull DdevTargetEnvironmentConfiguration config,
            @Nullable LanguageRuntimeType<?> defaultLanguage,
            @Nullable Configurable parentConfigurable
    ) {
        return new DdevTargetConfigurable(config);
    }

    private static final class DdevTargetConfigurable implements Configurable {
        private final @NotNull DdevTargetEnvironmentConfiguration config;
        private JBTextField projectNameField;
        private JBTextField serviceNameField;

        private DdevTargetConfigurable(@NotNull DdevTargetEnvironmentConfiguration config) {
            this.config = config;
        }

        @Override
        public @NotNull String getDisplayName() {
            return DdevCredentialsType.NAME;
        }

        @Override
        public @NotNull JComponent createComponent() {
            this.projectNameField = new JBTextField(this.config.getProjectName());
            this.serviceNameField = new JBTextField(this.config.getServiceName());
            return FormBuilder.createFormBuilder()
                    .addLabeledComponent(DdevIntegrationBundle.message("remote.credentials.editor.projectName"), this.projectNameField)
                    .addLabeledComponent(DdevIntegrationBundle.message("remote.credentials.editor.serviceName"), this.serviceNameField)
                    .getPanel();
        }

        @Override
        public boolean isModified() {
            return this.projectNameField != null && (
                    !this.projectNameField.getText().trim().equals(this.config.getProjectName())
                            || !this.serviceNameField.getText().trim().equals(this.config.getServiceName())
            );
        }

        @Override
        public void apply() {
            if (this.projectNameField != null) {
                this.config.setProjectName(this.projectNameField.getText().trim());
                this.config.setServiceName(this.serviceNameField.getText().trim());
            }
        }

        @Override
        public void reset() {
            if (this.projectNameField != null) {
                this.projectNameField.setText(this.config.getProjectName());
                this.serviceNameField.setText(this.config.getServiceName());
            }
        }
    }
}
