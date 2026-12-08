package de.php_perfect.intellij.ddev.remote;

import org.jetbrains.annotations.NotNull;

import java.util.Objects;

public final class DdevCredentialsHolder {
    public static final @NotNull String DEFAULT_SERVICE = "web";

    private @NotNull String projectName;
    private @NotNull String serviceName;

    public DdevCredentialsHolder() {
        this("", DEFAULT_SERVICE);
    }

    public DdevCredentialsHolder(@NotNull String projectName) {
        this(projectName, DEFAULT_SERVICE);
    }

    public DdevCredentialsHolder(@NotNull String projectName, @NotNull String serviceName) {
        this.projectName = projectName;
        this.serviceName = serviceName.isEmpty() ? DEFAULT_SERVICE : serviceName;
    }

    public @NotNull String getProjectName() {
        return this.projectName;
    }

    public void setProjectName(@NotNull String projectName) {
        this.projectName = projectName;
    }

    public @NotNull String getServiceName() {
        return this.serviceName;
    }

    public void setServiceName(@NotNull String serviceName) {
        this.serviceName = serviceName.isEmpty() ? DEFAULT_SERVICE : serviceName;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        DdevCredentialsHolder that = (DdevCredentialsHolder) o;
        return Objects.equals(this.projectName, that.projectName)
                && Objects.equals(this.serviceName, that.serviceName);
    }

    @Override
    public int hashCode() {
        return Objects.hash(this.projectName, this.serviceName);
    }

    @Override
    public String toString() {
        return "DdevCredentialsHolder{" +
                "projectName='" + this.projectName + '\'' +
                ", serviceName='" + this.serviceName + '\'' +
                '}';
    }
}
