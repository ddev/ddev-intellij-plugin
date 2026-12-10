package de.php_perfect.intellij.ddev.php.remote;

import com.intellij.execution.CantRunException;
import com.intellij.execution.ExecutionException;
import com.intellij.execution.configurations.ConfigurationType;
import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.execution.configurations.RunConfiguration;
import com.intellij.execution.configurations.RunnerSettings;
import com.intellij.execution.configurations.coverage.CoverageEnabledConfiguration;
import com.intellij.execution.process.ProcessEvent;
import com.intellij.execution.process.ProcessHandler;
import com.intellij.execution.process.ProcessListener;
import com.intellij.execution.process.ProcessOutput;
import com.intellij.ide.scratch.ScratchFileService;
import com.intellij.ide.scratch.ScratchRootType;
import com.intellij.remote.RemoteSdkAdditionalData;
import com.intellij.testFramework.ServiceContainerUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.util.PathMappingSettings;
import com.jetbrains.php.remote.PhpRemoteProcessManager;
import com.jetbrains.php.remote.interpreter.PhpRemoteSdkAdditionalData;
import com.jetbrains.php.run.PhpRunConfiguration;
import com.jetbrains.php.settingsSummary.util.PhpCredentialsContribution;
import de.php_perfect.intellij.ddev.remote.DdevContainerExecutor;
import de.php_perfect.intellij.ddev.remote.DdevContainerExecutorImpl;
import de.php_perfect.intellij.ddev.remote.DdevCredentialsHolder;
import de.php_perfect.intellij.ddev.remote.DdevCredentialsType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

final class DdevPhpRemoteProcessManagerTest extends BasePlatformTestCase {
    @Override
    @BeforeEach
    protected void setUp() throws Exception {
        super.setUp();
    }

    @Override
    @AfterEach
    protected void tearDown() throws Exception {
        super.tearDown();
    }

    @Test
    void processManagerIsDiscoveredForDdevCredentials() throws ExecutionException {
        final PhpRemoteSdkAdditionalData sdkData = createDdevPhpSdkData("my-project", "php8.3");
        final PhpRemoteSdkAdditionalData nonDdev = createNonDdevPhpSdkData();

        final PhpRemoteProcessManager manager = PhpRemoteProcessManager.getInstance(sdkData);
        Assertions.assertInstanceOf(DdevPhpRemoteProcessManager.class, manager);
        Assertions.assertTrue(manager.accepts(sdkData));
        Assertions.assertFalse(manager.accepts(nonDdev));
        Assertions.assertSame(DdevPhpRemoteProcessRunner.getInstance(), manager.getRemoteProcessRunner(sdkData));
        Assertions.assertInstanceOf(DdevPhpSdkHelpersManager.class, manager.getSdkHelpersManager(sdkData));
        Assertions.assertInstanceOf(DdevPhpCoverageResultManager.class, manager.getCoverageResultManager(sdkData));
        Assertions.assertInstanceOf(DdevPhpSdkFileTransfer.class, manager.getSdkFileTransfer(sdkData));
        Assertions.assertNull(manager.newErrorDetector(this.getProject(), sdkData));
        Assertions.assertEquals("host.docker.internal", manager.getRemoteHost(this.getProject(), "localhost", sdkData));
        Assertions.assertEquals(
                Map.of("ddev.project", "my-project", "ddev.service", "web"),
                manager.getSdkProperties(sdkData)
        );
        Assertions.assertEquals(Map.of(), manager.getSdkProperties(nonDdev));
        Assertions.assertEquals("web", DdevPhpRemoteProcessManager.resolveServiceName(nonDdev));

        final PhpRemoteSdkAdditionalData customService = new PhpRemoteSdkAdditionalData("php8.3");
        customService.setCredentials(DdevCredentialsType.getInstance().getCredentialsKey(), new DdevCredentialsHolder("my-project", "worker"));
        Assertions.assertEquals("worker", DdevPhpRemoteProcessManager.resolveServiceName(customService));
    }

