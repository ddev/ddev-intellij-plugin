package de.php_perfect.intellij.ddev.php.server;

import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.jetbrains.php.config.servers.PhpServer;
import com.jetbrains.php.config.servers.PhpServersWorkspaceStateComponent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.List;
import java.util.Objects;

final class ServerConfigManagerImplTest extends BasePlatformTestCase {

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
    void configure() throws URISyntaxException {
        final ServerConfig serverConfig = new ServerConfig(
                Objects.requireNonNull(this.getProject().getBasePath()),
                "/var/www/html",
                new URI("https://test.ddev.site")
        );

        final ServerConfigManager serverConfigManager = ServerConfigManager.getInstance(this.getProject());
        serverConfigManager.configure(serverConfig);
        // Check server gets replaced
        serverConfigManager.configure(serverConfig);

        this.assertServerConfigMatches(serverConfig);
    }

    @Test
    void skipsWhenPrimaryUrlHasNoHostname() throws URISyntaxException {
        final PhpServersWorkspaceStateComponent stateComponent = PhpServersWorkspaceStateComponent.getInstance(this.getProject());
        final int initialCount = stateComponent.getServers().size();
        final ServerConfig serverConfig = new ServerConfig(
                Objects.requireNonNull(this.getProject().getBasePath()),
                "/var/www/html",
                new URI("")
        );

        ServerConfigManager.getInstance(this.getProject()).configure(serverConfig);

        Assertions.assertEquals(initialCount, stateComponent.getServers().size());
    }

    private void assertServerConfigMatches(ServerConfig serverConfig) {
        final List<PhpServer> servers = PhpServersWorkspaceStateComponent.getInstance(this.getProject()).getServers()
                .stream().filter(server -> "test.ddev.site".equals(server.getName())).toList();

        Assertions.assertEquals(1, servers.size());

        final PhpServer server = servers.get(0);
        Assertions.assertEquals("test.ddev.site", server.getName());
        Assertions.assertEquals("test.ddev.site", server.getHost());

        var mappings = server.getMappings();

        Assertions.assertEquals(1, mappings.size());

        var mapping = mappings.get(0);

        Assertions.assertEquals(serverConfig.localPath(), mapping.getLocalRoot());
        Assertions.assertEquals(serverConfig.remotePathPath(), mapping.getRemoteRoot());
    }
}
