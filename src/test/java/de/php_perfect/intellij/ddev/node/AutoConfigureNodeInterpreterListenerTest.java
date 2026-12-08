package de.php_perfect.intellij.ddev.node;

import com.intellij.openapi.project.Project;
import com.intellij.testFramework.ServiceContainerUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import de.php_perfect.intellij.ddev.cmd.Description;
import de.php_perfect.intellij.ddev.settings.DdevSettingsState;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

final class AutoConfigureNodeInterpreterListenerTest extends BasePlatformTestCase {
    private NodeInterpreterProvider interpreterProvider;

    @Override
    @BeforeEach
    protected void setUp() throws Exception {
        super.setUp();
        this.interpreterProvider = Mockito.mock(NodeInterpreterProvider.class);
        ServiceContainerUtil.replaceService(this.getProject(), NodeInterpreterProvider.class, this.interpreterProvider, this.getTestRootDisposable());
    }

    @Override
    @AfterEach
    protected void tearDown() throws Exception {
        DdevSettingsState.getInstance(this.getProject()).autoConfigureNodeJsInterpreter = true;
        super.tearDown();
    }

    @Test
    void configuresInterpreterWhenRunning() {
        new AutoConfigureNodeInterpreterListener(this.getProject()).onDescriptionChanged(description("acol", Description.Status.RUNNING));

        Mockito.verify(this.interpreterProvider).configureNodeInterpreter(new NodeInterpreterConfig("acol", "node"));
    }

    @Test
    void stoppedProjectIsIgnored() {
        new AutoConfigureNodeInterpreterListener(this.getProject()).onDescriptionChanged(description("acol", Description.Status.STOPPED));

        Mockito.verifyNoInteractions(this.interpreterProvider);
    }

    @Test
    void disposedProjectIsIgnored() {
        final Project project = Mockito.mock(Project.class);
        Mockito.when(project.isDisposed()).thenReturn(true);

        new AutoConfigureNodeInterpreterListener(project).onDescriptionChanged(description("acol", Description.Status.RUNNING));

        Mockito.verify(project, Mockito.never()).getService(Mockito.any());
    }

    @Test
    void missingDescriptionIsIgnored() {
        new AutoConfigureNodeInterpreterListener(this.getProject()).onDescriptionChanged(null);

        Mockito.verifyNoInteractions(this.interpreterProvider);
    }

    @Test
    void missingNameIsIgnored() {
        new AutoConfigureNodeInterpreterListener(this.getProject()).onDescriptionChanged(description(null, Description.Status.RUNNING));

        Mockito.verifyNoInteractions(this.interpreterProvider);
    }

    @Test
    void disabledSettingIsRespected() {
        DdevSettingsState.getInstance(this.getProject()).autoConfigureNodeJsInterpreter = false;

        new AutoConfigureNodeInterpreterListener(this.getProject()).onDescriptionChanged(description("acol", Description.Status.RUNNING));

        Mockito.verifyNoInteractions(this.interpreterProvider);
    }

    private static Description description(String name, Description.Status status) {
        return Description.builder().name(name).status(status).build();
    }
}
