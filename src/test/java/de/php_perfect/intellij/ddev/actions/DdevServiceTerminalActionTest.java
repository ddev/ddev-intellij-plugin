package de.php_perfect.intellij.ddev.actions;

import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.DataContext;
import com.intellij.openapi.actionSystem.impl.SimpleDataContext;
import com.intellij.openapi.project.Project;
import com.intellij.testFramework.ServiceContainerUtil;
import com.intellij.testFramework.TestActionEvent;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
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

final class DdevServiceTerminalActionTest extends BasePlatformTestCase {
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
    void activeOnlyWhenRunningWithServices() {
        final DdevServiceTerminalAction action = new DdevServiceTerminalAction();

        DdevStateStub.install(getProject(), getTestRootDisposable(), false, true, Description.Status.RUNNING);
        assertThat(action.isActive(getProject())).isFalse();

        DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.STOPPED);
        assertThat(action.isActive(getProject())).isFalse();

        DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.RUNNING);
        assertThat(action.isActive(getProject())).isFalse();

        stubServices(Map.of("web", new Service("ddev-site-web", null, null), "solr", new Service("ddev-site-solr", null, null)));
        assertThat(action.isActive(getProject())).isTrue();
        assertThat(action.getActionUpdateThread()).isEqualTo(ActionUpdateThread.BGT);
    }

    @Test
    void excludesStoppedServicesButSupportsOlderDescriptions() throws Exception {
        final Description description = new JsonParserImpl().parse("""
                {"raw":{"status":"running","services":{"web":{"status":"running"},"redis":{"status":"stopped"},"db":{},"worker":{"status":"exited"}}}}
                """, Description.class);
        stubServices(description.getServices());

        assertThat(DdevServiceTerminalAction.getServiceNames(getProject())).containsExactly("db", "web");
    }

    @Test
    void excludesSyntheticMailpitAndMailhogEntries() {
        final Description description = Description.builder()
                .name("site")
                .status(Description.Status.RUNNING)
                .mailpitHttpUrl("http://site.ddev.site:8025")
                .mailHogHttpUrl("http://site.ddev.site:8025")
                .services(Map.of("web", new Service("ddev-site-web", null, null),
                        "redis", new Service("ddev-site-redis", null, null)))
                .build();
        final State state = DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.RUNNING).getState();
        Mockito.when(state.getDescription()).thenReturn(description);

        assertThat(DdevServiceTerminalAction.getServiceNames(getProject())).containsExactly("redis", "web");
    }

    @Test
    void openServiceTerminalCreatesNamedSessionAndIgnoresMissingServices() {
        final DdevServiceTerminalAction action = new DdevServiceTerminalAction();

        action.actionPerformed(TestActionEvent.createTestEvent(action, DataContext.EMPTY_CONTEXT));
        DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.RUNNING);
        action.actionPerformed(TestActionEvent.createTestEvent(action, SimpleDataContext.getProjectContext(getProject())));
        Mockito.verifyNoInteractions(this.terminalManager);

        stubServices(Map.of("solr", new Service("ddev-site-solr", null, null)));
        DdevServiceTerminalAction.openServiceTerminal(getProject(), DdevTerminalTarget.current(getProject()), "solr");

        final ArgumentCaptor<DdevTerminalRunner> runnerCaptor = ArgumentCaptor.forClass(DdevTerminalRunner.class);
        final ArgumentCaptor<TerminalTabState> tabCaptor = ArgumentCaptor.forClass(TerminalTabState.class);
        Mockito.verify(this.terminalManager).createNewSession(runnerCaptor.capture(), tabCaptor.capture());
        assertThat(runnerCaptor.getValue().getDefaultTabTitle()).isEqualTo("DDEV solr");
        assertThat(tabCaptor.getValue().myTabName).isEqualTo("DDEV solr");
    }

    private void stubServices(Map<String, Service> services) {
        final Description description = Description.builder()
                .name("site")
                .status(Description.Status.RUNNING)
                .services(services)
                .build();
        final State state = DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.RUNNING).getState();
        Mockito.when(state.getDescription()).thenReturn(description);
    }

    @Test
    void rechecksServiceStatusWhenTheChooserCloses() throws Exception {
        final Description description = new JsonParserImpl().parse("""
                {"raw":{"status":"running","services":{"web":{"status":"running"},"solr":{"status":"stopped"}}}}
                """, Description.class);
        stubServices(description.getServices());
        DdevServiceTerminalAction.openServiceTerminal(getProject(), DdevTerminalTarget.current(getProject()), "solr");
        Mockito.verifyNoInteractions(this.terminalManager);
    }

    @Test
    void refusesToOpenTheSameServiceAfterSwitchingExecutables() {
        stubServices(Map.of("solr", new Service("ddev-site-solr", null, null)));
        final var target = DdevTerminalTarget.current(getProject());
        final var state = de.php_perfect.intellij.ddev.state.DdevStateManager.getInstance(getProject()).getState();
        Mockito.when(state.getDdevBinary()).thenReturn("replacement");
        DdevServiceTerminalAction.openServiceTerminal(getProject(), target, "solr");
        Mockito.verifyNoInteractions(this.terminalManager);
    }

    @Test
    void filtersInvalidServiceEntriesBeforePresentingTheChoices() {
        final var web = new Service("ddev-site-web", null, null);
        final var services = new HashMap<String, Service>();
        services.put(null, web);
        services.put("  ", web);
        services.put("--help", web);
        services.put("db", null);
        services.put("web", web);
        stubServices(services);
        assertThat(DdevServiceTerminalAction.getServiceNames(getProject())).containsExactly("web");
    }

    @Test
    void staleServiceListIsUnavailableAfterProjectStateChanges() {
        final State state = DdevStateStub.install(getProject(), getTestRootDisposable(),
                true, true, Description.Status.STOPPED).getState();
        assertThat(DdevServiceTerminalAction.getServiceNames(getProject())).isEmpty();

        Mockito.when(state.getDescription()).thenReturn(null);
        assertThat(DdevServiceTerminalAction.getServiceNames(getProject())).isEmpty();
        assertThat(DdevTerminalTarget.current(getProject())).isNull();

        Mockito.when(state.isConfigured()).thenReturn(false);
        assertThat(DdevServiceTerminalAction.getServiceNames(getProject())).isEmpty();
        assertThat(DdevTerminalTarget.current(getProject())).isNull();

        Mockito.when(state.isAvailable()).thenReturn(false);
        assertThat(DdevServiceTerminalAction.getServiceNames(getProject())).isEmpty();
    }

    @Test
    void terminalActionsRequireBothABinaryAndAProjectName() {
        final var action = new DdevServiceTerminalAction();
        final State state = DdevStateStub.install(getProject(), getTestRootDisposable(),
                true, true, Description.Status.RUNNING).getState();
        Mockito.when(state.getDescription()).thenReturn(Description.builder().name(" ")
                .status(Description.Status.RUNNING).build());
        assertThat(DdevTerminalTarget.current(getProject())).isNull();

        Mockito.when(state.getDescription()).thenReturn(Description.builder().name("site")
                .status(Description.Status.RUNNING).build());
        Mockito.when(state.getDdevBinary()).thenReturn(null);
        assertThat(DdevTerminalTarget.current(getProject())).isNull();
        Mockito.when(state.getDdevBinary()).thenReturn(" ");
        assertThat(DdevTerminalTarget.current(getProject())).isNull();
        action.actionPerformed(TestActionEvent.createTestEvent(action, SimpleDataContext.getProjectContext(getProject())));
        Mockito.verifyNoInteractions(terminalManager);
    }

    @Test
    void closingProjectInvalidatesTheTargetBeforeReadingServices() {
        final Project closed = Mockito.mock(Project.class);
        Mockito.when(closed.isDisposed()).thenReturn(true);
        assertThat(DdevTerminalTarget.current(closed)).isNull();
        Mockito.verify(closed).isDisposed();
        Mockito.verifyNoMoreInteractions(closed);
    }
}
