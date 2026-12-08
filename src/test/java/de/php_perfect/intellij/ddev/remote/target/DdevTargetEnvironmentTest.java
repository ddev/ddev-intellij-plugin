package de.php_perfect.intellij.ddev.remote.target;

import com.intellij.execution.CantRunException;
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
import com.intellij.openapi.project.Project;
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

        final Project noBaseProject = Mockito.mock(Project.class);
        Mockito.when(noBaseProject.getBasePath()).thenReturn(null);
        Assertions.assertNotNull(factory.createTargetRunSetup(noBaseProject, sdkData, NodeTargetRunOptions.of(false, null), credentials));
        Mockito.when(noBaseProject.getBasePath()).thenReturn("   ");
        Assertions.assertNotNull(factory.createTargetRunSetup(noBaseProject, sdkData, NodeTargetRunOptions.of(false, null), credentials));
    }

    @Test
    void configurationManagesStateDefaultsAndEquality() {
        final DdevTargetEnvironmentType type = new DdevTargetEnvironmentType();
        final DdevTargetEnvironmentConfiguration def = type.createDefaultConfig();
        Assertions.assertEquals("", def.getProjectName());
        Assertions.assertEquals("web", def.getServiceName());
        Assertions.assertEquals(DdevPathMappingsProvider.CONTAINER_PROJECT_ROOT, def.getProjectRootOnTarget());

        final DdevTargetEnvironmentConfiguration config = new DdevTargetEnvironmentConfiguration("app", "   ");
        Assertions.assertEquals("web", config.getServiceName());
        config.setServiceName("   ");
        Assertions.assertEquals("web", config.getServiceName());
        config.setServiceName("worker");
        Assertions.assertEquals("worker", config.getServiceName());
        config.setProjectRootOnTarget("   ");
        Assertions.assertEquals(DdevPathMappingsProvider.CONTAINER_PROJECT_ROOT, config.getProjectRootOnTarget());
        config.setProjectRootOnTarget("/srv/app");
        Assertions.assertEquals("/srv/app", config.getProjectRootOnTarget());

        final DdevTargetEnvironmentConfiguration copy = type.duplicateConfig(config);
        final Object differentType = new Object();
        final boolean equalsNull = config.equals(null);
        Assertions.assertEquals(config, copy);
        Assertions.assertEquals(config.hashCode(), copy.hashCode());
        Assertions.assertFalse(equalsNull);
        Assertions.assertNotEquals(differentType, config);

        copy.setProjectName("other");
        Assertions.assertNotEquals(copy, config);

        final DdevTargetEnvironmentConfiguration diffService = new DdevTargetEnvironmentConfiguration("app", "db");
        diffService.setProjectRootOnTarget("/srv/app");
        Assertions.assertNotEquals(diffService, config);

        final DdevTargetEnvironmentConfiguration diffRoot = new DdevTargetEnvironmentConfiguration("app", "worker");
        diffRoot.setProjectRootOnTarget("/other/root");
        Assertions.assertNotEquals(diffRoot, config);
    }

    @Test
    void typeCreatesSerializerConfigurableAndValidatesNullProject() throws Exception {
        final DdevTargetEnvironmentType type = new DdevTargetEnvironmentType();
        Assertions.assertEquals("DDEV", type.getDisplayName());
        Assertions.assertNotNull(type.getIcon());

        final DdevTargetEnvironmentConfiguration config = new DdevTargetEnvironmentConfiguration("app", "worker");
        Assertions.assertSame(config, type.createSerializer(config));

        final Configurable configurable = type.createConfigurable(this.getProject(), config, null, null);
        Assertions.assertEquals("DDEV", configurable.getDisplayName());
        Assertions.assertFalse(configurable.isModified());
        configurable.apply();
        configurable.reset();
        final JComponent panel = configurable.createComponent();
        Assertions.assertNotNull(panel);
        Assertions.assertFalse(configurable.isModified());

        final List<JBTextField> fields = findTextFields(panel);
        Assertions.assertEquals(2, fields.size());
        fields.get(1).setText("db");
        Assertions.assertTrue(configurable.isModified());
        configurable.reset();
        Assertions.assertFalse(configurable.isModified());

        fields.get(0).setText("renamed-app");
        fields.get(1).setText("db");
        Assertions.assertTrue(configurable.isModified());
        configurable.apply();
        Assertions.assertEquals("renamed-app", config.getProjectName());
        Assertions.assertEquals("db", config.getServiceName());
        Assertions.assertFalse(configurable.isModified());

        final TargetEnvironmentRequest nullProjectReq = type.createEnvironmentRequest(null, config);
        Assertions.assertThrows(ExecutionException.class, () -> nullProjectReq.prepareEnvironment(TargetProgressIndicator.EMPTY));
    }

    @Test
    void requestDuplicatesConfigurationAndReportsUnixPlatform() {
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
    void prepareEnvironmentMapsUploadVolumes() throws Exception {
        final String basePath = this.getProject().getBasePath();
        Assertions.assertNotNull(basePath);
        final Path projectDir = Path.of(basePath);
        final DdevContainerExecutor executor = mockExecutorForProject(projectDir);

        final Path sandbox = Files.createTempDirectory("ddev-target-up-test");
        try {
            final Path externalDir = sandbox.resolve("helper-dir");
            Files.createDirectories(externalDir);
            Files.writeString(externalDir.resolve("tool.js"), "console.log(1);", StandardCharsets.UTF_8);

            final DdevTargetEnvironmentRequest request = new DdevTargetEnvironmentRequest(
                    this.getProject(),
                    new DdevTargetEnvironmentConfiguration("my-app", "web")
            );

            final TargetEnvironment.UploadRoot projectUpload = new TargetEnvironment.UploadRoot(projectDir, new TargetEnvironment.TargetPath.Temporary());
            final TargetEnvironment.UploadRoot helperUpload = new TargetEnvironment.UploadRoot(externalDir, new TargetEnvironment.TargetPath.Temporary());
            final TargetEnvironment.UploadRoot removableUpload = new TargetEnvironment.UploadRoot(externalDir, new TargetEnvironment.TargetPath.Temporary(), true);
            request.getUploadVolumes().addAll(List.of(projectUpload, helperUpload, removableUpload));

            final TargetEnvironment env = request.prepareEnvironment(TargetProgressIndicator.EMPTY);

            final TargetEnvironment.UploadableVolume projectVolume = env.getUploadVolumes().get(projectUpload);
            Assertions.assertNotNull(projectVolume);
            Assertions.assertEquals(projectDir, projectVolume.getLocalRoot());
            Assertions.assertEquals("/var/www/html", projectVolume.getTargetRoot());
            Assertions.assertEquals("/var/www/html/package.json", projectVolume.resolveTargetPath("package.json"));
            projectVolume.upload("package.json", TargetProgressIndicator.EMPTY);

            final TargetEnvironment.UploadableVolume helperVolume = env.getUploadVolumes().get(helperUpload);
            Assertions.assertNotNull(helperVolume);
            Assertions.assertEquals(externalDir, helperVolume.getLocalRoot());
            Assertions.assertTrue(helperVolume.getTargetRoot().startsWith("/tmp/.ddev-intellij-uploads/"));
            helperVolume.upload(".", TargetProgressIndicator.EMPTY);
            Mockito.verify(executor).uploadDirectory(Mockito.eq("web"), Mockito.eq(externalDir), Mockito.eq(helperVolume.getTargetRoot()), Mockito.notNull());
            helperVolume.upload("tool.js", TargetProgressIndicator.EMPTY);
            Mockito.verify(executor).uploadFile(Mockito.eq("web"), Mockito.any(), Mockito.eq(helperVolume.getTargetRoot() + "/tool.js"));

            final TargetEnvironment.UploadableVolume removableVolume = env.getUploadVolumes().get(removableUpload);
            Assertions.assertNotNull(removableVolume);
            removableVolume.upload("", TargetProgressIndicator.EMPTY);
            removableVolume.upload("missing-file.txt", TargetProgressIndicator.EMPTY);
            Mockito.verify(executor).uploadDirectory(Mockito.eq("web"), Mockito.eq(externalDir), Mockito.eq(removableVolume.getTargetRoot()), Mockito.isNull());

            Mockito.doThrow(new ExecutionException("boom")).when(executor).uploadFile(Mockito.anyString(), Mockito.any(), Mockito.anyString());
            Assertions.assertThrows(IOException.class, () -> helperVolume.upload("tool.js", TargetProgressIndicator.EMPTY));
        } finally {
            deleteRecursively(sandbox);
        }
    }

    @Test
    void prepareEnvironmentMapsDownloadVolumes() throws Exception {
        final String basePath = this.getProject().getBasePath();
        Assertions.assertNotNull(basePath);
        final Path projectDir = Path.of(basePath);
        final DdevContainerExecutor executor = mockExecutorForProject(projectDir);
        Mockito.when(executor.downloadFile(Mockito.eq("web"), Mockito.anyString()))
                .thenReturn("downloaded".getBytes(StandardCharsets.UTF_8));

        final Path sandbox = Files.createTempDirectory("ddev-target-dl-test");
        try {
            final Path downloadDir = sandbox.resolve("downloads");
            Files.createDirectories(downloadDir);

            final DdevTargetEnvironmentRequest request = new DdevTargetEnvironmentRequest(
                    this.getProject(),
                    new DdevTargetEnvironmentConfiguration("my-app", "web")
            );

            final TargetEnvironment.DownloadRoot projectDownload = new TargetEnvironment.DownloadRoot(projectDir, new TargetEnvironment.TargetPath.Temporary());
            final TargetEnvironment.DownloadRoot externalDownload = new TargetEnvironment.DownloadRoot(downloadDir, new TargetEnvironment.TargetPath.Temporary());
            final TargetEnvironment.DownloadRoot nullLocalDownload = new TargetEnvironment.DownloadRoot(null, new TargetEnvironment.TargetPath.Persistent("/tmp/custom-dl"));
            request.getDownloadVolumes().addAll(List.of(projectDownload, externalDownload, nullLocalDownload));

            final TargetEnvironment env = request.prepareEnvironment(TargetProgressIndicator.EMPTY);

            final TargetEnvironment.DownloadableVolume bindDl = env.getDownloadVolumes().get(projectDownload);
            Assertions.assertNotNull(bindDl);
            Assertions.assertEquals(projectDir, bindDl.getLocalRoot());
            Assertions.assertEquals("/var/www/html", bindDl.getTargetRoot());
            Assertions.assertEquals("/var/www/html/out.xml", bindDl.resolveTargetPath("out.xml"));
            bindDl.download("out.xml", new EmptyProgressIndicator());

            final TargetEnvironment.DownloadableVolume extDl = env.getDownloadVolumes().get(externalDownload);
            Assertions.assertNotNull(extDl);
            Assertions.assertEquals(downloadDir, extDl.getLocalRoot());
            extDl.download(".", new EmptyProgressIndicator());
            Mockito.verify(executor).downloadDirectory("web", extDl.getTargetRoot(), downloadDir);
            extDl.download("sub/result.txt", new EmptyProgressIndicator());
            Assertions.assertEquals("downloaded", Files.readString(downloadDir.resolve("sub/result.txt"), StandardCharsets.UTF_8));

            final Path existingSubDir = downloadDir.resolve("existing-dir");
            Files.createDirectories(existingSubDir);
            extDl.download("existing-dir", new EmptyProgressIndicator());
            Mockito.verify(executor).downloadDirectory("web", extDl.getTargetRoot() + "/existing-dir", existingSubDir);

            final TargetEnvironment.DownloadableVolume nullDl = env.getDownloadVolumes().get(nullLocalDownload);
            Assertions.assertNotNull(nullDl);
            Assertions.assertEquals("/tmp/custom-dl", nullDl.getTargetRoot());

            Mockito.doThrow(new ExecutionException("boom")).when(executor).downloadDirectory(Mockito.anyString(), Mockito.anyString(), Mockito.any());
            Assertions.assertThrows(IOException.class, () -> extDl.download("", new EmptyProgressIndicator()));
        } finally {
            deleteRecursively(sandbox);
        }
    }

    @Test
    void prepareEnvironmentMapsPortsRunsProcessesAndCleansUpOnShutdown() throws Exception {
        final String basePath = this.getProject().getBasePath();
        Assertions.assertNotNull(basePath);
        final Path projectDir = Path.of(basePath);
        final DdevContainerExecutor executor = mockExecutorForProject(projectDir);
        final Process mockProcess = Mockito.mock(Process.class);
        Mockito.when(executor.startExecProcess(
                Mockito.anyString(),
                Mockito.anyString(),
                Mockito.anyMap(),
                Mockito.anyString(),
                Mockito.anyList()
        )).thenReturn(mockProcess);

        final Path sandbox = Files.createTempDirectory("ddev-target-proc-test");
        try {
            final Path externalDir = sandbox.resolve("removable");
            Files.createDirectories(externalDir);

            final DdevTargetEnvironmentRequest request = new DdevTargetEnvironmentRequest(
                    this.getProject(),
                    new DdevTargetEnvironmentConfiguration("my-app", "web")
            );

            final TargetEnvironment.UploadRoot removableUpload = new TargetEnvironment.UploadRoot(externalDir, new TargetEnvironment.TargetPath.Temporary(), true);
            final TargetEnvironment.LocalPortBinding localPort = new TargetEnvironment.LocalPortBinding(9229, null);
            final TargetEnvironment.TargetPortBinding targetPortWithLocal = new TargetEnvironment.TargetPortBinding(8080, 3000);
            final TargetEnvironment.TargetPortBinding targetPortDefaultLocal = new TargetEnvironment.TargetPortBinding(null, 4000);

            request.getUploadVolumes().add(removableUpload);
            request.getLocalPortBindings().add(localPort);
            request.getTargetPortBindings().addAll(List.of(targetPortWithLocal, targetPortDefaultLocal));

            final TargetEnvironment env = request.prepareEnvironment(TargetProgressIndicator.EMPTY);
            Assertions.assertEquals(Platform.UNIX, env.getTargetPlatform().getPlatform());

            final ResolvedPortBinding resolvedLocal = env.getLocalPortBindings().get(localPort);
            Assertions.assertNotNull(resolvedLocal);
            Assertions.assertEquals("host.docker.internal", resolvedLocal.getTargetEndpoint().getHost());
            Assertions.assertEquals(9229, resolvedLocal.getTargetEndpoint().getPort());

            final ResolvedPortBinding resolvedTarget1 = env.getTargetPortBindings().get(targetPortWithLocal);
            Assertions.assertNotNull(resolvedTarget1);
            Assertions.assertEquals("127.0.0.1", resolvedTarget1.getLocalEndpoint().getHost());
            Assertions.assertTrue(resolvedTarget1.getLocalEndpoint().getPort() > 0);
            Assertions.assertEquals("127.0.0.1", resolvedTarget1.getTargetEndpoint().getHost());
            Assertions.assertEquals(3000, resolvedTarget1.getTargetEndpoint().getPort());

            final ResolvedPortBinding resolvedTarget2 = env.getTargetPortBindings().get(targetPortDefaultLocal);
            Assertions.assertNotNull(resolvedTarget2);
            Assertions.assertEquals("127.0.0.1", resolvedTarget2.getLocalEndpoint().getHost());
            Assertions.assertTrue(resolvedTarget2.getLocalEndpoint().getPort() > 0);
            Assertions.assertEquals(4000, resolvedTarget2.getTargetEndpoint().getPort());

            final TargetedCommandLine emptyCmd = Mockito.mock(TargetedCommandLine.class);
            Mockito.when(emptyCmd.collectCommandsSynchronously()).thenReturn(List.of());
            Assertions.assertThrows(ExecutionException.class, () -> env.createProcess(emptyCmd, new EmptyProgressIndicator()));

            final TargetedCommandLineBuilder cmdBuilder = new TargetedCommandLineBuilder(request);
            cmdBuilder.setExePath("node");
            cmdBuilder.addParameter("-v");
            cmdBuilder.addEnvironmentVariable("NODE_ENV", "test");
            Assertions.assertSame(mockProcess, env.createProcess(cmdBuilder.build(), new EmptyProgressIndicator()));
            Mockito.verify(executor).startExecProcess("web", "/var/www/html", Map.of("NODE_ENV", "test"), "node", List.of("-v"));

            cmdBuilder.setWorkingDirectory("   ");
            Assertions.assertSame(mockProcess, env.createProcess(cmdBuilder.build(), new EmptyProgressIndicator()));
            cmdBuilder.setWorkingDirectory("/var/www/html/sub");
            Assertions.assertSame(mockProcess, env.createProcess(cmdBuilder.build(), new EmptyProgressIndicator()));
            Mockito.verify(executor).startExecProcess("web", "/var/www/html/sub", Map.of("NODE_ENV", "test"), "node", List.of("-v"));

            final TargetEnvironment.UploadableVolume removableVolume = env.getUploadVolumes().get(removableUpload);
            Assertions.assertNotNull(removableVolume);
            env.shutdown();
            Mockito.verify(executor).deleteRemotePath("web", removableVolume.getTargetRoot());

            Mockito.doThrow(new ExecutionException("ignore")).when(executor).deleteRemotePath(Mockito.eq("web"), Mockito.anyString());
            env.shutdown();
        } finally {
            deleteRecursively(sandbox);
        }
    }

    @Test
    void shutdownSkipsEmptyAndExternalPersistentPaths() throws ExecutionException {
        final String basePath = this.getProject().getBasePath();
        Assertions.assertNotNull(basePath);
        final DdevContainerExecutor executor = mockExecutorForProject(Path.of(basePath));

        final DdevTargetEnvironmentRequest emptyRequest = new DdevTargetEnvironmentRequest(
                this.getProject(),
                new DdevTargetEnvironmentConfiguration("my-app", "web")
        );
        emptyRequest.prepareEnvironment(TargetProgressIndicator.EMPTY).shutdown();

        final DdevTargetEnvironmentRequest persistentRequest = new DdevTargetEnvironmentRequest(
                this.getProject(),
                new DdevTargetEnvironmentConfiguration("my-app", "web")
        );
        persistentRequest.getUploadVolumes().add(new TargetEnvironment.UploadRoot(
                Path.of("/opt/persistent-dir"),
                new TargetEnvironment.TargetPath.Persistent("/opt/custom-target"),
                true
        ));
        persistentRequest.prepareEnvironment(TargetProgressIndicator.EMPTY).shutdown();
        Mockito.verify(executor, Mockito.never()).deleteRemotePath(Mockito.anyString(), Mockito.anyString());
    }

    @Test
    void helperMethodsResolvePathsAndHashes() {
        final Path local = Path.of("/tmp/sample");
        Assertions.assertEquals("/fixed", DdevTargetEnvironment.resolveTargetRoot(new TargetEnvironment.TargetPath.Persistent("/fixed"), "/def", local));
        Assertions.assertTrue(DdevTargetEnvironment.resolveTargetRoot(new TargetEnvironment.TargetPath.Persistent("   "), "/def", local).startsWith("/def/"));
        Assertions.assertTrue(DdevTargetEnvironment.resolveTargetRoot(new TargetEnvironment.TargetPath.Temporary("hint", null, "/custom"), "/def", local).startsWith("/custom/"));
        Assertions.assertTrue(DdevTargetEnvironment.resolveTargetRoot(new TargetEnvironment.TargetPath.Temporary("hint", null, "   "), "/def", local).startsWith("/def/"));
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

        final ExecutionException ex = Assertions.assertThrows(ExecutionException.class, () -> request.prepareEnvironment(TargetProgressIndicator.EMPTY));
        Assertions.assertTrue(ex.getMessage().endsWith("."));
        Assertions.assertFalse(ex.getMessage().endsWith(".."));

        Assertions.assertEquals("msg.", DdevTargetEnvironment.withTrailingPeriod(new CantRunException("msg")).getMessage());
        Assertions.assertEquals("msg.", DdevTargetEnvironment.withTrailingPeriod(new CantRunException("msg.")).getMessage());
        final CantRunException blank = new CantRunException("  ");
        Assertions.assertSame(blank, DdevTargetEnvironment.withTrailingPeriod(blank));
        final CantRunException nullMsg = new CantRunException(null);
        Assertions.assertSame(nullMsg, DdevTargetEnvironment.withTrailingPeriod(nullMsg));
    }

    private DdevContainerExecutor mockExecutorForProject(Path projectDir) throws ExecutionException {
        final DdevContainerExecutor executor = Mockito.mock(DdevContainerExecutor.class);
        Mockito.when(executor.requireRunningDdevBinary()).thenReturn("/usr/bin/ddev");
        Mockito.when(executor.translateToRemotePath(projectDir.toString())).thenReturn("/var/www/html");
        ServiceContainerUtil.replaceService(this.getProject(), DdevContainerExecutor.class, executor, this.getTestRootDisposable());
        return executor;
    }

    private static void deleteRecursively(Path dir) throws IOException {
        if (!Files.exists(dir)) {
            return;
        }
        try (var walk = Files.walk(dir)) {
            walk.sorted((a, b) -> b.compareTo(a)).forEach(p -> p.toFile().delete());
        }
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
