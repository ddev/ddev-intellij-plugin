package de.php_perfect.intellij.ddev.actions;

import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.DataContext;
import com.intellij.openapi.actionSystem.impl.SimpleDataContext;
import com.intellij.testFramework.TestActionEvent;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import de.php_perfect.intellij.ddev.expose.ExposeCommandsDialog;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedConstruction;
import org.mockito.Mockito;

import static org.assertj.core.api.Assertions.assertThat;

final class ConfigureExposedCommandsActionTest extends BasePlatformTestCase {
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
    void enabledOnlyWhenProjectIsPresent() {
        final ConfigureExposedCommandsAction action = new ConfigureExposedCommandsAction();

        final AnActionEvent withProject = TestActionEvent.createTestEvent(action, SimpleDataContext.getProjectContext(getProject()));
        action.update(withProject);
        assertThat(withProject.getPresentation().isEnabled()).isTrue();

        final AnActionEvent withoutProject = TestActionEvent.createTestEvent(action, DataContext.EMPTY_CONTEXT);
        action.update(withoutProject);
        assertThat(withoutProject.getPresentation().isEnabled()).isFalse();

        assertThat(action.getActionUpdateThread()).isEqualTo(ActionUpdateThread.BGT);
    }

    @Test
    void actionPerformedOpensDialogOnlyWhenProjectIsPresent() {
        final ConfigureExposedCommandsAction action = new ConfigureExposedCommandsAction();

        try (MockedConstruction<ExposeCommandsDialog> dialogs = Mockito.mockConstruction(ExposeCommandsDialog.class)) {
            action.actionPerformed(TestActionEvent.createTestEvent(action, DataContext.EMPTY_CONTEXT));
            assertThat(dialogs.constructed()).isEmpty();

            action.actionPerformed(TestActionEvent.createTestEvent(action, SimpleDataContext.getProjectContext(getProject())));
            assertThat(dialogs.constructed()).hasSize(1);
            Mockito.verify(dialogs.constructed().get(0)).show();
        }
    }
}