    @Test
    void phpContributionProvidesNameAndValidation() {
        final DdevCredentialsPhpContribution contribution = new DdevCredentialsPhpContribution();
        final DdevCredentialsHolder valid = new DdevCredentialsHolder("my-project");
        final DdevCredentialsHolder invalid = new DdevCredentialsHolder("");

        Assertions.assertSame(DdevCredentialsType.getInstance(), contribution.getType());
        Assertions.assertEquals(PhpCredentialsContribution.class, contribution.getLanguageContributionClass());
        Assertions.assertSame(contribution, contribution.getLanguageContribution());
        Assertions.assertEquals("my-project", contribution.suggestName(valid, null));
        Assertions.assertEquals("DDEV", contribution.suggestName(invalid, null));
        Assertions.assertEquals("DDEV (my-project:web)", contribution.getConnectionPresentableName(valid));
        Assertions.assertEquals("DDEV", contribution.getConnectionPresentableName(invalid));
        Assertions.assertNull(contribution.validate(this.getProject(), valid));
        Assertions.assertNotNull(contribution.validate(null, invalid));

        final StringBuilder settings = new StringBuilder();
        contribution.collectSettings(valid, settings);
        Assertions.assertTrue(settings.toString().contains("my-project"));
    }

    @Test
    void phpPathMappingsProviderMapsScratchesWhenConfigured() {
        final DdevPhpPathMappingsProvider provider = new DdevPhpPathMappingsProvider();
        final PhpRemoteSdkAdditionalData ddevData = createDdevPhpSdkData("my-project", "php8.3");
        final PhpRemoteSdkAdditionalData nonDdev = createNonDdevPhpSdkData();

        Assertions.assertNotNull(provider.getMappingType().getTooltip());
        Assertions.assertEquals("DDEV", provider.getProviderPresentableName(ddevData));
        Assertions.assertFalse(provider.accepts(null));
        Assertions.assertFalse(provider.accepts(nonDdev));
        final RemoteSdkAdditionalData genericData = Mockito.mock(RemoteSdkAdditionalData.class);
        Assertions.assertFalse(provider.accepts(genericData));
        Assertions.assertTrue(provider.getPathMappingSettings(this.getProject(), genericData).getPathMappings().isEmpty());
        Assertions.assertTrue(provider.accepts(ddevData));

        final PhpRemoteSdkAdditionalData spied = Mockito.spy(ddevData);
        Mockito.doReturn("").when(spied).getScratchesPath();
        Assertions.assertTrue(provider.getPathMappingSettings(this.getProject(), spied).getPathMappings().isEmpty());

        Mockito.doReturn("/tmp/.phpstorm_scratches").when(spied).getScratchesPath();
        final PathMappingSettings mapped = provider.getPathMappingSettings(this.getProject(), spied);
        Assertions.assertEquals(1, mapped.getPathMappings().size());
        Assertions.assertEquals("/tmp/.phpstorm_scratches", mapped.getPathMappings().get(0).getRemoteRoot());
    }

    @Test
    void sdkAdditionalDataComputesPresentableNameAndValidationThroughContribution() {
        final PhpRemoteSdkAdditionalData sdkData = createDdevPhpSdkData("my-project", "php8.3");

        Assertions.assertEquals("DDEV (my-project:web)", sdkData.getRemoteConnectionPresentableName());
        Assertions.assertNull(sdkData.validate(this.getProject(), null));
    }

