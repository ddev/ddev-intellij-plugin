package de.php_perfect.intellij.ddev.php;

import com.intellij.openapi.project.Project;
import com.intellij.testFramework.ServiceContainerUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import de.php_perfect.intellij.ddev.cmd.Description;
import de.php_perfect.intellij.ddev.settings.DdevSettingsState;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

final class ConfigurationProviderImplTest extends BasePlatformTestCase {
    private PhpInterpreterProvider interpreterProvider;

    @Override
    @BeforeEach
    protected void setUp() throws Exception {
        super.setUp();
        this.interpreterProvider = Mockito.mock(PhpInterpreterProvider.class);
        ServiceContainerUtil.replaceService(this.getProject(), PhpInterpreterProvider.class, this.interpreterProvider, this.getTestRootDisposable());
    }

    @Override
    @AfterEach
    protected void tearDown() throws Exception {
        DdevSettingsState.getInstance(this.getProject()).autoConfigurePhpInterpreter = true;
        super.tearDown();
    }

    @Test
    void registersInterpreterWhenRunning() {
        new ConfigurationProviderImpl(this.getProject()).configure(description("acol", "8.1", Description.Status.RUNNING));

        Mockito.verify(this.interpreterProvider).registerInterpreter(new DdevInterpreterConfig("acol", "php8.1"));
    }

    @Test
    void stoppedProjectSkipsRegistration() {
        new ConfigurationProviderImpl(this.getProject()).configure(description("acol", "8.1", Description.Status.STOPPED));

        Mockito.verifyNoInteractions(this.interpreterProvider);
    }

    @Test
    void disabledSettingSkipsRegistration() {
        DdevSettingsState.getInstance(this.getProject()).autoConfigurePhpInterpreter = false;

        new ConfigurationProviderImpl(this.getProject()).configure(description("acol", "8.1", Description.Status.RUNNING));

        Mockito.verifyNoInteractions(this.interpreterProvider);
    }

    @Test
    void disposedProjectSkipsRegistration() {
        final Project project = Mockito.mock(Project.class);
        Mockito.when(project.isDisposed()).thenReturn(true);

        new ConfigurationProviderImpl(project).configure(description("acol", "8.1", Description.Status.RUNNING));

        Mockito.verify(project, Mockito.never()).getService(Mockito.any());
    }

    @Test
    void missingNameSkipsRegistration() {
        new ConfigurationProviderImpl(this.getProject()).configure(description(null, "8.1", Description.Status.RUNNING));

        Mockito.verifyNoInteractions(this.interpreterProvider);
    }

    @Test
    void missingPhpVersionSkipsRegistration() {
        new ConfigurationProviderImpl(this.getProject()).configure(description("acol", null, Description.Status.RUNNING));

        Mockito.verifyNoInteractions(this.interpreterProvider);
    }

    private static Description description(String name, String phpVersion, Description.Status status) {
        return Description.builder().name(name).phpVersion(phpVersion).status(status).build();
    }
}
