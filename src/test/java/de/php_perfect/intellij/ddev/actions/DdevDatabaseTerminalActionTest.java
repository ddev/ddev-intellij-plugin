package de.php_perfect.intellij.ddev.actions;

import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.DataContext;
import com.intellij.openapi.actionSystem.impl.SimpleDataContext;
import com.intellij.testFramework.ServiceContainerUtil;
import com.intellij.testFramework.TestActionEvent;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import de.php_perfect.intellij.ddev.cmd.DatabaseInfo;
import de.php_perfect.intellij.ddev.cmd.Description;
import de.php_perfect.intellij.ddev.cmd.Service;
import de.php_perfect.intellij.ddev.cmd.parser.JsonParserImpl;
import de.php_perfect.intellij.ddev.state.State;
import de.php_perfect.intellij.ddev.terminal.DdevTerminalRunner;
import org.jetbrains.plugins.terminal.TerminalTabState;
import org.jetbrains.plugins.terminal.TerminalToolWindowManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

final class DdevDatabaseTerminalActionTest extends BasePlatformTestCase {
    private TerminalToolWindowManager terminalManager;

    @Override
    @BeforeEach
    protected void setUp() throws Exception {
        super.setUp();
        this.terminalManager = Mockito.mock(TerminalToolWindowManager.class);
        ServiceContainerUtil.replaceService(getProject(), TerminalToolWindowManager.class, this.terminalManager, getTestRootDisposable());
    }

    @Override
    @AfterEach
    protected void tearDown() throws Exception {
        super.tearDown();
    }

    @Test
    void activeOnlyWhenRunningWithDatabaseInfo() {
        final DdevDatabaseTerminalAction action = new DdevDatabaseTerminalAction();

        DdevStateStub.install(getProject(), getTestRootDisposable(), false, true, Description.Status.RUNNING);
        assertThat(action.isActive(getProject())).isFalse();

        DdevStateStub.install(getProject(), getTestRootDisposable(), true, false, Description.Status.RUNNING);
        assertThat(action.isActive(getProject())).isFalse();

        DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, null);
        assertThat(action.isActive(getProject())).isFalse();

        DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.STOPPED);
        assertThat(action.isActive(getProject())).isFalse();

        DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.RUNNING);
        assertThat(action.isActive(getProject())).isFalse();

        stubDatabase(DatabaseInfo.Type.MYSQL);
        assertThat(action.isActive(getProject())).isTrue();
        assertThat(action.getActionUpdateThread()).isEqualTo(ActionUpdateThread.BGT);
    }

    @Test
    void opensMysqlAndPsqlSessionsAndIgnoresMissingContext() {
        final DdevDatabaseTerminalAction action = new DdevDatabaseTerminalAction();

        action.actionPerformed(TestActionEvent.createTestEvent(action, DataContext.EMPTY_CONTEXT));
        DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.STOPPED);
        action.actionPerformed(eventWithProject(action));
        Mockito.verifyNoInteractions(this.terminalManager);

        stubDatabase(DatabaseInfo.Type.MYSQL);
        action.actionPerformed(eventWithProject(action));
        final ArgumentCaptor<DdevTerminalRunner> runnerCaptor = ArgumentCaptor.forClass(DdevTerminalRunner.class);
        final ArgumentCaptor<TerminalTabState> tabCaptor = ArgumentCaptor.forClass(TerminalTabState.class);
        Mockito.verify(this.terminalManager).createNewSession(runnerCaptor.capture(), tabCaptor.capture());
        assertThat(runnerCaptor.getValue().getDefaultTabTitle()).isEqualTo("DDEV Database");
        assertThat(tabCaptor.getValue().myTabName).isEqualTo("DDEV Database");

        Mockito.reset(this.terminalManager);
        stubDatabase(DatabaseInfo.Type.POSTGRESQL);
        action.actionPerformed(eventWithProject(action));
        Mockito.verify(this.terminalManager).createNewSession(Mockito.any(DdevTerminalRunner.class), Mockito.any(TerminalTabState.class));
    }

    private void stubDatabase(DatabaseInfo.Type type) {
        final DatabaseInfo dbInfo = new DatabaseInfo(type, "10.11", 3306, "db", "db", "db", "db", 32770);
        final Description description = Description.builder()
                .name("site")
                .status(Description.Status.RUNNING)
                .databaseInfo(dbInfo)
                .build();
        final State state = DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.RUNNING).getState();
        Mockito.when(state.getDescription()).thenReturn(description);
        Mockito.when(state.getDdevBinary()).thenReturn("/usr/local/bin/ddev");
    }

    private AnActionEvent eventWithProject(DdevDatabaseTerminalAction action) {
        return TestActionEvent.createTestEvent(action, SimpleDataContext.getProjectContext(getProject()));
    }

    @Test
    void runningWithDatabaseOmitted() {
        final State state = DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.RUNNING).getState();
        Mockito.when(state.getDescription()).thenReturn(Description.builder().name("site")
                .status(Description.Status.RUNNING).databaseInfo(null).build());
        Mockito.when(state.getDdevBinary()).thenReturn("/usr/local/bin/ddev");
        final DdevDatabaseTerminalAction action = new DdevDatabaseTerminalAction();
        assertThat(action.isActive(getProject())).isFalse();
        action.actionPerformed(eventWithProject(action));
        Mockito.verifyNoInteractions(this.terminalManager);
    }

    @Test
    void doesNotAssumeMysqlForAnUnknownDatabaseType() {
        stubDatabase(null);
        final var action = new DdevDatabaseTerminalAction();
        action.actionPerformed(eventWithProject(action));
        Mockito.verifyNoInteractions(this.terminalManager);
        assertThat(action.isActive(getProject())).isFalse();
    }

    @Test
    void stoppedDatabaseDoesNotOfferATerminalEvenIfConnectionInfoRemains() throws Exception {
        final Description description = new JsonParserImpl().parse("""
                {"raw":{"name":"site","status":"running","dbinfo":{"database_type":"mysql"},"services":{"db":{"status":"stopped"}}}}
                """, Description.class);
        final var state = DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.RUNNING).getState();
        Mockito.when(state.getDescription()).thenReturn(description);
        final var action = new DdevDatabaseTerminalAction();
        action.actionPerformed(eventWithProject(action));
        Mockito.verifyNoInteractions(this.terminalManager);
        assertThat(action.isActive(getProject())).isFalse();
    }

    @Test
    void respectsDbServiceAvailabilityWhenPresentInServicesMap() {
        final DatabaseInfo dbInfo = new DatabaseInfo(DatabaseInfo.Type.MYSQL, "10.11", 3306, "db", "db", "db", "db", 32770);
        final State state = DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.RUNNING).getState();
        final DdevDatabaseTerminalAction action = new DdevDatabaseTerminalAction();

        final Map<String, Service> nullDbEntry = new HashMap<>();
        nullDbEntry.put("db", null);
        Mockito.when(state.getDescription()).thenReturn(Description.builder()
                .name("site").status(Description.Status.RUNNING).databaseInfo(dbInfo).services(nullDbEntry).build());
        assertThat(action.isActive(getProject())).isFalse();

        Mockito.when(state.getDescription()).thenReturn(Description.builder()
                .name("site").status(Description.Status.RUNNING).databaseInfo(dbInfo)
                .services(Map.of("db", new Service("ddev-site-db", null, null))).build());
        assertThat(action.isActive(getProject())).isTrue();
    }
}