    @Test
    void helpersManagerResolvesAndUploadsHelpers() throws Exception {
        final DdevContainerExecutor executor = Mockito.mock(DdevContainerExecutor.class);
        ServiceContainerUtil.replaceService(this.getProject(), DdevContainerExecutor.class, executor, this.getTestRootDisposable());

        final PhpRemoteSdkAdditionalData sdkData = createDdevPhpSdkData("my-project", "php8.3");
        sdkData.setHelpersPath("");
        final DdevPhpSdkHelpersManager defaultHelpers = new DdevPhpSdkHelpersManager(sdkData);
        Assertions.assertEquals(DdevPhpSdkHelpersManager.DEFAULT_HELPERS_DIR + "/phpinfo.php", defaultHelpers.getHelperScript("phpinfo.php", null));

        sdkData.setHelpersPath("/tmp/.custom_helpers");
        final DdevPhpSdkHelpersManager customHelpers = new DdevPhpSdkHelpersManager(sdkData);
        Assertions.assertEquals("/tmp/.custom_helpers/phpinfo.php", customHelpers.getHelperScript("phpinfo.php", null));

        customHelpers.update(this.getProject(), null);
        Mockito.verify(executor).uploadDirectory(Mockito.eq("web"), Mockito.any(Path.class), Mockito.eq("/tmp/.custom_helpers"), Mockito.startsWith("phpstorm-helpers:"));

        Mockito.doThrow(new IOException("disk full")).when(executor)
                .uploadDirectory(Mockito.anyString(), Mockito.any(Path.class), Mockito.anyString(), Mockito.anyString());
        Assertions.assertThrows(ExecutionException.class, () -> customHelpers.update(this.getProject(), null));
    }

    @Test
    void sdkFileTransferCreatesAndDeletesRemoteFiles() throws Exception {
        final DdevContainerExecutor executor = Mockito.mock(DdevContainerExecutor.class);
        ServiceContainerUtil.replaceService(this.getProject(), DdevContainerExecutor.class, executor, this.getTestRootDisposable());

        final PhpRemoteSdkAdditionalData sdkData = createDdevPhpSdkData("my-project", "php8.3");
        final DdevPhpSdkFileTransfer transfer = new DdevPhpSdkFileTransfer(sdkData);

        // Deleting before creating is a no-op for both deleteDir = true and deleteDir = false
        transfer.delete(this.getProject(), 5, true);
        transfer.delete(this.getProject(), 5, false);
        Mockito.verify(executor, Mockito.never()).deleteRemotePath(Mockito.anyString(), Mockito.anyString());

        // Real PhpSdkFileTransfer contract: (project, path, content, tmpDirName, timeout)
        final String phpSource = "<?php\n// comment with / slashes\nclass LeadTableAbstractController {}\n";
        final String remoteFile = transfer.createFile(
                this.getProject(),
                "src/LeadTableAbstractController.php",
                phpSource,
                "phpstan",
                5
        );
        Assertions.assertTrue(remoteFile.startsWith("/tmp/.phpstorm_ddev_tmp/phpstan-"));
        Assertions.assertTrue(remoteFile.endsWith("/src/LeadTableAbstractController.php"));
        Assertions.assertFalse(remoteFile.contains("<?php"));
        Mockito.verify(executor).uploadFile("web", phpSource.getBytes(StandardCharsets.UTF_8), remoteFile);

        // Both deleteDir = false (used by QualityToolAnnotator) and deleteDir = true remove the per-file UUID temp dir
        final String expectedTempDir = remoteFile.substring(0, remoteFile.indexOf("/src/LeadTableAbstractController.php"));
        transfer.delete(this.getProject(), 5, false);
        Mockito.verify(executor).deleteRemotePath("web", expectedTempDir);

        // Second delete after temp dir removal is a no-op
        transfer.delete(this.getProject(), 5, true);
        Mockito.verifyNoMoreInteractions(executor);

        // Windows separators, dot segments, and tmpDirName sanitization
        final String normalizedFile = transfer.createFile(
                this.getProject(),
                "src\\./Controller\\Foo.php",
                "<?php echo 1;",
                "phpcs_temp.tmp",
                5
        );
        Assertions.assertTrue(normalizedFile.startsWith("/tmp/.phpstorm_ddev_tmp/phpcs_temp.tmp-"));
        Assertions.assertTrue(normalizedFile.endsWith("/src/Controller/Foo.php"));
        Mockito.verify(executor).uploadFile("web", "<?php echo 1;".getBytes(StandardCharsets.UTF_8), normalizedFile);

        final String normalizedTempDir = normalizedFile.substring(0, normalizedFile.indexOf("/src/Controller/Foo.php"));
        transfer.delete(this.getProject(), 5, true);
        Mockito.verify(executor).deleteRemotePath("web", normalizedTempDir);

        final String fallbackPrefixFile = transfer.createFile(
                this.getProject(),
                "probe.php",
                "x",
                "...///",
                5
        );
        Assertions.assertTrue(fallbackPrefixFile.startsWith("/tmp/.phpstorm_ddev_tmp/tmp-"));
        Assertions.assertTrue(fallbackPrefixFile.endsWith("/probe.php"));

        final String sanitizedPrefixFile = transfer.createFile(
                this.getProject(),
                "a:b.php",
                "y",
                "../PHP-CS_1.0/bad",
                5
        );
        Assertions.assertTrue(sanitizedPrefixFile.startsWith("/tmp/.phpstorm_ddev_tmp/PHP-CS_1.0bad-"));
        Assertions.assertTrue(sanitizedPrefixFile.endsWith("/a:b.php"));
    }

