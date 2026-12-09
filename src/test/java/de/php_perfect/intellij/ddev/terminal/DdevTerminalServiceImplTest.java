package de.php_perfect.intellij.ddev.terminal;

import com.intellij.testFramework.ServiceContainerUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import de.php_perfect.intellij.ddev.actions.DdevStateStub;
import de.php_perfect.intellij.ddev.state.State;
import org.jetbrains.plugins.terminal.TerminalTabState;
import org.jetbrains.plugins.terminal.TerminalToolWindowManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

final class DdevTerminalServiceImplTest extends BasePlatformTestCase {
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
    void openStartsDdevTerminalSessionWithArgumentsAndWorkingDirectory() throws Exception {
        final State state = DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, null).getState();
        Mockito.when(state.getDdevBinary()).thenReturn("/usr/local/bin/ddev");

        final DdevTerminalService service = DdevTerminalService.getInstance(getProject());
        assertThat(service).isNotNull();

        service.open(List.of("ssh", "-s", "db"), "DDEV db", "/projects/other");

        final ArgumentCaptor<DdevTerminalRunner> runnerCaptor = ArgumentCaptor.forClass(DdevTerminalRunner.class);
        final ArgumentCaptor<TerminalTabState> tabCaptor = ArgumentCaptor.forClass(TerminalTabState.class);
        Mockito.verify(this.terminalManager).createNewSession(runnerCaptor.capture(), tabCaptor.capture());

        assertThat(runnerCaptor.getValue().createSessionCommand()).containsExactly("/usr/local/bin/ddev", "ssh", "-s", "db");
        assertThat(runnerCaptor.getValue().getDefaultTabTitle()).isEqualTo("DDEV db");
        assertThat(runnerCaptor.getValue().getWorkingDirectory()).isEqualTo("/projects/other");
        assertThat(tabCaptor.getValue().myTabName).isEqualTo("DDEV db");
    }

    @Test
    void openCommandStartsPlainCommandSession() throws Exception {
        final DdevTerminalService service = DdevTerminalService.getInstance(getProject());
        assertThat(service).isNotNull();

        service.openCommand(List.of("brew", "upgrade", "ddev/ddev/ddev"), "Update DDEV", "/tmp");

        final ArgumentCaptor<DdevTerminalRunner> runnerCaptor = ArgumentCaptor.forClass(DdevTerminalRunner.class);
        final ArgumentCaptor<TerminalTabState> tabCaptor = ArgumentCaptor.forClass(TerminalTabState.class);
        Mockito.verify(this.terminalManager).createNewSession(runnerCaptor.capture(), tabCaptor.capture());

        assertThat(runnerCaptor.getValue().createSessionCommand()).containsExactly("brew", "upgrade", "ddev/ddev/ddev");
        assertThat(runnerCaptor.getValue().getDefaultTabTitle()).isEqualTo("Update DDEV");
        assertThat(runnerCaptor.getValue().getWorkingDirectory()).isEqualTo("/tmp");
        assertThat(tabCaptor.getValue().myTabName).isEqualTo("Update DDEV");
    }
}
