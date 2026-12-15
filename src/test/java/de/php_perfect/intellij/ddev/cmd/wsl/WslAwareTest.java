package de.php_perfect.intellij.ddev.cmd.wsl;

import com.intellij.execution.ExecutionException;
import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.execution.wsl.WSLCommandLineOptions;
import com.intellij.execution.wsl.WSLDistribution;
import com.intellij.execution.wsl.WslPath;
import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.progress.ProgressManager;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.nio.file.Path;

final class WslAwareTest {
    private static final String WSL_PATH = "\\\\wsl$\\Ubuntu\\home\\user\\project";

    @Test
    void keepsCommandLineOutsideWsl() throws ExecutionException {
        final GeneralCommandLine commandLine = new GeneralCommandLine("ddev", "start").withWorkDirectory("/home/user/project");

        try (MockedStatic<WslPath> wslPath = Mockito.mockStatic(WslPath.class)) {
            wslPath.when(() -> WslPath.getDistributionByWindowsUncPath(Mockito.anyString())).thenReturn(null);
            wslPath.when(() -> WslPath.parseWindowsUncPath(Mockito.anyString())).thenReturn(null);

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
    void throwsWhenPatchingFails() throws ExecutionException {
        final GeneralCommandLine commandLine = new GeneralCommandLine("ddev", "start").withWorkDirectory(WSL_PATH);
        final WSLDistribution distribution = Mockito.mock(WSLDistribution.class);
        Mockito.when(distribution.patchCommandLine(Mockito.same(commandLine), Mockito.isNull(), Mockito.any(WSLCommandLineOptions.class)))
                .thenThrow(new ExecutionException("WSL unavailable"));

        try (MockedStatic<WslPath> wslPath = Mockito.mockStatic(WslPath.class)) {
            wslPath.when(() -> WslPath.getDistributionByWindowsUncPath(Mockito.anyString())).thenReturn(distribution);

            final ExecutionException thrown = Assertions.assertThrows(
                    ExecutionException.class,
                    () -> WslAware.patchCommandLine(commandLine)
            );
            Assertions.assertEquals("WSL unavailable", thrown.getMessage());
        }
    }

    @Test
    void throwsWhenWslDistributionIsUnavailable() {
        final GeneralCommandLine commandLine = new GeneralCommandLine("ddev", "start").withWorkDirectory(WSL_PATH);

        try (MockedStatic<WslPath> wslPath = Mockito.mockStatic(WslPath.class)) {
            wslPath.when(() -> WslPath.getDistributionByWindowsUncPath(Mockito.anyString())).thenReturn(null);
            wslPath.when(() -> WslPath.parseWindowsUncPath(Mockito.anyString()))
                    .thenReturn(new WslPath("\\\\wsl$\\", "Ubuntu", "/home/user/project"));

            Assertions.assertThrows(ExecutionException.class, () -> WslAware.patchCommandLine(commandLine));
        }
    }

    @Test
    void patchWithProgressPatchesAndPropagatesFailure() throws ExecutionException {
        final GeneralCommandLine commandLine = new GeneralCommandLine("ddev", "start").withWorkDirectory(WSL_PATH);
        final GeneralCommandLine patched = new GeneralCommandLine("wsl.exe", "ddev", "start");
        final WSLDistribution distribution = Mockito.mock(WSLDistribution.class);
        final ProgressManager progressManager = Mockito.mock(ProgressManager.class);
        Mockito.doAnswer(invocation -> {
            invocation.<Runnable>getArgument(0).run();
            return null;
        }).when(progressManager).runProcess(Mockito.any(Runnable.class), Mockito.any(ProgressIndicator.class));

        try (MockedStatic<ProgressManager> pmStatic = Mockito.mockStatic(ProgressManager.class);
             MockedStatic<WslPath> wslPath = Mockito.mockStatic(WslPath.class)) {
            pmStatic.when(ProgressManager::getInstance).thenReturn(progressManager);
            wslPath.when(() -> WslPath.getDistributionByWindowsUncPath(Mockito.anyString())).thenReturn(distribution);
            Mockito.when(distribution.patchCommandLine(Mockito.same(commandLine), Mockito.isNull(), Mockito.any(WSLCommandLineOptions.class)))
                    .thenReturn(patched)
                    .thenThrow(new ExecutionException("WSL patch failed"));

            Assertions.assertSame(patched, WslAware.patchWithProgress(commandLine));
            final ExecutionException thrown = Assertions.assertThrows(
                    ExecutionException.class,
                    () -> WslAware.patchWithProgress(commandLine)
            );
            Assertions.assertEquals("WSL patch failed", thrown.getMessage());
        }
    }

    @Test
    void keepsCommandLineWithoutWorkingDirectory() throws ExecutionException {
        final GeneralCommandLine commandLine = new GeneralCommandLine("ddev", "start");
        Assertions.assertSame(commandLine, WslAware.patchCommandLine(commandLine));
    }

    @Test
    void toCommandPathMapsWslPathsAndRejectsUnmappedOnes() {
        Assertions.assertEquals("/tmp/db.sql", WslAware.toCommandPath("/tmp/db.sql", null));
        Assertions.assertEquals("/tmp/db.sql", WslAware.toCommandPath("/tmp/db.sql", "/home/user/project"));

        final WSLDistribution distribution = Mockito.mock(WSLDistribution.class);
        Mockito.when(distribution.getWslPath(Path.of("C:\\dumps\\db.sql"))).thenReturn("/mnt/c/dumps/db.sql");
        Mockito.when(distribution.getWslPath(Path.of("Z:\\unmapped\\db.sql"))).thenReturn(null);
        Mockito.when(distribution.getWslPath(Path.of("invalid"))).thenThrow(new IllegalArgumentException("unmappable"));

        try (MockedStatic<WslPath> wslPath = Mockito.mockStatic(WslPath.class)) {
            wslPath.when(() -> WslPath.getDistributionByWindowsUncPath(WSL_PATH)).thenReturn(distribution);
            wslPath.when(() -> WslPath.parseWindowsUncPath(WSL_PATH))
                    .thenReturn(new WslPath("\\\\wsl$\\", "Ubuntu", "/home/user/project"));

            Assertions.assertEquals("/mnt/c/dumps/db.sql", WslAware.toCommandPath("C:\\dumps\\db.sql", WSL_PATH));
            Assertions.assertNull(WslAware.toCommandPath("Z:\\unmapped\\db.sql", WSL_PATH));
            Assertions.assertNull(WslAware.toCommandPath("invalid", WSL_PATH));

            wslPath.when(() -> WslPath.getDistributionByWindowsUncPath(WSL_PATH)).thenReturn(null);
            Assertions.assertNull(WslAware.toCommandPath("C:\\dumps\\db.sql", WSL_PATH));
        }
    }
}