    @Test
    void sdkFileTransferRejectsInvalidPathsAndCleansUpFailures() throws Exception {
        final DdevContainerExecutor executor = Mockito.mock(DdevContainerExecutor.class);
        ServiceContainerUtil.replaceService(this.getProject(), DdevContainerExecutor.class, executor, this.getTestRootDisposable());

        final PhpRemoteSdkAdditionalData sdkData = createDdevPhpSdkData("my-project", "php8.3");
        final DdevPhpSdkFileTransfer transfer = new DdevPhpSdkFileTransfer(sdkData);

        // Absolute, empty, and traversal paths are rejected before any remote call
        Assertions.assertThrows(IOException.class, () -> transfer.createFile(this.getProject(), "/etc/passwd", "x", "phpstan", 5));
        Assertions.assertThrows(IOException.class, () -> transfer.createFile(this.getProject(), "\\src\\Foo.php", "x", "phpstan", 5));
        Assertions.assertThrows(IOException.class, () -> transfer.createFile(this.getProject(), "C:\\src\\Foo.php", "x", "phpstan", 5));
        Assertions.assertThrows(IOException.class, () -> transfer.createFile(this.getProject(), "d:/src/Foo.php", "x", "phpstan", 5));
        Assertions.assertThrows(IOException.class, () -> transfer.createFile(this.getProject(), "../secret.php", "x", "phpstan", 5));
        Assertions.assertThrows(IOException.class, () -> transfer.createFile(this.getProject(), "src/../../etc/passwd", "x", "phpstan", 5));
        Assertions.assertThrows(IOException.class, () -> transfer.createFile(this.getProject(), "", "x", "phpstan", 5));
        Assertions.assertThrows(IOException.class, () -> transfer.createFile(this.getProject(), ".", "x", "phpstan", 5));

        // ExecutionException is propagated regardless of deleteDir
        transfer.createFile(this.getProject(), "probe.php", "y", "phpstan", 5);
        Mockito.doThrow(new ExecutionException("rm failed")).when(executor).deleteRemotePath(Mockito.anyString(), Mockito.anyString());
        Assertions.assertThrows(ExecutionException.class, () -> transfer.delete(this.getProject(), 5, false));

        transfer.createFile(this.getProject(), "probe.php", "z", "phpstan", 5);
        Assertions.assertThrows(ExecutionException.class, () -> transfer.delete(this.getProject(), 5, true));

        // Failed upload cleans up its temp directory and suppresses secondary cleanup failures
        Mockito.reset(executor);
        Mockito.doThrow(new IOException("write failed")).when(executor).uploadFile(Mockito.anyString(), Mockito.any(), Mockito.anyString());
        final IOException uploadError = Assertions.assertThrows(
                IOException.class,
                () -> transfer.createFile(this.getProject(), "src/Fail.php", "<?php", "phpstan", 5)
        );
        Assertions.assertEquals(0, uploadError.getSuppressed().length);
        Mockito.verify(executor).deleteRemotePath(Mockito.eq("web"), Mockito.startsWith("/tmp/.phpstorm_ddev_tmp/phpstan-"));
        transfer.delete(this.getProject(), 5, true);
        Mockito.verify(executor, Mockito.times(1)).deleteRemotePath(Mockito.anyString(), Mockito.anyString());

        Mockito.doThrow(new ExecutionException("cleanup failed")).when(executor).deleteRemotePath(Mockito.anyString(), Mockito.anyString());
        final IOException uploadWithCleanupError = Assertions.assertThrows(
                IOException.class,
                () -> transfer.createFile(this.getProject(), "src/Fail.php", "<?php", "phpstan", 5)
        );
        Assertions.assertEquals(1, uploadWithCleanupError.getSuppressed().length);
    }

