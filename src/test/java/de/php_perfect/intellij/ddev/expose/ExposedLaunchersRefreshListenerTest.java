package de.php_perfect.intellij.ddev.expose;

import com.intellij.openapi.project.Project;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import de.php_perfect.intellij.ddev.actions.DdevStateStub;
import de.php_perfect.intellij.ddev.cmd.Description;
import de.php_perfect.intellij.ddev.settings.DdevApplicationSettings;
import de.php_perfect.intellij.ddev.settings.DdevWorkspaceSettings;
import de.php_perfect.intellij.ddev.state.State;
import de.php_perfect.intellij.ddev.version.Version;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

final class ExposedLaunchersRefreshListenerTest extends BasePlatformTestCase {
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
    void preparesLaunchersOnPooledThreadWhenProjectIsActive() throws Exception {
        DdevWorkspaceSettings.getInstance(getProject()).exposedCommands = new ArrayList<>(List.of("wp"));
        final State state = DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.RUNNING).getState();
        Mockito.when(state.getDdevBinary()).thenReturn("/usr/local/bin/ddev");
        Mockito.when(state.getDdevVersion()).thenReturn(new Version("1.24.7"));

        final Path launcherDir = Path.of(ExposedLaunchers.resolveLauncherDirectory(getProject(), null));
        LauncherWriter.clear(launcherDir);

        new ExposedLaunchersRefreshListener(getProject()).onStateInitialized(state);

        await().atMost(5, TimeUnit.SECONDS).untilAsserted(() ->
                assertThat(launcherDir.resolve("wp")).exists()
        );
    }

    @Test
    void skipsPrepareWhenProjectIsAlreadyDisposedOrDisposesBeforeExecution() throws Exception {
        final Project alreadyDisposed = Mockito.mock(Project.class);
        Mockito.when(alreadyDisposed.isDisposed()).thenReturn(true);

        final CountDownLatch checkedInBackground = new CountDownLatch(1);
        final Project disposedLater = Mockito.mock(Project.class);
        Mockito.when(disposedLater.isDisposed()).thenAnswer(new org.mockito.stubbing.Answer<Boolean>() {
            private int calls = 0;

            @Override
            public Boolean answer(org.mockito.invocation.InvocationOnMock invocation) {
                calls++;
                if (calls == 1) {
                    return false;
                }
                checkedInBackground.countDown();
                return true;
            }
        });

        new ExposedLaunchersRefreshListener(alreadyDisposed).onStateInitialized(Mockito.mock(State.class));
        new ExposedLaunchersRefreshListener(disposedLater).onStateInitialized(Mockito.mock(State.class));

        assertThat(checkedInBackground.await(5, TimeUnit.SECONDS)).isTrue();
        Mockito.verify(alreadyDisposed, Mockito.never()).getBasePath();
        Mockito.verify(disposedLater, Mockito.never()).getBasePath();
    }
}
