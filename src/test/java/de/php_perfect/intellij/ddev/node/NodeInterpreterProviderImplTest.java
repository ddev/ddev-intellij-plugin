package de.php_perfect.intellij.ddev.node;

import com.intellij.execution.ExecutionException;
import com.intellij.execution.process.ProcessOutput;
import com.intellij.javascript.nodejs.interpreter.NodeJsInterpreterManager;
import com.intellij.javascript.nodejs.interpreter.NodeJsInterpreterRef;
import com.intellij.testFramework.ServiceContainerUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.jetbrains.nodejs.remote.NodeJSRemoteSdkAdditionalData;
import com.jetbrains.nodejs.remote.NodeRemoteInterpreters;
import de.php_perfect.intellij.ddev.index.ManagedConfigurationIndex;
import de.php_perfect.intellij.ddev.remote.DdevContainerExecutor;
import de.php_perfect.intellij.ddev.remote.DdevCredentialsHolder;
import de.php_perfect.intellij.ddev.remote.DdevCredentialsType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.List;
import java.util.Map;

final class NodeInterpreterProviderImplTest extends BasePlatformTestCase {
    private NodeJsInterpreterRef originalInterpreterRef;

    @Override
    @BeforeEach
    protected void setUp() throws Exception {
        super.setUp();
        this.originalInterpreterRef = NodeJsInterpreterManager.getInstance(this.getProject()).getInterpreterRef();
        this.removeRemoteInterpreters();
        ManagedConfigurationIndex.getInstance(this.getProject()).remove(NodeInterpreterConfig.class);
    }

    @Override
    @AfterEach
    protected void tearDown() throws Exception {
        try {
            this.removeRemoteInterpreters();
            ManagedConfigurationIndex.getInstance(this.getProject()).remove(NodeInterpreterConfig.class);
            NodeJsInterpreterManager.getInstance(this.getProject()).setInterpreterRef(this.originalInterpreterRef);
        } finally {
            super.tearDown();
        }
    }

    @Test
    void createsDdevRemoteInterpreter() {
        new NodeInterpreterProviderImpl(this.getProject()).configureNodeInterpreter(new NodeInterpreterConfig("acol", "node"));

        final List<NodeJSRemoteSdkAdditionalData> interpreters = NodeRemoteInterpreters.getInstance().getInterpreters();
        Assertions.assertEquals(1, interpreters.size());

        final NodeJSRemoteSdkAdditionalData sdkData = interpreters.get(0);
        Assertions.assertEquals("node", sdkData.getInterpreterPath());
        Assertions.assertEquals(NodeInterpreterProviderImpl.NODEJS_HELPERS_PATH, sdkData.getHelpersPath());

        final Object credentials = sdkData.connectionCredentials().getCredentials();
        Assertions.assertInstanceOf(DdevCredentialsHolder.class, credentials);
        Assertions.assertEquals(new DdevCredentialsHolder("acol"), credentials);
        Assertions.assertSame(DdevCredentialsType.getInstance(), sdkData.getRemoteConnectionType());

        Assertions.assertEquals("dbst://ddev/acol/node", sdkData.getSdkId());
        Assertions.assertEquals(sdkData.getSdkId(), NodeJsInterpreterManager.getInstance(this.getProject()).getInterpreterRef().getReferenceName());
        Assertions.assertNotNull(NodeJsInterpreterManager.getInstance(this.getProject()).getInterpreter());
    }

    @Test
    void supportsMultipleProjectsInSharedNodeRemoteInterpreters() {
        final NodeJSRemoteSdkAdditionalData otherProjectSdk = new NodeJSRemoteSdkAdditionalData("node");
        otherProjectSdk.setCredentials(DdevCredentialsType.getInstance().getCredentialsKey(), new DdevCredentialsHolder("other-project"));
        NodeRemoteInterpreters.getInstance().add(otherProjectSdk);

        new NodeInterpreterProviderImpl(this.getProject()).configureNodeInterpreter(new NodeInterpreterConfig("acol", "node"));

        final List<NodeJSRemoteSdkAdditionalData> interpreters = NodeRemoteInterpreters.getInstance().getInterpreters();
        Assertions.assertEquals(2, interpreters.size());
        Assertions.assertTrue(NodeJsInterpreterManager.getInstance(this.getProject()).getInterpreterRef().getReferenceName().contains("acol"));
    }