    @Test
    void coverageResultManagerDownloadsAndCleansUpCoverage() throws Exception {
        final DdevContainerExecutor executor = Mockito.mock(DdevContainerExecutor.class);
        ServiceContainerUtil.replaceService(this.getProject(), DdevContainerExecutor.class, executor, this.getTestRootDisposable());

        final PhpRemoteSdkAdditionalData sdkData = createDdevPhpSdkData("my-project", "php8.3");
        final DdevPhpCoverageResultManager manager = new DdevPhpCoverageResultManager(sdkData);

        // Calling copyFromRemote before processCoverageFile is a no-op
        manager.copyFromRemote(this.getProject());
        Mockito.verify(executor, Mockito.never()).downloadFile(Mockito.anyString(), Mockito.anyString());

        final Path tempDir = Files.createTempDirectory("ddev-cov-test");
        try {
            final Path localTarget = tempDir.resolve("nested/clover.xml");
            final String remotePath = manager.processCoverageFile(localTarget.toString());
            Assertions.assertTrue(remotePath.startsWith("/tmp/.phpstorm_ddev_coverage/"));
            Assertions.assertTrue(remotePath.endsWith("/clover.xml"));

            Mockito.when(executor.downloadFile("web", remotePath))
                    .thenReturn("<coverage/>".getBytes(StandardCharsets.UTF_8));

            final PhpRunConfiguration runConfig = findRealPhpRunConfiguration();
            Assertions.assertNotNull(runConfig);

            final ProcessHandler handler = Mockito.mock(ProcessHandler.class);
            manager.attachToProcess(this.getProject(), runConfig, handler, null);

            final ArgumentCaptor<ProcessListener> listenerCaptor = ArgumentCaptor.forClass(ProcessListener.class);
            Mockito.verify(handler).addProcessListener(listenerCaptor.capture());
            listenerCaptor.getValue().processTerminated(new ProcessEvent(handler, 0));

            Assertions.assertEquals("<coverage/>", Files.readString(localTarget, StandardCharsets.UTF_8));
            Mockito.verify(executor).deleteRemotePath(Mockito.eq("web"), Mockito.startsWith("/tmp/.phpstorm_ddev_coverage/"));

            final RunnerSettings runnerSettings = Mockito.mock(RunnerSettings.class);
            final ProcessHandler handlerWithSettings = Mockito.mock(ProcessHandler.class);
            manager.attachToProcess(this.getProject(), runConfig, handlerWithSettings, runnerSettings);
            final ArgumentCaptor<ProcessListener> settingsListener = ArgumentCaptor.forClass(ProcessListener.class);
            Mockito.verify(handlerWithSettings).addProcessListener(settingsListener.capture());
            settingsListener.getValue().processTerminated(new ProcessEvent(handlerWithSettings, 0));

            // Download failure (both expected CantRunException and IO/exec errors) and cleanup failure are handled gracefully
            Mockito.doThrow(new CantRunException("DDEV not running")).when(executor).downloadFile("web", remotePath);
            Assertions.assertDoesNotThrow(() -> manager.copyFromRemote(this.getProject()));
            Mockito.doThrow(new ExecutionException("missing")).when(executor).downloadFile("web", remotePath);
            Mockito.doThrow(new ExecutionException("rm failed")).when(executor).deleteRemotePath(Mockito.anyString(), Mockito.anyString());
            Assertions.assertDoesNotThrow(() -> manager.copyFromRemote(this.getProject()));
        } finally {
            try (var walk = Files.walk(tempDir)) {
                walk.sorted((a, b) -> b.compareTo(a)).forEach(p -> p.toFile().delete());
            }
        }
    }

