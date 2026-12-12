package de.php_perfect.intellij.ddev.install;

import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.testFramework.ServiceContainerUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import de.php_perfect.intellij.ddev.cmd.BinaryLocator;
import de.php_perfect.intellij.ddev.cmd.Runner;
import de.php_perfect.intellij.ddev.settings.DdevSettingsState;
import de.php_perfect.intellij.ddev.state.DdevStateManager;
import de.php_perfect.intellij.ddev.state.State;
import de.php_perfect.intellij.ddev.util.Homebrew;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

final class InstallersTest extends BasePlatformTestCase {
    private Runner runner;
    private DdevStateManager stateManager;
    private BinaryLocator binaryLocator;

    @Override
    @BeforeEach
    protected void setUp() throws Exception {
        super.setUp();
        this.runner = Mockito.mock(Runner.class);
        this.stateManager = Mockito.mock(DdevStateManager.class);
        final State state = Mockito.mock(State.class);
        Mockito.when(this.stateManager.getState()).thenReturn(state);
        this.binaryLocator = Mockito.mock(BinaryLocator.class);
        DdevSettingsState.setConfiguredBinary(getProject(), "");
        ServiceContainerUtil.replaceService(getProject(), Runner.class, this.runner, getTestRootDisposable());
        ServiceContainerUtil.replaceService(getProject(), DdevStateManager.class, this.stateManager, getTestRootDisposable());
        ServiceContainerUtil.replaceService(ApplicationManager.getApplication(), BinaryLocator.class, this.binaryLocator, getTestRootDisposable());
    }

    @Override
    @AfterEach
    protected void tearDown() throws Exception {
        super.tearDown();
    }

    @Test
    @DisabledOnOs(OS.WINDOWS)
    void preservesOverrideSelectedWhileInstallationIsRunning(@TempDir Path temp) throws Exception {
        final Path bin = Files.createDirectories(temp.resolve("bin"));
        final Path keg = Files.createDirectories(temp.resolve("Cellar/ddev/1/bin")).resolve("ddev");
        Files.writeString(keg, "#!/bin/sh\n");
        Files.setPosixFilePermissions(keg, PosixFilePermissions.fromString("rwx------"));
        Files.createSymbolicLink(bin.resolve("ddev"), keg);
        final CountDownLatch refreshed = new CountDownLatch(1);
        Mockito.doAnswer(i -> { refreshed.countDown(); return null; }).when(this.stateManager).initialize();
        Mockito.doAnswer(i -> { refreshed.countDown(); return null; }).when(this.stateManager).reinitialize();
        Mockito.when(this.binaryLocator.findInPath(getProject())).thenReturn(null);
        try (MockedStatic<Homebrew> brew = Mockito.mockStatic(Homebrew.class)) {
            brew.when(Homebrew::find).thenReturn(bin.resolve("brew").toString());
            Installers.installDdev(getProject());
        }
        final ArgumentCaptor<Runnable> completion = ArgumentCaptor.forClass(Runnable.class);
        Mockito.verify(this.runner).runOnSuccess(Mockito.any(), Mockito.anyString(), completion.capture());
        DdevSettingsState.setConfiguredBinary(getProject(), "/custom/ddev");
        completion.getValue().run();
        assertThat(refreshed.await(10, TimeUnit.SECONDS)).isTrue();
        assertThat(DdevSettingsState.getConfiguredBinary(getProject())).isEqualTo("/custom/ddev");
    }

    @Test
    void installsDdevViaHomebrewAndInitializesState() throws Exception {
        final CountDownLatch initialized = new CountDownLatch(1);
        Mockito.doAnswer(inv -> {
            initialized.countDown();
            return null;
        }).when(this.stateManager).initialize();

        Mockito.when(this.binaryLocator.findInPath(getProject())).thenReturn("/opt/homebrew/bin/ddev");
        try (MockedStatic<Homebrew> homebrew = Mockito.mockStatic(Homebrew.class)) {
            homebrew.when(Homebrew::find).thenReturn("/opt/homebrew/bin/brew");
            homebrew.when(() -> Homebrew.findInstalledDdev("/opt/homebrew/bin/brew")).thenReturn("/opt/homebrew/bin/ddev");

            Installers.installDdev(getProject());

            final ArgumentCaptor<GeneralCommandLine> cmd = ArgumentCaptor.forClass(GeneralCommandLine.class);
            final ArgumentCaptor<Runnable> callback = ArgumentCaptor.forClass(Runnable.class);
            Mockito.verify(this.runner).runOnSuccess(cmd.capture(), Mockito.anyString(), callback.capture());
            assertThat(cmd.getValue().getExePath()).isEqualTo("/opt/homebrew/bin/brew");
            assertThat(cmd.getValue().getParametersList().getList()).containsExactly("install", "ddev/ddev/ddev");

            callback.getValue().run();
            assertThat(initialized.await(10, TimeUnit.SECONDS)).isTrue();
            Mockito.verify(this.stateManager, Mockito.never()).reinitialize();
        }
    }

