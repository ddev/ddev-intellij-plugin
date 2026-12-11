package de.php_perfect.intellij.ddev.settings;

import com.intellij.openapi.components.PersistentStateComponent;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.components.State;
import com.intellij.openapi.components.Storage;
import com.intellij.openapi.components.StoragePathMacros;
import com.intellij.openapi.project.Project;
import com.intellij.util.xmlb.XmlSerializerUtil;
import org.jetbrains.annotations.NotNull;

/**
 * Project-local settings stored in {@code workspace.xml} (never shared via VCS).
 * Machine-specific and security-sensitive settings such as the DDEV binary override live here.
 */
@State(name = "de.php_perfect.intellij.ddev.settings.DdevWorkspaceSettings", storages = @Storage(StoragePathMacros.WORKSPACE_FILE))
@Service(Service.Level.PROJECT)
public final class DdevWorkspaceSettings implements PersistentStateComponent<DdevWorkspaceSettings> {
    public @NotNull String ddevBinary = "";
    public boolean legacyBinaryMigrated = false;
    // Inactive until the user explicitly accepts the migration prompt.
    public @NotNull String pendingLegacyBinary = "";

    public void finishBinaryMigration() {
        this.pendingLegacyBinary = "";
        this.legacyBinaryMigrated = true;
    }

    public static @NotNull DdevWorkspaceSettings getInstance(@NotNull Project project) {
        return project.getService(DdevWorkspaceSettings.class);
    }

    @Override
    public @NotNull DdevWorkspaceSettings getState() {
        return this;
    }

    @Override
    public void loadState(@NotNull DdevWorkspaceSettings state) {
        XmlSerializerUtil.copyBean(state, this);
        if (this.pendingLegacyBinary == null || this.legacyBinaryMigrated) {
            this.pendingLegacyBinary = "";
        }
        if (this.ddevBinary == null) {
            this.ddevBinary = "";
        }
    }
}
