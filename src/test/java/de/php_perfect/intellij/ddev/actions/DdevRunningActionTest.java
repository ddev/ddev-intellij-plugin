package de.php_perfect.intellij.ddev.actions;

import com.intellij.openapi.project.Project;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import de.php_perfect.intellij.ddev.cmd.Description;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

final class DdevRunningActionTest extends BasePlatformTestCase {
    private static final class TestRunningAction extends DdevRunningAction {
        @Override
        protected void run(@NotNull Project project) {
            // no-op
        }
    }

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
    void activeOnlyWhenDdevProjectIsRunning() {
        final TestRunningAction action = new TestRunningAction();
        final Project project = getProject();

        DdevStateStub.install(project, getTestRootDisposable(), false, true, Description.Status.RUNNING);
        assertThat(action.isActive(project)).isFalse();

        DdevStateStub.install(project, getTestRootDisposable(), true, true, null);
        assertThat(action.isActive(project)).isFalse();

        DdevStateStub.install(project, getTestRootDisposable(), true, true, Description.Status.STOPPED);
        assertThat(action.isActive(project)).isFalse();

        DdevStateStub.install(project, getTestRootDisposable(), true, true, Description.Status.RUNNING);
        assertThat(action.isActive(project)).isTrue();
    }
}
