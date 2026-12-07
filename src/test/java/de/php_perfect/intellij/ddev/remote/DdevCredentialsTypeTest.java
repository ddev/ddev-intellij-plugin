package de.php_perfect.intellij.ddev.remote;

import com.intellij.openapi.project.Project;
import com.intellij.remote.RemoteSdkAdditionalData;
import com.intellij.remote.ext.CannotLoadCredentialsException;
import com.intellij.remote.ext.CredentialsLanguageContribution;
import com.intellij.remote.ext.RemoteCredentialsHandler;
import com.intellij.remote.ui.BundleAccessor;
import com.intellij.remote.ui.RemoteSdkEditorForm;
import com.intellij.testFramework.ServiceContainerUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.ui.components.JBTextField;
import com.intellij.util.PathMappingSettings;
import com.jetbrains.php.remote.interpreter.PhpRemoteSdkAdditionalData;
import de.php_perfect.intellij.ddev.cmd.Description;
import de.php_perfect.intellij.ddev.state.DdevStateManager;
import de.php_perfect.intellij.ddev.state.State;
import org.jdom.Element;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.awt.Component;
import java.awt.Container;
import java.util.ArrayList;
import java.util.List;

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
        Assertions.assertEquals(100, type.getWeight());
        Assertions.assertTrue(type.hasPrefix("dbst://"));
        Assertions.assertTrue(type.hasPrefix("dbst://ddev/my-project/"));
        Assertions.assertFalse(type.hasPrefix("docker-compose://foo"));
        Assertions.assertTrue(type.isAvailable(Mockito.mock(CredentialsLanguageContribution.class)));
        Assertions.assertEquals("php", type.getDefaultInterpreterPath(Mockito.mock(BundleAccessor.class)));
        Assertions.assertInstanceOf(
                DdevCredentialsEditor.class,
                type.createEditor(this.getProject(), Mockito.mock(CredentialsLanguageContribution.class), Mockito.mock(RemoteSdkEditorForm.class))
        );
    }

    @Test
    void credentialsHolderDefaultsAndEquality() {
        final DdevCredentialsHolder defaultHolder = new DdevCredentialsHolder();
        Assertions.assertEquals("", defaultHolder.getProjectName());
        Assertions.assertEquals("web", defaultHolder.getServiceName());

        final DdevCredentialsHolder emptyService = new DdevCredentialsHolder("site", "");
        Assertions.assertEquals("web", emptyService.getServiceName());
        emptyService.setServiceName("");
        Assertions.assertEquals("web", emptyService.getServiceName());
        emptyService.setServiceName("worker");
        Assertions.assertEquals("worker", emptyService.getServiceName());

        final DdevCredentialsHolder a = new DdevCredentialsHolder("site", "web");
        final DdevCredentialsHolder b = new DdevCredentialsHolder("site", "web");
        final DdevCredentialsHolder diffProject = new DdevCredentialsHolder("other", "web");
        final DdevCredentialsHolder diffService = new DdevCredentialsHolder("site", "db");

        final Object differentType = new Object();
        final boolean equalsNull = a.equals(null);
        Assertions.assertEquals(a, b);
        Assertions.assertEquals(a.hashCode(), b.hashCode());
        Assertions.assertFalse(equalsNull);
        Assertions.assertNotEquals(differentType, a);
        Assertions.assertNotEquals(diffProject, a);
        Assertions.assertNotEquals(diffService, a);
        Assertions.assertTrue(a.toString().contains("site"));
    }

    @Test
    void handlerRoundTripsXmlCredentials() throws CannotLoadCredentialsException {
        final DdevCredentialsType type = DdevCredentialsType.getInstance();
        final DdevCredentialsHolder original = new DdevCredentialsHolder("my-site", "web");
        final RemoteCredentialsHandler saveHandler = type.getHandler(original);

        Assertions.assertEquals("dbst://ddev/my-site/", saveHandler.getId());
        Assertions.assertEquals("DDEV my-site (php8.3)", saveHandler.getPresentableDetails("php8.3"));
        Assertions.assertEquals("DDEV (php8.3)", type.getHandler(new DdevCredentialsHolder()).getPresentableDetails("php8.3"));

        final Element element = new Element("credentials");
        saveHandler.save(element);

        final DdevCredentialsHolder loaded = type.createCredentials();
        type.getHandler(loaded).load(element);
        Assertions.assertEquals(original, loaded);

        // Missing service attribute falls back to default service
        final Element projectOnly = new Element("credentials");
        projectOnly.setAttribute("DDEV_PROJECT_NAME", "only-name");
        final DdevCredentialsHolder loadedDefault = type.createCredentials();
        type.getHandler(loadedDefault).load(projectOnly);
        Assertions.assertEquals("only-name", loadedDefault.getProjectName());
        Assertions.assertEquals("web", loadedDefault.getServiceName());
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
    void editorPrefillsValidatesAndSavesCredentials() {
        final State state = Mockito.mock(State.class);
        Mockito.when(state.getDescription()).thenReturn(Description.builder().name("prefilled-proj").build());
        final DdevStateManager stateManager = Mockito.mock(DdevStateManager.class);
        Mockito.when(stateManager.getState()).thenReturn(state);
        ServiceContainerUtil.replaceService(this.getProject(), DdevStateManager.class, stateManager, this.getTestRootDisposable());

        final DdevCredentialsEditor editor = new DdevCredentialsEditor(this.getProject());
        Assertions.assertEquals("DDEV", editor.getName());
        Assertions.assertNotNull(editor.getMainPanel());
        Assertions.assertNull(editor.validate());

        final DdevCredentialsHolder fromPrefill = new DdevCredentialsHolder();
        editor.saveCredentials(fromPrefill);
        Assertions.assertEquals("prefilled-proj", fromPrefill.getProjectName());
        Assertions.assertEquals("web", fromPrefill.getServiceName());

        // Blank project name fails validate + validateFinal, and onSelected re-prefills
        editor.init(new DdevCredentialsHolder("", "web"));
        Assertions.assertNotNull(editor.validate());
        Assertions.assertNotNull(editor.validateFinal(() -> Mockito.mock(RemoteSdkAdditionalData.class), s -> {}));
        editor.onSelected();
        Assertions.assertNull(editor.validate());

        // Blank service name fails validation
        editor.init(new DdevCredentialsHolder("demo", "web"));
        editor.onSelected(); // already filled -> keeps "demo"
        Assertions.assertNull(editor.validateFinal(() -> Mockito.mock(RemoteSdkAdditionalData.class), s -> {}));

        final DdevCredentialsHolder saved = new DdevCredentialsHolder();
        editor.saveCredentials(saved);
        Assertions.assertEquals("demo", saved.getProjectName());
        Assertions.assertEquals("web", saved.getServiceName());

        // Blank service name fails validation
        final List<JBTextField> fields = findTextFields(editor.getMainPanel());
        fields.get(1).setText("   ");
        Assertions.assertNotNull(editor.validate());

        // Null or disposed project constructor works safely
        final DdevCredentialsEditor nullProjectEditor = new DdevCredentialsEditor(null);
        Assertions.assertNotNull(nullProjectEditor.validate());

        final Project disposedProject = Mockito.mock(Project.class);
        Mockito.when(disposedProject.isDisposed()).thenReturn(true);
        Assertions.assertNotNull(new DdevCredentialsEditor(disposedProject).validate());

        // Empty project name in description leaves project field empty
        Mockito.when(state.getDescription()).thenReturn(Description.builder().name("").build());
        Assertions.assertNotNull(new DdevCredentialsEditor(this.getProject()).validate());
    }

    @Test
    void pathMappingsProviderMapsProjectRoot() {
        final DdevPathMappingsProvider provider = new DdevPathMappingsProvider();
        final PhpRemoteSdkAdditionalData data = new PhpRemoteSdkAdditionalData("php8.3");
        data.setCredentials(DdevCredentialsType.getInstance().getCredentialsKey(), new DdevCredentialsHolder("demo"));

        Assertions.assertNotNull(provider.getMappingType().getTooltip());
        Assertions.assertEquals("DDEV", provider.getProviderPresentableName(data));
        Assertions.assertFalse(provider.accepts(null));
        Assertions.assertFalse(provider.accepts(Mockito.mock(RemoteSdkAdditionalData.class)));
        Assertions.assertTrue(provider.accepts(data));

        final PathMappingSettings mappings = provider.getPathMappingSettings(this.getProject(), data);
        Assertions.assertEquals(1, mappings.getPathMappings().size());
        Assertions.assertEquals(DdevPathMappingsProvider.CONTAINER_PROJECT_ROOT, mappings.getPathMappings().get(0).getRemoteRoot());

        final Project noBaseProject = Mockito.mock(Project.class);
        Mockito.when(noBaseProject.getBasePath()).thenReturn(null);
        Assertions.assertTrue(provider.getPathMappingSettings(noBaseProject, data).getPathMappings().isEmpty());
        Mockito.when(noBaseProject.getBasePath()).thenReturn("");
        Assertions.assertTrue(provider.getPathMappingSettings(noBaseProject, data).getPathMappings().isEmpty());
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
}
