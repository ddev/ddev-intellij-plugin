package de.php_perfect.intellij.ddev.run;

import com.intellij.execution.configurations.RunConfigurationOptions;
import com.intellij.openapi.components.StoredProperty;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

public final class DdevCommandRunConfigurationOptions extends RunConfigurationOptions {
    private final StoredProperty<String> command = string("").provideDelegate(this, "command");
    private final StoredProperty<String> arguments = string("").provideDelegate(this, "arguments");
    private final StoredProperty<String> workingDirectory = string("").provideDelegate(this, "workingDirectory");
    private final StoredProperty<String> container = string("").provideDelegate(this, "container");
    private final StoredProperty<Boolean> managed = property(false).provideDelegate(this, "managed");
    private final StoredProperty<String> managedCommand = string("").provideDelegate(this, "managedCommand");

    public @NotNull String getCommand() {
        final String value = this.command.getValue(this);
        return value != null ? value : "";
    }

    public void setCommand(@Nullable String value) {
        this.command.setValue(this, value != null ? value : "");
    }

    public @NotNull String getArguments() {
        final String value = this.arguments.getValue(this);
        return value != null ? value : "";
    }

    public void setArguments(@Nullable String value) {
        this.arguments.setValue(this, value != null ? value : "");
    }

    public @NotNull String getWorkingDirectory() {
        final String value = this.workingDirectory.getValue(this);
        return value != null ? value : "";
    }

    public void setWorkingDirectory(@Nullable String value) {
        this.workingDirectory.setValue(this, value != null ? value : "");
    }

    public @NotNull String getContainer() {
        final String value = this.container.getValue(this);
        return value != null ? value : "";
    }

    public void setContainer(@Nullable String value) {
        this.container.setValue(this, value != null ? value : "");
    }

    public boolean isManaged() {
        return Boolean.TRUE.equals(this.managed.getValue(this));
    }

    public void setManaged(boolean value) {
        this.managed.setValue(this, value);
    }

    public @NotNull String getManagedCommand() {
        final String value = this.managedCommand.getValue(this);
        return value != null ? value : "";
    }

    public void setManagedCommand(@Nullable String value) {
        this.managedCommand.setValue(this, value != null ? value : "");
    }

    @Override
    public boolean equals(Object other) {
        return super.equals(other);
    }

    @Override
    public int hashCode() {
        return super.hashCode();
    }
}
