package de.php_perfect.intellij.ddev.remote;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.ValidationInfo;
import com.intellij.openapi.util.text.StringUtil;
import com.intellij.remote.RemoteSdkAdditionalData;
import com.intellij.remote.ext.CredentialsEditor;
import com.intellij.ui.components.JBTextField;
import com.intellij.util.ui.FormBuilder;
import de.php_perfect.intellij.ddev.DdevIntegrationBundle;
import de.php_perfect.intellij.ddev.cmd.Description;
import de.php_perfect.intellij.ddev.state.DdevStateManager;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.JPanel;
import java.util.function.Consumer;
import java.util.function.Supplier;

public final class DdevCredentialsEditor implements CredentialsEditor<DdevCredentialsHolder> {
    private final @Nullable Project project;
    private final JBTextField projectNameField = new JBTextField();
    private final JBTextField serviceNameField = new JBTextField(DdevCredentialsHolder.DEFAULT_SERVICE);
    private final JPanel panel;

    public DdevCredentialsEditor(@Nullable Project project) {
        this.project = project;
        this.panel = FormBuilder.createFormBuilder()
                .addLabeledComponent(DdevIntegrationBundle.message("remote.credentials.editor.projectName"), this.projectNameField)
                .addLabeledComponent(DdevIntegrationBundle.message("remote.credentials.editor.serviceName"), this.serviceNameField)
                .getPanel();
        this.prefillFromProject();
    }

    private void prefillFromProject() {
        if (this.project == null || this.project.isDisposed()) {
            return;
        }
        final Description description = DdevStateManager.getInstance(this.project).getState().getDescription();
        if (description != null && !StringUtil.isEmpty(description.getName())) {
            this.projectNameField.setText(description.getName());
        }
    }

    @Override
    public @NotNull String getName() {
        return DdevCredentialsType.NAME;
    }

    @Override
    public @NotNull JPanel getMainPanel() {
        return this.panel;
    }

    @Override
    public void onSelected() {
        if (StringUtil.isEmptyOrSpaces(this.projectNameField.getText())) {
            this.prefillFromProject();
        }
    }

    @Override
    public @Nullable ValidationInfo validate() {
        if (StringUtil.isEmptyOrSpaces(this.projectNameField.getText())) {
            return new ValidationInfo(
                    DdevIntegrationBundle.message("remote.credentials.editor.projectName.required"),
                    this.projectNameField
            );
        }
        if (StringUtil.isEmptyOrSpaces(this.serviceNameField.getText())) {
            return new ValidationInfo(
                    DdevIntegrationBundle.message("remote.credentials.editor.serviceName.required"),
                    this.serviceNameField
            );
        }
        return null;
    }

    @Override
    public @Nullable String validateFinal(@NotNull Supplier<? extends RemoteSdkAdditionalData> supplier, @NotNull Consumer<? super String> helpersPathUpdateCallback) {
        final ValidationInfo info = this.validate();
        return info != null ? info.message : null;
    }

    @Override
    public void saveCredentials(@NotNull DdevCredentialsHolder credentials) {
        credentials.setProjectName(this.projectNameField.getText().trim());
        credentials.setServiceName(this.serviceNameField.getText().trim());
    }

    @Override
    public void init(@NotNull DdevCredentialsHolder credentials) {
        this.projectNameField.setText(credentials.getProjectName());
        this.serviceNameField.setText(credentials.getServiceName());
    }
}
