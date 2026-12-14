package de.php_perfect.intellij.ddev.settings;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.options.Configurable;
import com.intellij.openapi.options.ConfigurationException;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.project.Project;
import de.php_perfect.intellij.ddev.DdevIntegrationBundle;
import de.php_perfect.intellij.ddev.cmd.CommandFailedException;
import de.php_perfect.intellij.ddev.cmd.Ddev;
import de.php_perfect.intellij.ddev.state.DdevStateManager;
import de.php_perfect.intellij.ddev.state.State;
import de.php_perfect.intellij.ddev.state.StateWatcher;
import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.NotNull;

import javax.swing.*;

public final class DdevSettingsConfigurable implements Configurable {
    private DdevSettingsComponent ddevSettingsComponent;

    private final @NotNull Project project;

    public DdevSettingsConfigurable(@NotNull Project project) {
        this.project = project;
    }

    @Nls(capitalization = Nls.Capitalization.Title)
    @Override
    public String getDisplayName() {
        return DdevSettingsConfigurable.getName();
    }

    public static String getName() {
        return DdevIntegrationBundle.message("settings.title");
    }

    @Override
    public JComponent getPreferredFocusedComponent() {
        return this.ddevSettingsComponent.getPreferredFocusedComponent();
    }

    @Override
    public JComponent createComponent() {
        this.ddevSettingsComponent = new DdevSettingsComponent(this.project);

        return this.ddevSettingsComponent.getPanel();
    }

    @Override
    public boolean isModified() {
        DdevSettingsState settings = DdevSettingsState.getInstance(this.project);
        DdevWorkspaceSettings workspaceSettings = DdevWorkspaceSettings.getInstance(this.project);
        boolean modified = !this.ddevSettingsComponent.getDdevBinary().trim().equals(workspaceSettings.ddevBinary);
        modified |= this.ddevSettingsComponent.getCheckForUpdatedStatus() != settings.checkForUpdates;
        modified |= this.ddevSettingsComponent.getWatchDdevCheckboxStatus() != settings.watchDdev;
        modified |= this.ddevSettingsComponent.getAutoConfigureDataSource() != settings.autoConfigureDataSource;
        modified |= this.ddevSettingsComponent.getAutoConfigurePhpInterpreter() != settings.autoConfigurePhpInterpreter;
        modified |= this.ddevSettingsComponent.getAutoConfigureNodeJsInterpreter() != settings.autoConfigureNodeJsInterpreter;
        modified |= this.ddevSettingsComponent.getCreateSnapshotOnStop() != settings.createSnapshotOnStop;
        modified |= this.ddevSettingsComponent.getOmitSnapshotOnDelete() != settings.omitSnapshotOnDelete;
        modified |= this.ddevSettingsComponent.getDeleteDdevFolderOnDelete() != settings.deleteDdevFolderOnDelete;
        modified |= !this.ddevSettingsComponent.getDatabaseManager().equals(
                this.ddevSettingsComponent.normalizeDatabaseManager(workspaceSettings.databaseManager));

        return modified;
    }

