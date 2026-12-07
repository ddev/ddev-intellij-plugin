package de.php_perfect.intellij.ddev.node;

import com.intellij.javascript.nodejs.interpreter.NodeJsInterpreterManager;
import com.intellij.javascript.nodejs.interpreter.NodeJsInterpreterRef;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.jetbrains.nodejs.remote.NodeJSRemoteSdkAdditionalData;
import com.jetbrains.nodejs.remote.NodeRemoteInterpreters;
import de.php_perfect.intellij.ddev.index.ManagedConfigurationIndex;
import de.php_perfect.intellij.ddev.remote.DdevCredentialsHolder;
import de.php_perfect.intellij.ddev.remote.DdevCredentialsType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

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

    private void removeRemoteInterpreters() {
        final NodeRemoteInterpreters remoteInterpreters = NodeRemoteInterpreters.getInstance();
        for (NodeJSRemoteSdkAdditionalData sdkData : List.copyOf(remoteInterpreters.getInterpreters())) {
            remoteInterpreters.delete(sdkData.getSdkId());
        }
    }
}
