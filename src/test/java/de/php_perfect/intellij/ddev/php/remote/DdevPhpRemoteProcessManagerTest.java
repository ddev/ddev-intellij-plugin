package de.php_perfect.intellij.ddev.php.remote;

import com.intellij.execution.ExecutionException;
import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.jetbrains.php.remote.PhpRemoteProcessManager;
import com.jetbrains.php.remote.interpreter.PhpRemoteSdkAdditionalData;
import de.php_perfect.intellij.ddev.remote.DdevContainerExecutorImpl;
import de.php_perfect.intellij.ddev.remote.DdevCredentialsHolder;
import de.php_perfect.intellij.ddev.remote.DdevCredentialsType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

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

        final PhpRemoteProcessManager manager = PhpRemoteProcessManager.getInstance(sdkData);
        Assertions.assertInstanceOf(DdevPhpRemoteProcessManager.class, manager);
        Assertions.assertTrue(manager.accepts(sdkData));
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
    }

    @Test
    void phpContributionProvidesNameAndValidation() {
        final DdevCredentialsPhpContribution contribution = new DdevCredentialsPhpContribution();
        final DdevCredentialsHolder valid = new DdevCredentialsHolder("my-project");
        final DdevCredentialsHolder invalid = new DdevCredentialsHolder("");

        Assertions.assertEquals("my-project", contribution.suggestName(valid, null));
        Assertions.assertEquals("DDEV (my-project:web)", contribution.getConnectionPresentableName(valid));
        Assertions.assertNull(contribution.validate(this.getProject(), valid));
        Assertions.assertNotNull(contribution.validate(this.getProject(), invalid));

        final StringBuilder settings = new StringBuilder();
        contribution.collectSettings(valid, settings);
        Assertions.assertTrue(settings.toString().contains("my-project"));
    }

    @Test
    void sdkAdditionalDataComputesPresentableNameAndValidationThroughContribution() {
        final PhpRemoteSdkAdditionalData sdkData = createDdevPhpSdkData("my-project", "php8.3");

        Assertions.assertEquals("DDEV (my-project:web)", sdkData.getRemoteConnectionPresentableName());
        Assertions.assertNull(sdkData.validate(this.getProject(), null));
    }

    @Test
    void helpersManagerResolvesScriptPath() {
        final PhpRemoteSdkAdditionalData sdkData = createDdevPhpSdkData("my-project", "php8.3");
        sdkData.setHelpersPath("/tmp/.phpstorm_helpers");

        final DdevPhpSdkHelpersManager helpersManager = new DdevPhpSdkHelpersManager(sdkData);
        Assertions.assertEquals("/tmp/.phpstorm_helpers/phpinfo.php", helpersManager.getHelperScript("phpinfo.php", null));
    }

    @Test
    void runnerResolvesWorkDirAndEnvironment() {
        final DdevContainerExecutorImpl executor = new DdevContainerExecutorImpl(this.getProject());
        final String basePath = this.getProject().getBasePath();
        Assertions.assertNotNull(basePath);

        final GeneralCommandLine cmd = new GeneralCommandLine("php8.3", "-v")
                .withWorkDirectory(basePath + "/tests")
                .withEnvironment("FOO", "bar");

        Assertions.assertEquals("/var/www/html/tests", DdevPhpRemoteProcessRunner.resolveRemoteWorkDir(executor, cmd));
        final Map<String, String> env = DdevPhpRemoteProcessRunner.buildEnvironment(cmd);
        Assertions.assertEquals("1", env.get("JETBRAINS_REMOTE_RUN"));
        Assertions.assertEquals("bar", env.get("FOO"));
    }

    private static PhpRemoteSdkAdditionalData createDdevPhpSdkData(String projectName, String phpBinary) {
        final PhpRemoteSdkAdditionalData sdkData = new PhpRemoteSdkAdditionalData(phpBinary);
        sdkData.setCredentials(DdevCredentialsType.getInstance().getCredentialsKey(), new DdevCredentialsHolder(projectName));
        return sdkData;
    }
}