    @Test
    void changedConfigurationUpdatesManagedInterpreter() {
        final NodeInterpreterProviderImpl provider = new NodeInterpreterProviderImpl(this.getProject());
        provider.configureNodeInterpreter(new NodeInterpreterConfig("acol", "node"));
        provider.configureNodeInterpreter(new NodeInterpreterConfig("acol", "/usr/local/bin/node"));

        final List<NodeJSRemoteSdkAdditionalData> interpreters = NodeRemoteInterpreters.getInstance().getInterpreters();
        Assertions.assertEquals(1, interpreters.size());
        Assertions.assertEquals("/usr/local/bin/node", interpreters.get(0).getInterpreterPath());
        Assertions.assertEquals(
                interpreters.get(0).getSdkId(),
                NodeJsInterpreterManager.getInstance(this.getProject()).getInterpreterRef().getReferenceName()
        );
    }

    @Test
    void switchesProjectWhenCurrentInterpreterIsUnsetOrBroken() {
        final NodeInterpreterProviderImpl provider = new NodeInterpreterProviderImpl(this.getProject());
        final NodeInterpreterConfig config = new NodeInterpreterConfig("acol", "node");
        provider.configureNodeInterpreter(config);

        final NodeJsInterpreterManager manager = NodeJsInterpreterManager.getInstance(this.getProject());
        manager.setInterpreterRef(NodeJsInterpreterRef.create("nonexistent://broken"));

        provider.configureNodeInterpreter(config);

        Assertions.assertEquals("dbst://ddev/acol/node", manager.getInterpreterRef().getReferenceName());
        Assertions.assertNotNull(manager.getInterpreter());
    }

    @Test
    void detectsNodeVersionFromRunningContainer() throws ExecutionException {
        final DdevContainerExecutor executor = Mockito.mock(DdevContainerExecutor.class);
        Mockito.when(executor.executeAndCapture("web", "/var/www/html", Map.of(), "node", List.of("-v")))
                .thenReturn(new ProcessOutput("v22.14.0\n", "", 0, false, false));
        ServiceContainerUtil.replaceService(this.getProject(), DdevContainerExecutor.class, executor, this.getTestRootDisposable());

        new NodeInterpreterProviderImpl(this.getProject()).configureNodeInterpreter(new NodeInterpreterConfig("acol", "node"));

        final NodeJSRemoteSdkAdditionalData sdkData = NodeRemoteInterpreters.getInstance().getInterpreters().get(0);
        Assertions.assertEquals("22.14.0", sdkData.getVersionString());

        // Blank or non-zero node -v output leaves version null without failing
        Mockito.when(executor.executeAndCapture("web", "/var/www/html", Map.of(), "/usr/bin/node", List.of("-v")))
                .thenReturn(new ProcessOutput("   ", "", 0, false, false));
        new NodeInterpreterProviderImpl(this.getProject()).configureNodeInterpreter(new NodeInterpreterConfig("acol", "/usr/bin/node"));
        Assertions.assertEquals(1, NodeRemoteInterpreters.getInstance().getInterpreters().size());

        Mockito.when(executor.executeAndCapture("web", "/var/www/html", Map.of(), "/opt/node", List.of("-v")))
                .thenReturn(new ProcessOutput("", "err", 1, false, false));
        new NodeInterpreterProviderImpl(this.getProject()).configureNodeInterpreter(new NodeInterpreterConfig("acol", "/opt/node"));
        Assertions.assertEquals(1, NodeRemoteInterpreters.getInstance().getInterpreters().size());
    }