    @Override
    public void apply() throws ConfigurationException {
        DdevSettingsState settings = DdevSettingsState.getInstance(this.project);
        DdevWorkspaceSettings workspaceSettings = DdevWorkspaceSettings.getInstance(this.project);
        String newBinary = this.ddevSettingsComponent.getDdevBinary().trim();
        boolean binaryChanged = !newBinary.equals(workspaceSettings.ddevBinary);

        if (!newBinary.isEmpty() && binaryChanged) {
            verifyBinary(newBinary);
        }

        workspaceSettings.ddevBinary = newBinary;
        this.ddevSettingsComponent.setDdevBinary(newBinary);
        if (binaryChanged) {
            this.ddevSettingsComponent.setDdevBinaryPlaceholder(
                    DdevIntegrationBundle.message("settings.ddevBinary.placeholder.default"));
        }
        settings.checkForUpdates = this.ddevSettingsComponent.getCheckForUpdatedStatus();
        settings.watchDdev = this.ddevSettingsComponent.getWatchDdevCheckboxStatus();
        settings.autoConfigureDataSource = this.ddevSettingsComponent.getAutoConfigureDataSource();
        settings.autoConfigurePhpInterpreter = this.ddevSettingsComponent.getAutoConfigurePhpInterpreter();
        settings.autoConfigureNodeJsInterpreter = this.ddevSettingsComponent.getAutoConfigureNodeJsInterpreter();
        settings.createSnapshotOnStop = this.ddevSettingsComponent.getCreateSnapshotOnStop();
        settings.omitSnapshotOnDelete = this.ddevSettingsComponent.getOmitSnapshotOnDelete();
        settings.deleteDdevFolderOnDelete = this.ddevSettingsComponent.getDeleteDdevFolderOnDelete();
        final String selectedDatabaseManager = this.ddevSettingsComponent.getDatabaseManager();
        if (!selectedDatabaseManager.equals(
                this.ddevSettingsComponent.normalizeDatabaseManager(workspaceSettings.databaseManager))) {
            workspaceSettings.databaseManager = selectedDatabaseManager;
        }

        StateWatcher.getInstance(this.project).stopWatching();
        ApplicationManager.getApplication().executeOnPooledThread(() -> DdevStateManager.getInstance(this.project).reinitialize());
    }

    private void verifyBinary(String newBinary) throws ConfigurationException {
        try {
            ProgressManager.getInstance().runProcessWithProgressSynchronously(
                    () -> Ddev.getInstance().version(newBinary, project),
                    DdevIntegrationBundle.message("settings.process.verifyBinary.title"),
                    false,
                    this.project
            );
        } catch (CommandFailedException exception) {
            throw new ConfigurationException(
                    DdevIntegrationBundle.message("settings.validation.invalidBinary.message", newBinary),
                    exception,
                    DdevIntegrationBundle.message("settings.validation.invalidBinary.title")
            );
        }
    }

    @Override
    public void reset() {
        DdevSettingsState settings = DdevSettingsState.getInstance(this.project);
        DdevWorkspaceSettings workspaceSettings = DdevWorkspaceSettings.getInstance(this.project);
        this.ddevSettingsComponent.setDdevBinary(workspaceSettings.ddevBinary);
        this.updateBinaryPlaceholder(workspaceSettings);
        this.ddevSettingsComponent.setCheckForUpdatesStatus(settings.checkForUpdates);
        this.ddevSettingsComponent.setWatchDdevCheckboxStatus(settings.watchDdev);
        this.ddevSettingsComponent.setAutoConfigureDataSource(settings.autoConfigureDataSource);
        this.ddevSettingsComponent.setAutoConfigurePhpInterpreter(settings.autoConfigurePhpInterpreter);
        this.ddevSettingsComponent.setAutoConfigureNodeJsInterpreter(settings.autoConfigureNodeJsInterpreter);
        this.ddevSettingsComponent.setCreateSnapshotOnStop(settings.createSnapshotOnStop);
        this.ddevSettingsComponent.setOmitSnapshotOnDelete(settings.omitSnapshotOnDelete);
        this.ddevSettingsComponent.setDeleteDdevFolderOnDelete(settings.deleteDdevFolderOnDelete);
        this.ddevSettingsComponent.setDatabaseManager(workspaceSettings.databaseManager);
    }

    @Override
    public void disposeUIResources() {
        this.ddevSettingsComponent = null;
    }

    private void updateBinaryPlaceholder(@NotNull DdevWorkspaceSettings workspaceSettings) {
        final State state = DdevStateManager.getInstance(this.project).getState();
        final String detected = workspaceSettings.ddevBinary.isEmpty() ? state.getDdevBinary() : null;
        if (detected != null && !detected.isEmpty()) {
            this.ddevSettingsComponent.setDdevBinaryPlaceholder(
                    DdevIntegrationBundle.message("settings.ddevBinary.placeholder.autoDetected", detected));
        } else {
            this.ddevSettingsComponent.setDdevBinaryPlaceholder(
                    DdevIntegrationBundle.message("settings.ddevBinary.placeholder.default"));
        }
    }
}
