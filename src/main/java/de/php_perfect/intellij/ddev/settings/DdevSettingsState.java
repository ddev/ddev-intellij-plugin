package de.php_perfect.intellij.ddev.settings;

import com.intellij.openapi.components.PersistentStateComponent;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.components.State;
import com.intellij.openapi.components.Storage;
import com.intellij.openapi.project.Project;
import com.intellij.util.xmlb.XmlSerializerUtil;
import com.intellij.util.xmlb.annotations.OptionTag;
import com.intellij.util.xmlb.annotations.Transient;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

@State(name = "de.php_perfect.intellij.ddev.settings.DdevSettingsState", storages = @Storage("DdevIntegration.xml"))
@Service(Service.Level.PROJECT)
public final class DdevSettingsState implements PersistentStateComponent<DdevSettingsState> {
    // Captured only when reading older DdevIntegration.xml files; never written back to shareable XML.
    private @Transient @NotNull String legacyDdevBinary = "";
    public boolean checkForUpdates;
    public boolean watchDdev;
    public boolean autoConfigureDataSource;
    public boolean autoConfigurePhpInterpreter;
    public boolean autoConfigureNodeJsInterpreter;

    public DdevSettingsState() {
        // Set default values for new installations
        this.checkForUpdates = true;
        this.watchDdev = true;
        this.autoConfigureDataSource = true;
        this.autoConfigurePhpInterpreter = true;
        this.autoConfigureNodeJsInterpreter = true;
    }

    @OptionTag("ddevBinary")
    public @NotNull String getDdevBinary() {
        return "";
    }

    public void setDdevBinary(@Nullable String value) {
        this.legacyDdevBinary = value == null ? "" : value.trim();
    }

    @Transient
    public @NotNull String getLegacyDdevBinary() {
        return this.legacyDdevBinary;
    }

    public void clearLegacyDdevBinary() {
        this.legacyDdevBinary = "";
    }

    public static @NotNull String getConfiguredBinary(@NotNull Project project) {
        return DdevWorkspaceSettings.getInstance(project).ddevBinary.trim();
    }

    public static void setConfiguredBinary(@NotNull Project project, @NotNull String binary) {
        final DdevWorkspaceSettings workspace = DdevWorkspaceSettings.getInstance(project);
        workspace.ddevBinary = binary.trim();
        workspace.finishBinaryMigration();
        getInstance(project).clearLegacyDdevBinary();
    }

    public static @NotNull DdevSettingsState getInstance(Project project) {
        return project.getService(DdevSettingsState.class);
    }

    @Override
    public @NotNull DdevSettingsState getState() {
        return this;
    }

    @Override
    public void loadState(@NotNull DdevSettingsState state) {
        XmlSerializerUtil.copyBean(state, this);
        this.legacyDdevBinary = state.legacyDdevBinary;
    }
}