    @Test
    @DisabledOnOs(OS.WINDOWS)
    void configuresHomebrewBinaryWhenBrewBinIsNotOnPath(@TempDir Path tempDir) throws Exception {
        final Path binDir = Files.createDirectories(tempDir.resolve("bin"));
        final Path brew = binDir.resolve("brew");
        final Path ddev = binDir.resolve("ddev");
        Files.writeString(brew, "#!/bin/sh\n");
        final Path keg = Files.createDirectories(tempDir.resolve("Cellar/ddev/1.25.6/bin")).resolve("ddev");
        Files.writeString(keg, "#!/bin/sh\n");
        Files.createSymbolicLink(ddev, keg);
        Files.setPosixFilePermissions(brew, PosixFilePermissions.fromString("rwx------"));
        Files.setPosixFilePermissions(ddev, PosixFilePermissions.fromString("rwx------"));

        final CountDownLatch reinitialized = new CountDownLatch(1);
        Mockito.doAnswer(inv -> {
            reinitialized.countDown();
            return null;
        }).when(this.stateManager).reinitialize();
        Mockito.when(this.binaryLocator.findInPath(getProject())).thenReturn(null);

        try (MockedStatic<Homebrew> homebrew = Mockito.mockStatic(Homebrew.class)) {
            homebrew.when(Homebrew::find).thenReturn(brew.toString());

            Installers.installDdev(getProject());

            final ArgumentCaptor<Runnable> callback = ArgumentCaptor.forClass(Runnable.class);
            Mockito.verify(this.runner).runOnSuccess(Mockito.any(), Mockito.anyString(), callback.capture());

            callback.getValue().run();
            assertThat(reinitialized.await(10, TimeUnit.SECONDS)).isTrue();
            assertThat(DdevSettingsState.getConfiguredBinary(getProject())).isEqualTo(ddev.toString());
            Mockito.verify(this.stateManager, Mockito.never()).initialize();
        }
    }

    @Test
    void opensOfficialDocsWhenHomebrewIsUnavailable() {
        final var opened = new java.util.concurrent.atomic.AtomicReference<String>();
        try (MockedStatic<Homebrew> homebrew = Mockito.mockStatic(Homebrew.class)) {
            homebrew.when(Homebrew::find).thenReturn(null);
            Installers.installDdev(getProject(), opened::set);
            homebrew.verify(Homebrew::find);
            assertThat(opened.get()).isEqualTo(Installers.DDEV_INSTALL_DOCS);
            Mockito.verifyNoInteractions(this.runner);
        }
    }

    @Test
    void staleInstallNotificationCannotStartAnInstallation() {
        Mockito.when(this.stateManager.getState().isAvailable()).thenReturn(true);
        try (MockedStatic<Homebrew> brew = Mockito.mockStatic(Homebrew.class)) {
            brew.when(Homebrew::find).thenReturn("/opt/homebrew/bin/brew");
            Installers.installDdev(getProject());
            Mockito.verifyNoInteractions(this.runner);
        }
    }

    @Test
    void installChecksAgainAfterHomebrewDiscovery() {
        Mockito.when(this.stateManager.getState().isAvailable()).thenReturn(false, true);
        try (MockedStatic<Homebrew> brew = Mockito.mockStatic(Homebrew.class)) {
            brew.when(Homebrew::find).thenReturn("/opt/homebrew/bin/brew");
            Installers.installDdev(getProject());
            brew.verify(Homebrew::find);
            Mockito.verifyNoInteractions(this.runner);
        }
    }
}
