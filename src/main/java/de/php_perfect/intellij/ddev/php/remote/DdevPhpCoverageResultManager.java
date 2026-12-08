package de.php_perfect.intellij.ddev.php.remote;

import com.intellij.coverage.CoverageDataManager;
import com.intellij.coverage.CoverageHelper;
import com.intellij.execution.CantRunException;
import com.intellij.execution.ExecutionException;
import com.intellij.execution.configurations.RunnerSettings;
import com.intellij.execution.process.ProcessEvent;
import com.intellij.execution.process.ProcessHandler;
import com.intellij.execution.process.ProcessListener;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.io.FileUtil;
import com.jetbrains.php.phpunit.coverage.PhpCoverageResultManager;
import com.jetbrains.php.remote.interpreter.PhpRemoteSdkAdditionalData;
import com.jetbrains.php.run.PhpRunConfiguration;
import de.php_perfect.intellij.ddev.remote.DdevContainerExecutor;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

public final class DdevPhpCoverageResultManager extends PhpCoverageResultManager {
    private static final @NotNull Logger LOG = Logger.getInstance(DdevPhpCoverageResultManager.class);
    private static final @NotNull String COVERAGE_ROOT = "/tmp/.phpstorm_ddev_coverage";

    private final @NotNull PhpRemoteSdkAdditionalData sdkData;
    private @Nullable String localPath;
    private @Nullable String remotePath;

    public DdevPhpCoverageResultManager(@NotNull PhpRemoteSdkAdditionalData sdkData) {
        this.sdkData = sdkData;
    }

    @Override
    public @NotNull String processCoverageFile(@NotNull String localPath) {
        this.localPath = localPath;
        final String fileName = Path.of(localPath).getFileName().toString();
        this.remotePath = new StringBuilder(COVERAGE_ROOT)
                .append('/')
                .append(UUID.randomUUID())
                .append('/')
                .append(fileName)
                .toString();
        return this.remotePath;
    }

    @Override
    public void attachToProcess(
            @NotNull Project project,
            @NotNull PhpRunConfiguration configuration,
            @NotNull ProcessHandler handler,
            @Nullable RunnerSettings runnerSettings
    ) {
        CoverageHelper.resetCoverageSuit(configuration);
        handler.addProcessListener(new ProcessListener() {
            @Override
            public void processTerminated(@NotNull ProcessEvent event) {
                copyFromRemote(project);
                if (runnerSettings != null) {
                    CoverageDataManager.getInstance(project).processGatheredCoverage(configuration, runnerSettings);
                }
            }
        });
    }

    void copyFromRemote(@NotNull Project project) {
        final String targetLocal = this.localPath;
        final String sourceRemote = this.remotePath;
        if (targetLocal == null || sourceRemote == null) {
            return;
        }

        final String service = DdevPhpRemoteProcessManager.resolveServiceName(this.sdkData);
        final DdevContainerExecutor executor = DdevContainerExecutor.getInstance(project);
        try {
            final byte[] content = executor.downloadFile(service, sourceRemote);
            final Path localFile = Path.of(targetLocal);
            final Path parent = localFile.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.write(localFile, content);
        } catch (CantRunException e) {
            LOG.debug("Skipping coverage copy from DDEV container: " + e.getMessage());
        } catch (ExecutionException | IOException e) {
            LOG.info("Could not copy coverage file from DDEV container (" + sourceRemote + "): " + e.getMessage());
        } finally {
            try {
                final String remoteParent = FileUtil.toSystemIndependentName(Path.of(sourceRemote).getParent().toString());
                executor.deleteRemotePath(service, remoteParent);
            } catch (Exception ignored) {
                // Best-effort cleanup
            }
        }
    }
}
