package de.php_perfect.intellij.ddev.remote.target;

import com.intellij.execution.target.TargetEnvironmentConfiguration;
import com.intellij.openapi.components.PersistentStateComponent;
import com.intellij.util.xmlb.XmlSerializerUtil;
import de.php_perfect.intellij.ddev.remote.DdevCredentialsHolder;
import de.php_perfect.intellij.ddev.remote.DdevPathMappingsProvider;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

public final class DdevTargetEnvironmentConfiguration
        extends TargetEnvironmentConfiguration
        implements PersistentStateComponent<DdevTargetEnvironmentConfiguration.State> {

    public static final class State {
        public @NotNull String projectName = "";
        public @NotNull String serviceName = DdevCredentialsHolder.DEFAULT_SERVICE;
        public @NotNull String projectRootOnTarget = DdevPathMappingsProvider.CONTAINER_PROJECT_ROOT;
    }

    private final @NotNull State state = new State();

    public DdevTargetEnvironmentConfiguration() {
        super(DdevTargetEnvironmentType.TYPE_ID);
    }

    public DdevTargetEnvironmentConfiguration(@NotNull String projectName, @NotNull String serviceName) {
        this();
        this.state.projectName = projectName;
        this.state.serviceName = serviceName.isBlank() ? DdevCredentialsHolder.DEFAULT_SERVICE : serviceName;
    }

    public @NotNull String getProjectName() {
        return this.state.projectName;
    }

    public void setProjectName(@NotNull String projectName) {
        this.state.projectName = projectName;
    }

    public @NotNull String getServiceName() {
        return this.state.serviceName;
    }

    public void setServiceName(@NotNull String serviceName) {
        this.state.serviceName = serviceName.isBlank() ? DdevCredentialsHolder.DEFAULT_SERVICE : serviceName;
    }

    @Override
    public @NotNull String getProjectRootOnTarget() {
        return this.state.projectRootOnTarget;
    }

    @Override
    public void setProjectRootOnTarget(@NotNull String value) {
        this.state.projectRootOnTarget = value.isBlank() ? DdevPathMappingsProvider.CONTAINER_PROJECT_ROOT : value;
    }

    @Override
    public @NotNull State getState() {
        return this.state;
    }

    @Override
    public void loadState(@NotNull State state) {
        XmlSerializerUtil.copyBean(state, this.state);
    }

    @Override
    public boolean equals(@Nullable Object o) {
        if (this == o) return true;
        if (!(o instanceof DdevTargetEnvironmentConfiguration that)) return false;
        return this.state.projectName.equals(that.state.projectName)
                && this.state.serviceName.equals(that.state.serviceName)
                && this.state.projectRootOnTarget.equals(that.state.projectRootOnTarget);
    }

    @Override
    public int hashCode() {
        return java.util.Objects.hash(this.state.projectName, this.state.serviceName, this.state.projectRootOnTarget);
    }
}