    @Test
    void replacesDuplicateEntryAndMigratesLegacyComposeSelection() {
        final NodeJSRemoteSdkAdditionalData preExisting = new NodeJSRemoteSdkAdditionalData("node");
        preExisting.setCredentials(DdevCredentialsType.getInstance().getCredentialsKey(), new DdevCredentialsHolder("acol"));
        NodeRemoteInterpreters.getInstance().add(preExisting);

        final NodeJsInterpreterManager manager = NodeJsInterpreterManager.getInstance(this.getProject());
        manager.setInterpreterRef(NodeJsInterpreterRef.create("docker-compose://[.ddev/.ddev-docker-compose-full.yaml]:web/node"));

        final NodeInterpreterProviderImpl provider = new NodeInterpreterProviderImpl(this.getProject());
        final NodeInterpreterConfig config = new NodeInterpreterConfig("acol", "node");
        provider.configureNodeInterpreter(config);

        Assertions.assertEquals(1, NodeRemoteInterpreters.getInstance().getInterpreters().size());
        Assertions.assertEquals("dbst://ddev/acol/node", manager.getInterpreterRef().getReferenceName());

        // Up-to-date interpreter with empty ref switches back
        manager.setInterpreterRef(NodeJsInterpreterRef.create(""));
        provider.configureNodeInterpreter(config);
        Assertions.assertEquals("dbst://ddev/acol/node", manager.getInterpreterRef().getReferenceName());
    }

    @Test
    void preservesValidOtherProjectInterpreterWhenUpToDate() {
        final NodeJSRemoteSdkAdditionalData other = new NodeJSRemoteSdkAdditionalData("node");
        other.setCredentials(DdevCredentialsType.getInstance().getCredentialsKey(), new DdevCredentialsHolder("other"));
        NodeRemoteInterpreters.getInstance().add(other);

        final NodeInterpreterProviderImpl provider = new NodeInterpreterProviderImpl(this.getProject());
        final NodeInterpreterConfig config = new NodeInterpreterConfig("acol", "node");
        provider.configureNodeInterpreter(config);

        final NodeJsInterpreterManager manager = NodeJsInterpreterManager.getInstance(this.getProject());
        manager.setInterpreterRef(NodeJsInterpreterRef.create(other.getSdkId()));

        provider.configureNodeInterpreter(config);
        Assertions.assertEquals(other.getSdkId(), manager.getInterpreterRef().getReferenceName());

        // Even when config changes, explicit valid non-DDEV-managed selection is preserved
        provider.configureNodeInterpreter(new NodeInterpreterConfig("acol", "/usr/bin/node"));
        Assertions.assertEquals(other.getSdkId(), manager.getInterpreterRef().getReferenceName());
    }

    private void removeRemoteInterpreters() {
        final NodeRemoteInterpreters remoteInterpreters = NodeRemoteInterpreters.getInstance();
        for (NodeJSRemoteSdkAdditionalData sdkData : List.copyOf(remoteInterpreters.getInterpreters())) {
            remoteInterpreters.delete(sdkData.getSdkId());
        }
    }

    @Test
    void nodeRefreshRetainsExtraMount() {
        final var provider = new NodeInterpreterProviderImpl(getProject());
        final var config = new NodeInterpreterConfig("acol", "node");
        provider.configureNodeInterpreter(config);
        final var data = NodeRemoteInterpreters.getInstance().getInterpreters().getFirst();
        data.getPathMappings().addMapping("/workspace/vendor", "/mnt/shared");
        data.getPathMappings().addMapping("/previous/site", "/var/www/html");
        Assertions.assertEquals("/mnt/shared", data.getPathMappings().convertToRemote("/workspace/vendor"));
        provider.configureNodeInterpreter(config);
        final var refreshed = NodeRemoteInterpreters.getInstance().getInterpreters().getFirst();
        Assertions.assertEquals("/mnt/shared", refreshed.getPathMappings().convertToRemote("/workspace/vendor"));
        Assertions.assertEquals("/previous/site", refreshed.getPathMappings().convertToRemote("/previous/site"));
        provider.configureNodeInterpreter(new NodeInterpreterConfig("acol", "/usr/local/bin/node"));
        final var changed = NodeRemoteInterpreters.getInstance().getInterpreters().getFirst();
        Assertions.assertEquals("/mnt/shared", changed.getPathMappings().convertToRemote("/workspace/vendor"));
    }
}
