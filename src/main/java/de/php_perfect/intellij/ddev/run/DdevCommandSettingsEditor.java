package de.php_perfect.intellij.ddev.run;

import com.intellij.openapi.fileChooser.FileChooserDescriptor;
import com.intellij.openapi.options.SettingsEditor;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.TextFieldWithBrowseButton;
import com.intellij.ui.components.JBTextField;
import com.intellij.util.ui.FormBuilder;
import de.php_perfect.intellij.ddev.DdevIntegrationBundle;
import org.jetbrains.annotations.NotNull;

import javax.swing.JComponent;
import javax.swing.JPanel;

public final class DdevCommandSettingsEditor extends SettingsEditor<DdevCommandRunConfiguration> {
    private final @NotNull JPanel panel;
    private final @NotNull JBTextField commandField = new JBTextField();
    private final @NotNull JBTextField argumentsField = new JBTextField();
    private final @NotNull TextFieldWithBrowseButton workingDirectoryField = new TextFieldWithBrowseButton();

    public DdevCommandSettingsEditor(@NotNull Project project) {
        this.workingDirectoryField.addBrowseFolderListener(
                project,
                new FileChooserDescriptor(false, true, false, false, false, false)
                        .withTitle(DdevIntegrationBundle.message("runConfiguration.ddevCommand.workingDirectory.title"))
                        .withDescription("")
        );

        this.panel = FormBuilder.createFormBuilder()
                .addLabeledComponent(DdevIntegrationBundle.message("runConfiguration.ddevCommand.command"), this.commandField)
                .addLabeledComponent(DdevIntegrationBundle.message("runConfiguration.ddevCommand.arguments"), this.argumentsField)
                .addLabeledComponent(DdevIntegrationBundle.message("runConfiguration.ddevCommand.workingDirectory"), this.workingDirectoryField)
                .getPanel();
    }

    @Override
    protected void resetEditorFrom(@NotNull DdevCommandRunConfiguration configuration) {
        this.commandField.setText(configuration.getCommand());
        this.argumentsField.setText(configuration.getArguments());
        this.workingDirectoryField.setText(configuration.getWorkingDirectory());
    }

    @Override
    protected void applyEditorTo(@NotNull DdevCommandRunConfiguration configuration) {
        final String updatedCommand = DdevCustomCommands.trimSpaces(this.commandField.getText());
        if (configuration.isManaged() && !updatedCommand.equals(DdevCustomCommands.trimSpaces(configuration.getCommand()))) {
            // Once the user retargets a managed configuration to a different command, treat it as user-owned.
            configuration.setManaged(false);
        }
        configuration.setCommand(updatedCommand);
        configuration.setArguments(this.argumentsField.getText().trim());
        configuration.setWorkingDirectory(this.workingDirectoryField.getText().trim());
    }

    @Override
    protected @NotNull JComponent createEditor() {
        return this.panel;
    }

    @NotNull JBTextField getCommandField() {
        return this.commandField;
    }

    @NotNull JBTextField getArgumentsField() {
        return this.argumentsField;
    }

    @NotNull TextFieldWithBrowseButton getWorkingDirectoryField() {
        return this.workingDirectoryField;
    }
}
