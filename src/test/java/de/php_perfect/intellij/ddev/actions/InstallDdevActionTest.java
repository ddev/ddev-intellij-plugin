package de.php_perfect.intellij.ddev.actions;

import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.DataContext;
import com.intellij.openapi.actionSystem.impl.SimpleDataContext;
import com.intellij.testFramework.TestActionEvent;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import de.php_perfect.intellij.ddev.install.Installers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import static org.assertj.core.api.Assertions.assertThat;

final class InstallDdevActionTest extends BasePlatformTestCase {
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
    void enabledAndVisibleOnlyWhenDdevIsUnavailable() {
        final InstallDdevAction action = new InstallDdevAction();

        DdevStateStub.install(getProject(), getTestRootDisposable(), false, false, null);
        final AnActionEvent unavailableEvent = TestActionEvent.createTestEvent(action, SimpleDataContext.getProjectContext(getProject()));
        action.update(unavailableEvent);
        assertThat(unavailableEvent.getPresentation().isEnabledAndVisible()).isTrue();

        DdevStateStub.install(getProject(), getTestRootDisposable(), true, false, null);
        final AnActionEvent availableEvent = TestActionEvent.createTestEvent(action, SimpleDataContext.getProjectContext(getProject()));
        action.update(availableEvent);
        assertThat(availableEvent.getPresentation().isEnabledAndVisible()).isFalse();

        final AnActionEvent noProjectEvent = TestActionEvent.createTestEvent(action, DataContext.EMPTY_CONTEXT);
        action.update(noProjectEvent);
        assertThat(noProjectEvent.getPresentation().isEnabledAndVisible()).isFalse();

        assertThat(action.getActionUpdateThread()).isEqualTo(ActionUpdateThread.BGT);
    }

    @Test
    void invokesInstallDdevWhenProjectIsPresent() {
        final InstallDdevAction action = new InstallDdevAction();
        try (MockedStatic<Installers> installers = Mockito.mockStatic(Installers.class)) {
            action.actionPerformed(TestActionEvent.createTestEvent(action, DataContext.EMPTY_CONTEXT));
            installers.verifyNoInteractions();

            action.actionPerformed(TestActionEvent.createTestEvent(action, SimpleDataContext.getProjectContext(getProject())));
            installers.verify(() -> Installers.installDdev(getProject()));
        }
    }
}
