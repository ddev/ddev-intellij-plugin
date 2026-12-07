package de.php_perfect.intellij.ddev.remote.target;

import com.intellij.execution.ExecutionException;
import com.intellij.execution.Platform;
import com.intellij.execution.target.BaseTargetEnvironmentRequest;
import com.intellij.execution.target.TargetEnvironment;
import com.intellij.execution.target.TargetEnvironmentConfiguration;
import com.intellij.execution.target.TargetEnvironmentRequest;
import com.intellij.execution.target.TargetPlatform;
import com.intellij.execution.target.TargetProgressIndicator;
import com.intellij.openapi.project.Project;
import de.php_perfect.intellij.ddev.remote.DdevContainerExecutor;
import org.jetbrains.annotations.NotNull;

public final class DdevTargetEnvironmentRequest extends BaseTargetEnvironmentRequest {
    private static final @NotNull TargetPlatform UNIX_PLATFORM = new TargetPlatform(Platform.UNIX);

    private final @NotNull Project project;
    private final @NotNull DdevTargetEnvironmentConfiguration configuration;

    public DdevTargetEnvironmentRequest(
            @NotNull Project project,
            @NotNull DdevTargetEnvironmentConfiguration configuration
    ) {
        this.project = project;
        this.configuration = configuration;
        this.setProjectPathOnTarget(configuration.getProjectRootOnTarget());
    }

    @Override
    public @NotNull TargetPlatform getTargetPlatform() {
        return UNIX_PLATFORM;
    }

    @Override
    public @NotNull TargetEnvironmentConfiguration getConfiguration() {
        return this.configuration;
    }

    @Override
    public @NotNull TargetEnvironmentRequest duplicate() {
        final DdevTargetEnvironmentConfiguration copy = new DdevTargetEnvironmentConfiguration(
                this.configuration.getProjectName(),
                this.configuration.getServiceName()
        );
        copy.setProjectRootOnTarget(this.configuration.getProjectRootOnTarget());
        final DdevTargetEnvironmentRequest duplicated = new DdevTargetEnvironmentRequest(this.project, copy);
        duplicated.setProjectPathOnTarget(this.getProjectPathOnTarget());
        return duplicated;
    }

    @Override
    public @NotNull TargetEnvironment prepareEnvironment(@NotNull TargetProgressIndicator progressIndicator) throws ExecutionException {
        DdevContainerExecutor.getInstance(this.project).requireRunningDdevBinary();
        final DdevTargetEnvironment environment = new DdevTargetEnvironment(this, this.project, this.configuration);
        this.environmentPrepared(environment, progressIndicator);
        return environment;
    }
}