    @Test
    void runnerExecutesProcessesAndResolvesWorkDirAndEnvironment() throws Exception {
        final DdevContainerExecutor executor = Mockito.mock(DdevContainerExecutor.class);
        final ProcessOutput expectedOutput = new ProcessOutput("PHP 8.3.0", "", 0, false, false);
        final Process expectedProcess = Mockito.mock(Process.class);
        Mockito.when(executor.executeAndCapture(
                Mockito.anyString(),
                Mockito.anyString(),
                Mockito.anyMap(),
                Mockito.anyString(),
                Mockito.anyList()
        )).thenReturn(expectedOutput);
        Mockito.when(executor.startExecProcess(
                Mockito.anyString(),
                Mockito.anyString(),
                Mockito.anyMap(),
                Mockito.anyString(),
                Mockito.anyList()
        )).thenReturn(expectedProcess);
        ServiceContainerUtil.replaceService(this.getProject(), DdevContainerExecutor.class, executor, this.getTestRootDisposable());

        final PhpRemoteSdkAdditionalData sdkData = Mockito.spy(createDdevPhpSdkData("my-project", "php8.3"));
        sdkData.setHelpersPath("/tmp/.phpstorm_helpers");
        Mockito.doReturn("/tmp/.phpstorm_scratches").when(sdkData).getScratchesPath();

        final DdevPhpRemoteProcessRunner runner = DdevPhpRemoteProcessRunner.getInstance();
        Assertions.assertTrue(runner.canRunBackgroundProcess(this.getProject(), sdkData));

        final GeneralCommandLine cmd = new GeneralCommandLine("php8.3", "-v").withEnvironment("FOO", "bar");
        Assertions.assertSame(expectedOutput, runner.getProcessOutput(this.getProject(), sdkData, cmd, "Check PHP", null));
        Assertions.assertSame(expectedProcess, runner.getRemoteProcess(this.getProject(), sdkData, cmd));
        Assertions.assertSame(expectedProcess, runner.getRemoteBackgroundProcess(this.getProject(), sdkData, cmd));
        Assertions.assertSame(expectedProcess, runner.startRemoteProcessWithoutHelpers(this.getProject(), sdkData, cmd, true));

        Mockito.verify(executor).executeAndCapture(
                Mockito.eq("web"),
                Mockito.eq("/var/www/html"),
                Mockito.argThat(env -> "1".equals(env.get("JETBRAINS_REMOTE_RUN")) && "bar".equals(env.get("FOO"))),
                Mockito.eq("php8.3"),
                Mockito.eq(List.of("-v"))
        );
        Mockito.verify(executor, Mockito.times(3)).startExecProcess(
                Mockito.eq("web"),
                Mockito.eq("/var/www/html"),
                Mockito.anyMap(),
                Mockito.eq("php8.3"),
                Mockito.eq(List.of("-v"))
        );

        final DdevContainerExecutorImpl realExecutor = new DdevContainerExecutorImpl(this.getProject());
        final String basePath = this.getProject().getBasePath();
        Assertions.assertNotNull(basePath);

        Assertions.assertEquals("/var/www/html", DdevPhpRemoteProcessRunner.resolveRemoteWorkDir(realExecutor, new GeneralCommandLine("php")));
        Assertions.assertEquals("/var/www/html/tests", DdevPhpRemoteProcessRunner.resolveRemoteWorkDir(realExecutor, new GeneralCommandLine("php").withWorkDirectory(basePath + "/tests")));
        Assertions.assertEquals("/var/www/html", DdevPhpRemoteProcessRunner.resolveRemoteWorkDir(realExecutor, new GeneralCommandLine("php").withWorkDirectory("/var/www/html")));
        Assertions.assertEquals("/var/www/html/app", DdevPhpRemoteProcessRunner.resolveRemoteWorkDir(realExecutor, new GeneralCommandLine("php").withWorkDirectory("/var/www/html/app")));
        Assertions.assertEquals("/var/www/html", DdevPhpRemoteProcessRunner.resolveRemoteWorkDir(realExecutor, new GeneralCommandLine("php").withWorkDirectory("/opt/unrelated")));

        final Map<String, String> env = DdevPhpRemoteProcessRunner.buildEnvironment(cmd);
        Assertions.assertEquals("1", env.get("JETBRAINS_REMOTE_RUN"));
        Assertions.assertEquals("bar", env.get("FOO"));
    }

