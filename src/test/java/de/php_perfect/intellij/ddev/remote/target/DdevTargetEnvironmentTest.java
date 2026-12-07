package de.php_perfect.intellij.ddev.remote.target;

import com.intellij.execution.ExecutionException;
import com.intellij.execution.target.ResolvedPortBinding;
import com.intellij.execution.target.TargetEnvironment;
import com.intellij.execution.target.TargetEnvironmentType;
import com.intellij.execution.target.TargetProgressIndicator;
import com.intellij.javascript.nodejs.execution.NodeTargetRunOptions;
import com.intellij.javascript.nodejs.interpreter.NodeTargetRunSetup;
import com.intellij.testFramework.ServiceContainerUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.jetbrains.nodejs.remote.NodeJSRemoteSdkAdditionalData;
import de.php_perfect.intellij.ddev.cmd.Description;
import de.php_perfect.intellij.ddev.node.remote.DdevNodeTargetRunSetupFactory;
import de.php_perfect.intellij.ddev.remote.DdevCredentialsHolder;
import de.php_perfect.intellij.ddev.remote.DdevCredentialsType;
import de.php_perfect.intellij.ddev.state.DdevStateManager;
import de.php_perfect.intellij.ddev.state.State;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.io.IOException;
import java.nio.file.Path;

final class DdevTargetEnvironmentTest extends BasePlatformTestCase {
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
    void nodeTargetRunSetupFactoryCreatesDdevRequestAndPathMappings() {
        final DdevNodeTargetRunSetupFactory factory = new DdevNodeTargetRunSetupFactory();
        Assertions.assertSame(DdevCredentialsType.getInstance(), factory.credentialType());
        Assertions.assertInstanceOf(DdevTargetEnvironmentType.class, factory.getTargetEnvironmentType());
        Assertions.assertNotNull(TargetEnvironmentType.Companion.findInstance(DdevTargetEnvironmentType.class));

        final DdevCredentialsHolder credentials = new DdevCredentialsHolder("my-app");
        final NodeJSRemoteSdkAdditionalData sdkData = new NodeJSRemoteSdkAdditionalData("node");
        sdkData.setCredentials(DdevCredentialsType.getInstance().getCredentialsKey(), credentials);

        final NodeTargetRunSetup setup = factory.createTargetRunSetup(
                this.getProject(),
                sdkData,
                NodeTargetRunOptions.of(false, null),
                credentials
        );
        Assertions.assertInstanceOf(DdevTargetEnvironmentRequest.class, setup.getRequest());
        Assertions.assertEquals("/var/www/html", setup.getRequest().getProjectPathOnTarget());
    }

    @Test
    void prepareEnvironmentMapsProjectVolumesAndExternalHelperVolumes() throws ExecutionException, IOException {
        mockDdevState(Description.Status.RUNNING);

        final DdevTargetEnvironmentConfiguration config = new DdevTargetEnvironmentConfiguration("my-app", "web");
        final DdevTargetEnvironmentRequest request = new DdevTargetEnvironmentRequest(this.getProject(), config);

        final Path projectDir = Path.of(this.getProject().getBasePath());
        final Path externalHelperDir = Path.of("/opt/phpstorm/plugins/javascript/eslint");

        final TargetEnvironment.UploadRoot projectUpload = new TargetEnvironment.UploadRoot(
                projectDir,
                new TargetEnvironment.TargetPath.Temporary()
        );
        final TargetEnvironment.UploadRoot helperUpload = new TargetEnvironment.UploadRoot(
                externalHelperDir,
                new TargetEnvironment.TargetPath.Temporary()
        );
        final TargetEnvironment.LocalPortBinding localPort = new TargetEnvironment.LocalPortBinding(9229, null);

        request.getUploadVolumes().add(projectUpload);
        request.getUploadVolumes().add(helperUpload);
        request.getLocalPortBindings().add(localPort);

        final TargetEnvironment env = request.prepareEnvironment(TargetProgressIndicator.EMPTY);

        final TargetEnvironment.UploadableVolume projectVolume = env.getUploadVolumes().get(projectUpload);
        Assertions.assertNotNull(projectVolume);
        Assertions.assertEquals("/var/www/html", projectVolume.getTargetRoot());
        Assertions.assertEquals("/var/www/html/package.json", projectVolume.resolveTargetPath("package.json"));

        final TargetEnvironment.UploadableVolume helperVolume = env.getUploadVolumes().get(helperUpload);
        Assertions.assertNotNull(helperVolume);
        Assertions.assertTrue(helperVolume.getTargetRoot().startsWith("/tmp/.ddev-intellij-uploads/"));
        Assertions.assertTrue(helperVolume.resolveTargetPath("eslint-plugin.js").endsWith("/eslint-plugin.js"));

        final ResolvedPortBinding resolvedLocal = env.getLocalPortBindings().get(localPort);
        Assertions.assertNotNull(resolvedLocal);
        Assertions.assertEquals("host.docker.internal", resolvedLocal.getTargetEndpoint().getHost());
        Assertions.assertEquals(9229, resolvedLocal.getTargetEndpoint().getPort());
    }

    @Test
    void prepareEnvironmentFailsFastWhenDdevIsStopped() {
        mockDdevState(Description.Status.STOPPED);

        final DdevTargetEnvironmentRequest request = new DdevTargetEnvironmentRequest(
                this.getProject(),
                new DdevTargetEnvironmentConfiguration("my-app", "web")
        );

        Assertions.assertThrows(ExecutionException.class, () -> request.prepareEnvironment(TargetProgressIndicator.EMPTY));
    }

    private void mockDdevState(Description.Status status) {
        final State state = Mockito.mock(State.class);
        Mockito.when(state.isBinaryConfigured()).thenReturn(true);
        Mockito.when(state.getDdevBinary()).thenReturn("/usr/bin/ddev");
        Mockito.when(state.isConfigured()).thenReturn(true);
        Mockito.when(state.getDescription()).thenReturn(Description.builder().name("my-app").status(status).build());

        final DdevStateManager stateManager = Mockito.mock(DdevStateManager.class);
        Mockito.when(stateManager.getState()).thenReturn(state);
        ServiceContainerUtil.replaceService(this.getProject(), DdevStateManager.class, stateManager, this.getTestRootDisposable());
    }
}
