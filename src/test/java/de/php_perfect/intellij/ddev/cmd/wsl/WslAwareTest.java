package de.php_perfect.intellij.ddev.cmd.wsl;

import com.intellij.execution.ExecutionException;
import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.execution.wsl.WSLCommandLineOptions;
import com.intellij.execution.wsl.WSLDistribution;
import com.intellij.execution.wsl.WslPath;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.nio.file.Path;

final class WslAwareTest extends BasePlatformTestCase {
    private static final String WSL_PATH = "\\\\wsl$\\Ubuntu\\home\\user\\project";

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
    void keepsCommandLineOutsideWsl() throws ExecutionException {
        final GeneralCommandLine commandLine = new GeneralCommandLine("ddev", "start").withWorkDirectory("/home/user/project");

        try (MockedStatic<WslPath> wslPath = Mockito.mockStatic(WslPath.class)) {
            wslPath.when(() -> WslPath.getDistributionByWindowsUncPath(Mockito.anyString())).thenReturn(null);

            Assertions.assertSame(commandLine, WslAware.patchCommandLine(commandLine));
        }
    }

    @Test
    void patchesCommandLineInsideWsl() throws ExecutionException {
        final GeneralCommandLine commandLine = new GeneralCommandLine("ddev", "start").withWorkDirectory(WSL_PATH);
        final GeneralCommandLine patched = new GeneralCommandLine("wsl.exe", "ddev", "start");
        final WSLDistribution distribution = Mockito.mock(WSLDistribution.class);
        final ArgumentCaptor<WSLCommandLineOptions> options = ArgumentCaptor.forClass(WSLCommandLineOptions.class);
        Mockito.when(distribution.patchCommandLine(Mockito.same(commandLine), Mockito.isNull(), options.capture())).thenReturn(patched);

        try (MockedStatic<WslPath> wslPath = Mockito.mockStatic(WslPath.class)) {
            wslPath.when(() -> WslPath.getDistributionByWindowsUncPath(Mockito.anyString())).thenReturn(distribution);

            Assertions.assertSame(patched, WslAware.patchCommandLine(commandLine, true));
        }

        Assertions.assertTrue(options.getValue().isExecuteCommandInLoginShell());
    }

    @Test
    void refusesNativeFallbackWhenPatchingFails() throws ExecutionException {
        final GeneralCommandLine commandLine = new GeneralCommandLine("ddev", "start").withWorkDirectory(WSL_PATH);
        final WSLDistribution distribution = Mockito.mock(WSLDistribution.class);
        Mockito.when(distribution.patchCommandLine(Mockito.same(commandLine), Mockito.isNull(), Mockito.any(WSLCommandLineOptions.class)))
                .thenThrow(new ExecutionException("WSL unavailable"));

        try (MockedStatic<WslPath> wslPath = Mockito.mockStatic(WslPath.class)) {
            wslPath.when(() -> WslPath.getDistributionByWindowsUncPath(Mockito.anyString())).thenReturn(distribution);

            Assertions.assertThrows(ExecutionException.class, () -> WslAware.patchCommandLine(commandLine));
            Assertions.assertThrows(ExecutionException.class, () -> WslAware.patchWithProgress(commandLine));
        }
    }

    @Test
    void refusesNativeFallbackForMissingDistributions() {
        final GeneralCommandLine command = new GeneralCommandLine("ddev", "delete").withWorkDirectory(WSL_PATH);
        try (MockedStatic<WslPath> path = Mockito.mockStatic(WslPath.class)) {
            path.when(() -> WslPath.parseWindowsUncPath(Mockito.anyString()))
                    .thenReturn(new WslPath("\\\\wsl$\\", "Ubuntu", "/home/user/project"));
            Assertions.assertThrows(ExecutionException.class, () -> WslAware.patchCommandLine(command));
        }
    }

    @Test
    void leavesHostCommandsWithoutAWorkingDirectoryAlone() throws ExecutionException {
        final GeneralCommandLine commandLine = new GeneralCommandLine("brew", "upgrade", "ddev/ddev/ddev");

        Assertions.assertSame(commandLine, WslAware.patchCommandLine(commandLine));
        Assertions.assertNull(commandLine.getWorkDirectory());
    }

    @Test
    void convertsSelectedProjectAndFilePathsUsingTheProjectsDistribution() throws ExecutionException {
        final String base = "\\\\wsl.localhost\\Ubuntu\\home\\user\\current";
        final String selected = "\\\\wsl.localhost\\Ubuntu\\home\\user\\other";
        final WSLDistribution distribution = Mockito.mock(WSLDistribution.class);

        try (MockedStatic<WslPath> wslPath = Mockito.mockStatic(WslPath.class)) {
            wslPath.when(() -> WslPath.getDistributionByWindowsUncPath(base)).thenReturn(distribution);
            wslPath.when(() -> WslPath.getDistributionByWindowsUncPath(selected)).thenReturn(distribution);
            wslPath.when(() -> WslPath.parseWindowsUncPath(base))
                    .thenReturn(new WslPath("\\\\wsl.localhost\\", "Ubuntu", "/home/user/current"));
            Mockito.when(distribution.getWslPath(Path.of("C:/backups/db.sql"))).thenReturn("/mnt/c/backups/db.sql");
            final GeneralCommandLine commandLine = new GeneralCommandLine("ddev", "export-db")
                    .withWorkDirectory(WslAware.toHostPath("/home/user/other", base));
            Mockito.when(distribution.patchCommandLine(Mockito.eq(commandLine), Mockito.isNull(), Mockito.any(WSLCommandLineOptions.class)))
                    .thenReturn(commandLine);

            Assertions.assertSame(commandLine, WslAware.patchCommandLine(commandLine));
            Mockito.verify(distribution).patchCommandLine(Mockito.eq(commandLine), Mockito.isNull(), Mockito.any(WSLCommandLineOptions.class));
            Assertions.assertEquals("/mnt/c/backups/db.sql", WslAware.toCommandPath("C:/backups/db.sql", selected));
            Assertions.assertEquals("/home/user/other", WslAware.toHostPath("/home/user/other", "/home/user/current"));
            Assertions.assertEquals(selected, WslAware.toHostPath(selected, base));
            Assertions.assertEquals(base, WslAware.toHostPath("/home/user/current", base));
            Assertions.assertEquals("\\\\wsl.localhost\\Ubuntu\\mnt\\c\\project", WslAware.toHostPath("/mnt/c/project", base));
            Assertions.assertNull(WslAware.toHostPath(null, base));

            final String forwardSlashBase = "//wsl.localhost/Ubuntu/home/user/current";
            wslPath.when(() -> WslPath.parseWindowsUncPath(forwardSlashBase))
                    .thenReturn(new WslPath("\\\\wsl.localhost\\", "Ubuntu", "/home/user/current"));
            Assertions.assertEquals("//wsl.localhost/Ubuntu/home/user/other",
                    WslAware.toHostPath("/home/user/other", forwardSlashBase));

            final String otherDistroFile = "\\\\wsl.localhost\\Debian\\tmp\\dump.sql";
            Mockito.when(distribution.getWslPath(Path.of(otherDistroFile)))
                    .thenThrow(new IllegalArgumentException("Different WSL distribution"));
            Assertions.assertEquals(otherDistroFile, WslAware.toCommandPath(otherDistroFile, selected));
        }
    }
}
