package de.php_perfect.intellij.ddev.terminal;

import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import de.php_perfect.intellij.ddev.actions.DdevStateStub;
import de.php_perfect.intellij.ddev.settings.DdevApplicationSettings;
import de.php_perfect.intellij.ddev.settings.DdevWorkspaceSettings;
import de.php_perfect.intellij.ddev.state.State;
import org.jetbrains.plugins.terminal.startup.MutableShellExecOptions;
import org.jetbrains.plugins.terminal.startup.MutableShellExecOptionsImpl;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@SuppressWarnings("UnstableApiUsage")
final class DdevTerminalCustomizerTest extends BasePlatformTestCase {
    @Override
    @BeforeEach
    protected void setUp() throws Exception {
        super.setUp();
        DdevWorkspaceSettings.getInstance(getProject()).exposedCommands = new ArrayList<>();
        DdevApplicationSettings.getInstance().exposedCommands = new ArrayList<>();
    }

    @Override
    @AfterEach
    protected void tearDown() throws Exception {
        DdevWorkspaceSettings.getInstance(getProject()).exposedCommands = new ArrayList<>();
        DdevApplicationSettings.getInstance().exposedCommands = new ArrayList<>();
        super.tearDown();
    }

    @Test
    void doesNothingWhenNoCommandsAreExposed() {
        DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, null);
        final MutableShellExecOptions options = Mockito.mock(MutableShellExecOptionsImpl.class);

        new DdevTerminalCustomizer().customizeExecOptions(getProject(), options);

        Mockito.verifyNoInteractions(options);
    }

    @Test
    void prependsLauncherDirectoryWhenCommandsAreExposed() {
        DdevWorkspaceSettings.getInstance(getProject()).exposedCommands = new ArrayList<>(List.of("wp"));
        final State state = DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, null).getState();
        Mockito.when(state.getDdevBinary()).thenReturn("/usr/local/bin/ddev");
        final MutableShellExecOptions options = Mockito.mock(MutableShellExecOptionsImpl.class);

        new DdevTerminalCustomizer().customizeExecOptions(getProject(), options);

        final ArgumentCaptor<Path> pathCaptor = ArgumentCaptor.forClass(Path.class);
        Mockito.verify(options).prependEntryToPATH(pathCaptor.capture());
        assertThat(pathCaptor.getValue().resolve("wp")).exists();
    }
}
