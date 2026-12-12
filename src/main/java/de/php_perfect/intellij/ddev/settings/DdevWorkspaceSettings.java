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
 * Security-sensitive settings such as auto-starting DDEV on project open live here so a repository
 * cannot trigger {@code ddev start} hooks automatically.
 */
@State(name = "de.php_perfect.intellij.ddev.settings.DdevWorkspaceSettings", storages = @Storage(StoragePathMacros.WORKSPACE_FILE))
@Service(Service.Level.PROJECT)
public final class DdevWorkspaceSettings implements PersistentStateComponent<DdevWorkspaceSettings> {
    public boolean automaticallyStartProject = false;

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
    }
}