    @Test
    void runnerSyncsScratchesBestEffortAndSkipsWhenEmptyOrFailing() throws Exception {
        final DdevContainerExecutor executor = Mockito.mock(DdevContainerExecutor.class);
        final Process expectedProcess = Mockito.mock(Process.class);
        Mockito.when(executor.startExecProcess(
                Mockito.anyString(),
                Mockito.anyString(),
                Mockito.anyMap(),
                Mockito.anyString(),
                Mockito.anyList()
        )).thenReturn(expectedProcess);
        ServiceContainerUtil.replaceService(this.getProject(), DdevContainerExecutor.class, executor, this.getTestRootDisposable());

        final PhpRemoteSdkAdditionalData sdkData = Mockito.spy(createDdevPhpSdkData("my-project", "php8.3"));
        sdkData.setHelpersPath("/tmp/.phpstorm_helpers");
        final GeneralCommandLine cmd = new GeneralCommandLine("php8.3", "-v");
        final DdevPhpRemoteProcessRunner runner = DdevPhpRemoteProcessRunner.getInstance();

        // Empty scratches path -> skips scratch upload
        Mockito.doReturn("").when(sdkData).getScratchesPath();
        Assertions.assertSame(expectedProcess, runner.getRemoteProcess(this.getProject(), sdkData, cmd));

        // Existing scratches directory -> uploads scratches, and swallows upload errors best-effort
        final Path scratchesLocalDir = Path.of(ScratchFileService.getInstance().getRootPath(ScratchRootType.getInstance()));
        Files.createDirectories(scratchesLocalDir);
        Mockito.doReturn("/tmp/.phpstorm_scratches").when(sdkData).getScratchesPath();
        Assertions.assertSame(expectedProcess, runner.getRemoteProcess(this.getProject(), sdkData, cmd));
        Mockito.verify(executor).uploadDirectory("web", scratchesLocalDir, "/tmp/.phpstorm_scratches", null);

        Mockito.doThrow(new IOException("scratch upload failed")).when(executor)
                .uploadDirectory("web", scratchesLocalDir, "/tmp/.phpstorm_scratches", null);
        Assertions.assertSame(expectedProcess, runner.getRemoteProcess(this.getProject(), sdkData, cmd));
    }

    private PhpRunConfiguration findRealPhpRunConfiguration() {
        for (ConfigurationType type : ConfigurationType.CONFIGURATION_TYPE_EP.getExtensionList()) {
            for (var factory : type.getConfigurationFactories()) {
                final RunConfiguration cfg = factory.createTemplateConfiguration(this.getProject());
                if (cfg instanceof PhpRunConfiguration phpCfg && CoverageEnabledConfiguration.isApplicableTo(phpCfg)) {
                    return phpCfg;
                }
            }
        }
        return null;
    }

    private static PhpRemoteSdkAdditionalData createDdevPhpSdkData(String projectName, String phpBinary) {
        final PhpRemoteSdkAdditionalData sdkData = new PhpRemoteSdkAdditionalData(phpBinary);
        sdkData.setCredentials(DdevCredentialsType.getInstance().getCredentialsKey(), new DdevCredentialsHolder(projectName));
        return sdkData;
    }

    private static PhpRemoteSdkAdditionalData createNonDdevPhpSdkData() {
        final PhpRemoteSdkAdditionalData data = Mockito.mock(PhpRemoteSdkAdditionalData.class, Mockito.RETURNS_DEEP_STUBS);
        Mockito.when(data.getRemoteConnectionType()).thenReturn(null);
        Mockito.when(data.connectionCredentials().getCredentials()).thenReturn("other");
        return data;
    }
}
