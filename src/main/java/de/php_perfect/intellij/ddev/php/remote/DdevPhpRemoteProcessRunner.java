package de.php_perfect.intellij.ddev.php.remote;

import com.intellij.execution.ExecutionException;
import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.execution.process.ProcessOutput;
import com.intellij.ide.scratch.ScratchFileService;
import com.intellij.ide.scratch.ScratchRootType;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.text.StringUtil;
import com.intellij.util.PathMappingSettings;
import com.jetbrains.php.remote.PhpRemoteProcessRunner;
import com.jetbrains.php.remote.interpreter.PhpRemoteSdkAdditionalData;
import de.php_perfect.intellij.ddev.remote.DdevContainerExecutor;
import de.php_perfect.intellij.ddev.remote.DdevPathMappingsProvider;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.JComponent;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class DdevPhpRemoteProcessRunner extends PhpRemoteProcessRunner {
    private static final @NotNull Logger LOG = Logger.getInstance(DdevPhpRemoteProcessRunner.class);
    private static final @NotNull DdevPhpRemoteProcessRunner INSTANCE = new DdevPhpRemoteProcessRunner();

    private DdevPhpRemoteProcessRunner() {
    }

    public static @NotNull DdevPhpRemoteProcessRunner getInstance() {
        return INSTANCE;
    }

    @Override
    public @NotNull ProcessOutput getProcessOutput(
            @NotNull Project project,
            @NotNull PhpRemoteSdkAdditionalData sdkData,
            @NotNull GeneralCommandLine commandLine,
            @NotNull String title,
            @Nullable JComponent component
    ) throws ExecutionException {
        new DdevPhpSdkHelpersManager(sdkData).update(project, component);

        final DdevContainerExecutor executor = DdevContainerExecutor.getInstance(project);
        final String service = DdevPhpRemoteProcessManager.resolveServiceName(sdkData);
        final String remoteWorkDir = resolveRemoteWorkDir(executor, commandLine);
        final Map<String, String> env = buildEnvironment(commandLine);

        return executor.executeAndCapture(
                service,
                remoteWorkDir,
                env,
                commandLine.getExePath(),
                commandLine.getParametersList().getList()
        );
    }

    @Override
    public @NotNull Process getRemoteProcess(
            @NotNull Project project,
            @NotNull PhpRemoteSdkAdditionalData sdkData,
            @NotNull GeneralCommandLine commandLine,
            PathMappingSettings.PathMapping... additionalMappings
    ) throws ExecutionException {
        return startWithHelpers(project, sdkData, commandLine);
    }

    @Override
    public boolean canRunBackgroundProcess(@NotNull Project project, @NotNull PhpRemoteSdkAdditionalData sdkData) {
        return true;
    }

    @Override
    public @NotNull Process getRemoteBackgroundProcess(
            @NotNull Project project,
            @NotNull PhpRemoteSdkAdditionalData sdkData,
            @NotNull GeneralCommandLine commandLine,
            PathMappingSettings.PathMapping... additionalMappings
    ) throws ExecutionException {
        return startWithHelpers(project, sdkData, commandLine);
    }

    @Override
    public @NotNull Process startRemoteProcessWithoutHelpers(
            @NotNull Project project,
            @NotNull PhpRemoteSdkAdditionalData sdkData,
            @NotNull GeneralCommandLine commandLine,
            boolean withPty
    ) throws ExecutionException {
        final DdevContainerExecutor executor = DdevContainerExecutor.getInstance(project);
        final String service = DdevPhpRemoteProcessManager.resolveServiceName(sdkData);
        final String remoteWorkDir = resolveRemoteWorkDir(executor, commandLine);
        final Map<String, String> env = buildEnvironment(commandLine);

        return executor.startExecProcess(
                service,
                remoteWorkDir,
                env,
                commandLine.getExePath(),
                commandLine.getParametersList().getList()
        );
    }

    private @NotNull Process startWithHelpers(
            @NotNull Project project,
            @NotNull PhpRemoteSdkAdditionalData sdkData,
            @NotNull GeneralCommandLine commandLine
    ) throws ExecutionException {
        new DdevPhpSdkHelpersManager(sdkData).update(project, null);
        copyScratchesBestEffort(project, sdkData);
        return startRemoteProcessWithoutHelpers(project, sdkData, commandLine, false);
    }

    private static void copyScratchesBestEffort(@NotNull Project project, @NotNull PhpRemoteSdkAdditionalData sdkData) {
        final String scratchesRemotePath = sdkData.getScratchesPath();
        if (StringUtil.isEmptyOrSpaces(scratchesRemotePath)) {
            return;
        }
        try {
            final String scratchesLocalPath = ScratchFileService.getInstance().getRootPath(ScratchRootType.getInstance());
            final Path localDir = Path.of(scratchesLocalPath);
            if (!Files.isDirectory(localDir)) {
                return;
            }
            final String service = DdevPhpRemoteProcessManager.resolveServiceName(sdkData);
            DdevContainerExecutor.getInstance(project).uploadDirectory(service, localDir, scratchesRemotePath, null);
        } catch (ExecutionException | IOException e) {
            LOG.debug("Skipping scratch directory sync to DDEV container", e);
        }
    }

    static @NotNull String resolveRemoteWorkDir(@NotNull DdevContainerExecutor executor, @NotNull GeneralCommandLine commandLine) {
        final File workDir = commandLine.getWorkDirectory();
        if (workDir != null) {
            final String translated = executor.translateToRemotePath(workDir.getPath());
            if (translated != null && !translated.isBlank()) {
                return translated;
            }
            final String path = workDir.getPath().replace('\\', '/');
            if (path.equals(DdevPathMappingsProvider.CONTAINER_PROJECT_ROOT)
                    || path.startsWith(DdevPathMappingsProvider.CONTAINER_PROJECT_ROOT + "/")) {
                return path;
            }
        }
        return DdevPathMappingsProvider.CONTAINER_PROJECT_ROOT;
    }

    static @NotNull Map<String, String> buildEnvironment(@NotNull GeneralCommandLine commandLine) {
        final Map<String, String> env = new LinkedHashMap<>();
        env.put("JETBRAINS_REMOTE_RUN", "1");
        env.putAll(commandLine.getEnvironment());
        return env;
    }
}
