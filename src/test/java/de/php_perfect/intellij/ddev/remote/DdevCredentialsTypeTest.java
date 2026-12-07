package de.php_perfect.intellij.ddev.remote;

import com.intellij.remote.RemoteSdkAdditionalData;
import com.intellij.remote.ext.CannotLoadCredentialsException;
import com.intellij.remote.ext.RemoteCredentialsHandler;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.util.PathMappingSettings;
import com.jetbrains.php.remote.interpreter.PhpRemoteSdkAdditionalData;
import org.jdom.Element;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

final class DdevCredentialsTypeTest extends BasePlatformTestCase {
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
    void extensionIsRegisteredWithPrefix() {
        final DdevCredentialsType type = DdevCredentialsType.getInstance();
        Assertions.assertEquals("DDEV", type.getName());
        Assertions.assertTrue(type.hasPrefix("dbst://"));
        Assertions.assertTrue(type.hasPrefix("dbst://ddev/my-project/"));
        Assertions.assertFalse(type.hasPrefix("docker-compose://foo"));
    }

    @Test
    void handlerRoundTripsXmlCredentials() throws CannotLoadCredentialsException {
        final DdevCredentialsType type = DdevCredentialsType.getInstance();
        final DdevCredentialsHolder original = new DdevCredentialsHolder("my-site", "web");
        final RemoteCredentialsHandler saveHandler = type.getHandler(original);

        Assertions.assertEquals("dbst://ddev/my-site/", saveHandler.getId());
        Assertions.assertEquals("DDEV my-site (php8.3)", saveHandler.getPresentableDetails("php8.3"));

        final Element element = new Element("credentials");
        saveHandler.save(element);

        final DdevCredentialsHolder loaded = type.createCredentials();
        type.getHandler(loaded).load(element);
        Assertions.assertEquals(original, loaded);
    }

    @Test
    void handlerIncludesCustomServiceInId() throws CannotLoadCredentialsException {
        final DdevCredentialsType type = DdevCredentialsType.getInstance();
        final DdevCredentialsHolder original = new DdevCredentialsHolder("my-site", "db");
        final RemoteCredentialsHandler handler = type.getHandler(original);

        Assertions.assertEquals("dbst://ddev/my-site/db/", handler.getId());

        final Element element = new Element("credentials");
        handler.save(element);

        final DdevCredentialsHolder loaded = type.createCredentials();
        type.getHandler(loaded).load(element);
        Assertions.assertEquals("db", loaded.getServiceName());
    }

    @Test
    void handlerRejectsMissingProjectName() {
        final DdevCredentialsType type = DdevCredentialsType.getInstance();
        final RemoteCredentialsHandler handler = type.getHandler(type.createCredentials());

        Assertions.assertThrows(CannotLoadCredentialsException.class, () -> handler.load(null));
        Assertions.assertThrows(CannotLoadCredentialsException.class, () -> handler.load(new Element("credentials")));
    }

    @Test
    void editorValidatesAndSavesCredentials() {
        final DdevCredentialsEditor editor = new DdevCredentialsEditor(this.getProject());
        editor.init(new DdevCredentialsHolder("", "web"));
        Assertions.assertNotNull(editor.validate());

        editor.init(new DdevCredentialsHolder("demo", "web"));
        Assertions.assertNull(editor.validate());

        final DdevCredentialsHolder saved = new DdevCredentialsHolder();
        editor.saveCredentials(saved);
        Assertions.assertEquals("demo", saved.getProjectName());
        Assertions.assertEquals("web", saved.getServiceName());
    }

    @Test
    void pathMappingsProviderMapsProjectRoot() {
        final DdevPathMappingsProvider provider = new DdevPathMappingsProvider();
        final PhpRemoteSdkAdditionalData data = new PhpRemoteSdkAdditionalData("php8.3");
        data.setCredentials(DdevCredentialsType.getInstance().getCredentialsKey(), new DdevCredentialsHolder("demo"));

        Assertions.assertTrue(provider.accepts(data));
        final PathMappingSettings mappings = provider.getPathMappingSettings(this.getProject(), data);
        Assertions.assertEquals(1, mappings.getPathMappings().size());
        Assertions.assertEquals(DdevPathMappingsProvider.CONTAINER_PROJECT_ROOT, mappings.getPathMappings().get(0).getRemoteRoot());
    }
}
