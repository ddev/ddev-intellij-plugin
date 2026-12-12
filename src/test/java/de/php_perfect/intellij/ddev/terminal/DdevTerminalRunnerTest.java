package de.php_perfect.intellij.ddev.terminal;

import com.intellij.openapi.project.Project;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import de.php_perfect.intellij.ddev.actions.DdevStateStub;
import de.php_perfect.intellij.ddev.state.DdevConfigLoader;
import de.php_perfect.intellij.ddev.state.DdevStateManager;
import de.php_perfect.intellij.ddev.state.MockDdevConfigLoader;
import de.php_perfect.intellij.ddev.state.State;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.lang.reflect.Field;
import java.util.List;
import java.util.concurrent.ExecutionException;

final class DdevTerminalRunnerTest extends BasePlatformTestCase {
    @Override
    @BeforeEach
    protected void setUp() throws Exception {
        super.setUp();
    }

    @Test
    void sessionCommandFailsWithoutDdev() throws NoSuchFieldException, IllegalAccessException {
        Project project = getProject();
        DdevTerminalRunner ddevTerminalRunner = new DdevTerminalRunner(project);

        State state = DdevStateManager.getInstance(project).getState();

        Field field = state.getClass().getDeclaredField("ddevBinary");
        field.setAccessible(true);
        field.set(state, null);

        Assertions.assertThrowsExactly(ExecutionException.class, ddevTerminalRunner::createSessionCommand);
    }

    @Test
    void sessionCommandRunsDdevSsh() throws ExecutionException {
        stubDdevBinary("/usr/local/bin/ddev");

        Assertions.assertEquals(List.of("/usr/local/bin/ddev", "ssh"), new DdevTerminalRunner(getProject()).createSessionCommand());
    }

    @Test
    void defaultTabTitleNamesWebContainer() {
        Assertions.assertEquals("DDEV Web Container", new DdevTerminalRunner(getProject()).getDefaultTabTitle());
    }

    @Test
    void customArgumentsTitleAndWorkingDirectory() throws ExecutionException {
        stubDdevBinary("/usr/local/bin/ddev");
        final DdevTerminalRunner runner = new DdevTerminalRunner(
                getProject(), List.of("ssh", "-s", "solr"), "DDEV solr", "/custom/project");

        Assertions.assertEquals(List.of("/usr/local/bin/ddev", "ssh", "-s", "solr"), runner.createSessionCommand());
        Assertions.assertEquals("DDEV solr", runner.getDefaultTabTitle());
        Assertions.assertEquals("/custom/project", runner.getWorkingDirectory());
    }

    @Test
    void forCommandRunsPlainCommandWithoutRequiringDdev() throws ExecutionException {
        final DdevTerminalRunner runner = DdevTerminalRunner.forCommand(
                getProject(), List.of("brew", "upgrade", "ddev/ddev/ddev"), "Update DDEV", "/tmp");

        Assertions.assertEquals(List.of("brew", "upgrade", "ddev/ddev/ddev"), runner.createSessionCommand());
        Assertions.assertEquals("Update DDEV", runner.getDefaultTabTitle());
        Assertions.assertEquals("/tmp", runner.getWorkingDirectory());
    }

    @Test
    void terminalIsNotPersistent() {
        Project project = getProject();
        DdevTerminalRunner ddevTerminalRunner = new DdevTerminalRunner(project);

        Assertions.assertFalse(ddevTerminalRunner.isTerminalSessionPersistent());
    }

    private void stubDdevBinary(String binary) {
        final State state = DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, null).getState();
        Mockito.when(state.getDdevBinary()).thenReturn(binary);
    }

    @Override
    @AfterEach
    protected void tearDown() throws Exception {
        final MockDdevConfigLoader ddevConfigLoader = (MockDdevConfigLoader) DdevConfigLoader.getInstance(this.getProject());
        ddevConfigLoader.setExists(false);

        DdevStateManager.getInstance(this.getProject()).resetState();

        super.tearDown();
    }

    @Test
    void rechecksTheTargetWhenTheProcessIsActuallyCreated() throws ExecutionException {
        stubDdevBinary("ddev");
        final var valid = new java.util.concurrent.atomic.AtomicBoolean(true);
        final var runner = DdevTerminalRunner.forSession(getProject(), List.of("psql"), "Database", valid::get);
        Assertions.assertEquals(List.of("ddev", "psql"), runner.createSessionCommand());
        valid.set(false);
        Assertions.assertThrows(ExecutionException.class, runner::createSessionCommand);
    }

    @Test
    void emptyExecutablesCannotFallBackToTheDefaultShell() {
        stubDdevBinary(" ");
        Assertions.assertThrows(ExecutionException.class, new DdevTerminalRunner(getProject())::createSessionCommand);
        final var plain = DdevTerminalRunner.forCommand(getProject(), List.of(), "Empty", null);
        Assertions.assertThrows(ExecutionException.class, plain::createSessionCommand);
    }
}
