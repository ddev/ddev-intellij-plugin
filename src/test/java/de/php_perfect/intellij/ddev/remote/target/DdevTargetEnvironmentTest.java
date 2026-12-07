package de.php_perfect.intellij.ddev.remote.target;

import com.intellij.execution.ExecutionException;
import com.intellij.execution.Platform;
import com.intellij.execution.target.ResolvedPortBinding;
import com.intellij.execution.target.TargetEnvironment;
import com.intellij.execution.target.TargetEnvironmentRequest;
import com.intellij.execution.target.TargetEnvironmentType;
import com.intellij.execution.target.TargetProgressIndicator;
import com.intellij.execution.target.TargetedCommandLine;
import com.intellij.execution.target.TargetedCommandLineBuilder;
import com.intellij.javascript.nodejs.execution.NodeTargetRunOptions;
import com.intellij.javascript.nodejs.interpreter.NodeTargetRunSetup;
import com.intellij.openapi.options.Configurable;
import com.intellij.openapi.progress.EmptyProgressIndicator;
import com.intellij.testFramework.ServiceContainerUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.ui.components.JBTextField;
import com.jetbrains.nodejs.remote.NodeJSCredentialsContribution;
import com.jetbrains.nodejs.remote.NodeJSRemoteSdkAdditionalData;
import de.php_perfect.intellij.ddev.cmd.Description;
import de.php_perfect.intellij.ddev.node.remote.DdevCredentialsNodeContribution;
import de.php_perfect.intellij.ddev.node.remote.DdevNodeTargetRunSetupFactory;
import de.php_perfect.intellij.ddev.remote.DdevContainerExecutor;
import de.php_perfect.intellij.ddev.remote.DdevCredentialsHolder;
import de.php_perfect.intellij.ddev.remote.DdevCredentialsType;
import de.php_perfect.intellij.ddev.remote.DdevPathMappingsProvider;
import de.php_perfect.intellij.ddev.state.DdevStateManager;
import de.php_perfect.intellij.ddev.state.State;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import javax.swing.JComponent;
import java.awt.Component;
import java.awt.Container;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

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
    void nodeContributionAndRunSetupFactoryCreateDdevRequestAndPathMappings() {
        final DdevCredentialsNodeContribution contribution = new DdevCredentialsNodeContribution();
        Assertions.assertSame(DdevCredentialsType.getInstance(), contribution.getType());
        Assertions.assertEquals(NodeJSCredentialsContribution.class, contribution.getLanguageContributionClass());
        Assertions.assertSame(contribution, contribution.getLanguageContribution());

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
    void configurationAndTypeManageStateDuplicationAndConfigurable() throws Exception {
        final DdevTargetEnvironmentType type = new DdevTargetEnvironmentType();
        Assertions.assertEquals("DDEV", type.getDisplayName());
        Assertions.assertNotNull(type.getIcon());

        final DdevTargetEnvironmentConfiguration def = type.createDefaultConfig();
        Assertions.assertEquals("", def.getProjectName());
        Assertions.assertEquals("web", def.getServiceName());
        Assertions.assertEquals(DdevPathMappingsProvider.CONTAINER_PROJECT_ROOT, def.getProjectRootOnTarget());
        Assertions.assertSame(def, type.createSerializer(def));

        final DdevTargetEnvironmentConfiguration blankService = new DdevTargetEnvironmentConfiguration("app", "   ");
        Assertions.assertEquals("web", blankService.getServiceName());
        blankService.setServiceName("   ");
        Assertions.assertEquals("web", blankService.getServiceName());
        blankService.setServiceName("worker");
        Assertions.assertEquals("worker", blankService.getServiceName());
        blankService.setProjectRootOnTarget("   ");
        Assertions.assertEquals(DdevPathMappingsProvider.CONTAINER_PROJECT_ROOT, blankService.getProjectRootOnTarget());
        blankService.setProjectRootOnTarget("/srv/app");
        Assertions.assertEquals("/srv/app", blankService.getProjectRootOnTarget());

        final DdevTargetEnvironmentConfiguration copy = type.duplicateConfig(blankService);
        Assertions.assertEquals(blankService, copy);
        Assertions.assertEquals(blankService.hashCode(), copy.hashCode());
        Assertions.assertEquals(blankService, blankService);
        Assertions.assertNotEquals(blankService, null);
        Assertions.assertNotEquals(blankService, "app");

        copy.setProjectName("other");
        Assertions.assertNotEquals(blankService, copy);

        final Configurable configurable = type.createConfigurable(this.getProject(), blankService, null, null);
        Assertions.assertEquals("DDEV", configurable.getDisplayName());
        Assertions.assertFalse(configurable.isModified());
        final JComponent panel = configurable.createComponent();
        Assertions.assertNotNull(panel);
        Assertions.assertFalse(configurable.isModified());

        final List<JBTextField> fields = findTextFields(panel);
        Assertions.assertEquals(2, fields.size());
        fields.get(0).setText("renamed-app");
        fields.get(1).setText("db");
        Assertions.assertTrue(configurable.isModified());

        configurable.reset();
        Assertions.assertFalse(configurable.isModified());
        Assertions.assertEquals("app", fields.get(0).getText());

        fields.get(0).setText("renamed-app");
        fields.get(1).setText("db");
        configurable.apply();
        Assertions.assertEquals("renamed-app", blankService.getProjectName());
        Assertions.assertEquals("db", blankService.getServiceName());
        Assertions.assertFalse(configurable.isModified());

        final TargetEnvironmentRequest nullProjectReq = type.createEnvironmentRequest(null, blankService);
        Assertions.assertThrows(ExecutionException.class, () -> nullProjectReq.prepareEnvironment(TargetProgressIndicator.EMPTY));
    }

    @Test
    void requestDuplicatesConfigurationAndPreparesEnvironment() throws ExecutionException {
        mockDdevState(Description.Status.RUNNING);

        final DdevTargetEnvironmentConfiguration config = new DdevTargetEnvironmentConfiguration("my-app", "worker");
        config.setProjectRootOnTarget("/var/www/html/app");
        final DdevTargetEnvironmentRequest request = new DdevTargetEnvironmentRequest(this.getProject(), config);
        Assertions.assertEquals(Platform.UNIX, request.getTargetPlatform().getPlatform());
        Assertions.assertSame(config, request.getConfiguration());

        final TargetEnvironmentRequest duplicated = request.duplicate();
        Assertions.assertInstanceOf(DdevTargetEnvironmentRequest.class, duplicated);
        Assertions.assertEquals(config, duplicated.getConfiguration());
        Assertions.assertEquals("/var/www/html/app", duplicated.getProjectPathOnTarget());
    }

    @Test
    void prepareEnvironmentMapsVolumesPortBindingsAndRunsProcesses() throws Exception {
        final DdevContainerExecutor executor = Mockito.mock(DdevContainerExecutor.class);
        final String basePath = this.getProject().getBasePath();
        Assertions.assertNotNull(basePath);
        Mockito.when(executor.requireRunningDdevBinary()).thenReturn("/usr/bin/ddev");
        Mockito.when(executor.translateToRemotePath(basePath)).thenReturn("/var/www/html");
        final Process mockProcess = Mockito.mock(Process.class);
        Mockito.when(executor.startExecProcess(
                Mockito.anyString(),
                Mockito.anyString(),
                Mockito.anyMap(),
                Mockito.anyString(),
                Mockito.anyList()
        )).thenReturn(mockProcess);
        Mockito.when(executor.downloadFile(Mockito.eq("web"), Mockito.anyString()))
                .thenReturn("downloaded".getBytes(StandardCharsets.UTF_8));
        ServiceContainerUtil.replaceService(this.getProject(), DdevContainerExecutor.class, executor, this.getTestRootDisposable());

        final Path sandbox = Files.createTempDirectory("ddev-target-test");
        try {
            final Path externalDir = sandbox.resolve("helper-dir");
            Files.createDirectories(externalDir);
            final Path helperFile = externalDir.resolve("tool.js");
            Files.writeString(helperFile, "console.log(1);", StandardCharsets.UTF_8);

            final Path downloadDir = sandbox.resolve("downloads");
            Files.createDirectories(downloadDir);

            final DdevTargetEnvironmentConfiguration config = new DdevTargetEnvironmentConfiguration("my-app", "web");
            final DdevTargetEnvironmentRequest request = new DdevTargetEnvironmentRequest(this.getProject(), config);

            final Path projectDir = Path.of(basePath);
            final TargetEnvironment.UploadRoot projectUpload = new TargetEnvironment.UploadRoot(projectDir, new TargetEnvironment.TargetPath.Temporary());
            final TargetEnvironment.UploadRoot helperUpload = new TargetEnvironment.UploadRoot(externalDir, new TargetEnvironment.TargetPath.Temporary());
            final TargetEnvironment.UploadRoot removableUpload = new TargetEnvironment.UploadRoot(externalDir, new TargetEnvironment.TargetPath.Temporary(), true);

            final TargetEnvironment.DownloadRoot projectDownload = new TargetEnvironment.DownloadRoot(projectDir, new TargetEnvironment.TargetPath.Temporary());
            final TargetEnvironment.DownloadRoot externalDownload = new TargetEnvironment.DownloadRoot(downloadDir, new TargetEnvironment.TargetPath.Temporary());
            final TargetEnvironment.DownloadRoot nullLocalDownload = new TargetEnvironment.DownloadRoot(null, new TargetEnvironment.TargetPath.Persistent("/tmp/custom-dl"));

            final TargetEnvironment.LocalPortBinding localPort = new TargetEnvironment.LocalPortBinding(9229, null);
            final TargetEnvironment.TargetPortBinding targetPortWithLocal = new TargetEnvironment.TargetPortBinding(8080, 3000);
            final TargetEnvironment.TargetPortBinding targetPortDefaultLocal = new TargetEnvironment.TargetPortBinding(null, 4000);

            request.getUploadVolumes().addAll(List.of(projectUpload, helperUpload, removableUpload));
            request.getDownloadVolumes().addAll(List.of(projectDownload, externalDownload, nullLocalDownload));
            request.getLocalPortBindings().add(localPort);
            request.getTargetPortBindings().addAll(List.of(targetPortWithLocal, targetPortDefaultLocal));

            final TargetEnvironment env = request.prepareEnvironment(TargetProgressIndicator.EMPTY);
            Assertions.assertEquals(Platform.UNIX, env.getTargetPlatform().getPlatform());

            // Bind-mounted upload volume
            final TargetEnvironment.UploadableVolume projectVolume = env.getUploadVolumes().get(projectUpload);
            Assertions.assertNotNull(projectVolume);
            Assertions.assertEquals(projectDir, projectVolume.getLocalRoot());
            Assertions.assertEquals("/var/www/html", projectVolume.getTargetRoot());
            Assertions.assertEquals("/var/www/html/package.json", projectVolume.resolveTargetPath("package.json"));
            projectVolume.upload("package.json", TargetProgressIndicator.EMPTY);

            // External cacheable upload volume (dir + single file)
            final TargetEnvironment.UploadableVolume helperVolume = env.getUploadVolumes().get(helperUpload);
            Assertions.assertNotNull(helperVolume);
            Assertions.assertEquals(externalDir, helperVolume.getLocalRoot());
            Assertions.assertTrue(helperVolume.getTargetRoot().startsWith("/tmp/.ddev-intellij-uploads/"));
            helperVolume.upload(".", TargetProgressIndicator.EMPTY);
            Mockito.verify(executor).uploadDirectory(Mockito.eq("web"), Mockito.eq(externalDir), Mockito.eq(helperVolume.getTargetRoot()), Mockito.notNull());
            helperVolume.upload("tool.js", TargetProgressIndicator.EMPTY);
            Mockito.verify(executor).uploadFile(Mockito.eq("web"), Mockito.any(), Mockito.eq(helperVolume.getTargetRoot() + "/tool.js"));

            // Non-cacheable upload volume removed at shutdown
            final TargetEnvironment.UploadableVolume removableVolume = env.getUploadVolumes().get(removableUpload);
            Assertions.assertNotNull(removableVolume);
            removableVolume.upload("", TargetProgressIndicator.EMPTY);
            Mockito.verify(executor).uploadDirectory(Mockito.eq("web"), Mockito.eq(externalDir), Mockito.eq(removableVolume.getTargetRoot()), Mockito.isNull());

            // Bind-mounted download volume
            final TargetEnvironment.DownloadableVolume bindDl = env.getDownloadVolumes().get(projectDownload);
            Assertions.assertNotNull(bindDl);
            Assertions.assertEquals(projectDir, bindDl.getLocalRoot());
            Assertions.assertEquals("/var/www/html", bindDl.getTargetRoot());
            Assertions.assertEquals("/var/www/html/out.xml", bindDl.resolveTargetPath("out.xml"));
            bindDl.download("out.xml", new EmptyProgressIndicator());

            // External download volume (dir + single file)
            final TargetEnvironment.DownloadableVolume extDl = env.getDownloadVolumes().get(externalDownload);
            Assertions.assertNotNull(extDl);
            Assertions.assertEquals(downloadDir, extDl.getLocalRoot());
            extDl.download(".", new EmptyProgressIndicator());
            Mockito.verify(executor).downloadDirectory(Mockito.eq("web"), Mockito.eq(extDl.getTargetRoot()), Mockito.eq(downloadDir));
            extDl.download("sub/result.txt", new EmptyProgressIndicator());
            Assertions.assertEquals("downloaded", Files.readString(downloadDir.resolve("sub/result.txt"), StandardCharsets.UTF_8));

            // Null local root download volume uses persistent target path
            final TargetEnvironment.DownloadableVolume nullDl = env.getDownloadVolumes().get(nullLocalDownload);
            Assertions.assertNotNull(nullDl);
            Assertions.assertEquals("/tmp/custom-dl", nullDl.getTargetRoot());

            // Port bindings
            final ResolvedPortBinding resolvedLocal = env.getLocalPortBindings().get(localPort);
            Assertions.assertNotNull(resolvedLocal);
            Assertions.assertEquals("host.docker.internal", resolvedLocal.getTargetEndpoint().getHost());
            Assertions.assertEquals(9229, resolvedLocal.getTargetEndpoint().getPort());

            final ResolvedPortBinding resolvedTarget1 = env.getTargetPortBindings().get(targetPortWithLocal);
            Assertions.assertNotNull(resolvedTarget1);
            Assertions.assertEquals(8080, resolvedTarget1.getLocalEndpoint().getPort());
            Assertions.assertEquals(3000, resolvedTarget1.getTargetEndpoint().getPort());

            final ResolvedPortBinding resolvedTarget2 = env.getTargetPortBindings().get(targetPortDefaultLocal);
            Assertions.assertNotNull(resolvedTarget2);
            Assertions.assertEquals(4000, resolvedTarget2.getLocalEndpoint().getPort());

            // createProcess: empty command fails, valid command executes with explicit & default workdir
            final TargetedCommandLine emptyCmd = Mockito.mock(TargetedCommandLine.class);
            Mockito.when(emptyCmd.collectCommandsSynchronously()).thenReturn(List.of());
            Assertions.assertThrows(ExecutionException.class, () -> env.createProcess(emptyCmd, new EmptyProgressIndicator()));

            final TargetedCommandLineBuilder cmdBuilder = new TargetedCommandLineBuilder(request);
            cmdBuilder.setExePath("node");
            cmdBuilder.addParameter("-v");
            cmdBuilder.addEnvironmentVariable("NODE_ENV", "test");
            Assertions.assertSame(mockProcess, env.createProcess(cmdBuilder.build(), new EmptyProgressIndicator()));
            Mockito.verify(executor).startExecProcess("web", "/var/www/html", Map.of("NODE_ENV", "test"), "node", List.of("-v"));

            cmdBuilder.setWorkingDirectory("/var/www/html/sub");
            Assertions.assertSame(mockProcess, env.createProcess(cmdBuilder.build(), new EmptyProgressIndicator()));
            Mockito.verify(executor).startExecProcess("web", "/var/www/html/sub", Map.of("NODE_ENV", "test"), "node", List.of("-v"));

            // Upload / download ExecutionException is wrapped as IOException
            Mockito.doThrow(new ExecutionException("boom")).when(executor).uploadFile(Mockito.anyString(), Mockito.any(), Mockito.anyString());
            Assertions.assertThrows(IOException.class, () -> helperVolume.upload("tool.js", TargetProgressIndicator.EMPTY));
            Mockito.doThrow(new ExecutionException("boom")).when(executor).downloadDirectory(Mockito.anyString(), Mockito.anyString(), Mockito.any());
            Assertions.assertThrows(IOException.class, () -> extDl.download("", new EmptyProgressIndicator()));

            // Shutdown removes temporary uploads and swallows cleanup failures
            Mockito.doThrow(new ExecutionException("ignore")).when(executor).deleteRemotePath(Mockito.eq("web"), Mockito.anyString());
            env.shutdown();
            Mockito.verify(executor).deleteRemotePath("web", removableVolume.getTargetRoot());
        } finally {
            try (var walk = Files.walk(sandbox)) {
                walk.sorted((a, b) -> b.compareTo(a)).forEach(p -> p.toFile().delete());
            }
        }
    }

    @Test
    void helperMethodsResolvePathsAndHashes() {
        final Path local = Path.of("/tmp/sample");
        Assertions.assertEquals("/fixed", DdevTargetEnvironment.resolveTargetRoot(new TargetEnvironment.TargetPath.Persistent("/fixed"), "/def", local));
        Assertions.assertTrue(DdevTargetEnvironment.resolveTargetRoot(new TargetEnvironment.TargetPath.Temporary("hint", null, "/custom"), "/def", local).startsWith("/custom/"));
        Assertions.assertTrue(DdevTargetEnvironment.resolveTargetRoot(new TargetEnvironment.TargetPath.Temporary(), "/def", local).startsWith("/def/"));

        Assertions.assertEquals("/base", DdevTargetEnvironment.joinUnixPath("/base", null));
        Assertions.assertEquals("/base", DdevTargetEnvironment.joinUnixPath("/base", ""));
        Assertions.assertEquals("/base", DdevTargetEnvironment.joinUnixPath("/base", "."));
        Assertions.assertEquals("/base/sub/file", DdevTargetEnvironment.joinUnixPath("/base/", "/sub/file"));
        Assertions.assertEquals("/base/sub/file", DdevTargetEnvironment.joinUnixPath("/base", "sub/file"));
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

    private static List<JBTextField> findTextFields(Component component) {
        final List<JBTextField> result = new ArrayList<>();
        if (component instanceof JBTextField field) {
            result.add(field);
        } else if (component instanceof Container container) {
            for (Component child : container.getComponents()) {
                result.addAll(findTextFields(child));
            }
        }
        return result;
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
