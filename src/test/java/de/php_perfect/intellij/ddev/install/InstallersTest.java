package de.php_perfect.intellij.ddev.install;

import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.ide.BrowserUtil;
import com.intellij.testFramework.ServiceContainerUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import de.php_perfect.intellij.ddev.cmd.Runner;
import de.php_perfect.intellij.ddev.state.DdevStateManager;
import de.php_perfect.intellij.ddev.util.Homebrew;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

final class InstallersTest extends BasePlatformTestCase {
    private Runner runner;
    private DdevStateManager stateManager;

    @Override
    @BeforeEach
    protected void setUp() throws Exception {
        super.setUp();
        this.runner = Mockito.mock(Runner.class);
        this.stateManager = Mockito.mock(DdevStateManager.class);
        ServiceContainerUtil.replaceService(getProject(), Runner.class, this.runner, getTestRootDisposable());
        ServiceContainerUtil.replaceService(getProject(), DdevStateManager.class, this.stateManager, getTestRootDisposable());
    }

    @Override
    @AfterEach
    protected void tearDown() throws Exception {
        super.tearDown();
    }

    @Test
    void installsDdevViaHomebrewAndInitializesState() throws Exception {
        final CountDownLatch initialized = new CountDownLatch(1);
        Mockito.doAnswer(inv -> {
            initialized.countDown();
            return null;
        }).when(this.stateManager).initialize();

        try (MockedStatic<Homebrew> homebrew = Mockito.mockStatic(Homebrew.class)) {
            homebrew.when(Homebrew::find).thenReturn("/opt/homebrew/bin/brew");

            Installers.installDdev(getProject());

            final ArgumentCaptor<GeneralCommandLine> cmd = ArgumentCaptor.forClass(GeneralCommandLine.class);
            final ArgumentCaptor<Runnable> callback = ArgumentCaptor.forClass(Runnable.class);
            Mockito.verify(this.runner).run(cmd.capture(), Mockito.anyString(), callback.capture());
            assertThat(cmd.getValue().getExePath()).isEqualTo("/opt/homebrew/bin/brew");
            assertThat(cmd.getValue().getParametersList().getList()).containsExactly("install", "ddev/ddev/ddev");

            callback.getValue().run();
            assertThat(initialized.await(10, TimeUnit.SECONDS)).isTrue();
            Mockito.verify(this.stateManager, Mockito.never()).reinitialize();
        }
    }

    @Test
    void opensOfficialDocsWhenHomebrewIsUnavailable() {
        try (MockedStatic<Homebrew> homebrew = Mockito.mockStatic(Homebrew.class);
             MockedStatic<BrowserUtil> browser = Mockito.mockStatic(BrowserUtil.class)) {
            homebrew.when(Homebrew::find).thenReturn(null);

            Installers.installDdev(getProject());

            browser.verify(() -> BrowserUtil.browse(Installers.DDEV_INSTALL_DOCS));
            Mockito.verifyNoInteractions(this.runner);
        }
    }
}
