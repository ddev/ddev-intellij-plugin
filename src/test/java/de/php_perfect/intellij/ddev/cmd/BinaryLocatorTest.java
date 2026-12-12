package de.php_perfect.intellij.ddev.cmd;

import com.intellij.execution.ExecutionException;
import com.intellij.execution.process.ProcessOutput;
import com.intellij.execution.wsl.WSLDistribution;
import com.intellij.execution.wsl.WslPath;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.util.EnvironmentUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

final class BinaryLocatorTest extends BasePlatformTestCase {
    private static final String WSL_PROJECT = "\\\\wsl$\\Ubuntu\\home\\user\\project";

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
    void findsExecutableNativeBinaryInPath() throws IOException {
        final Path dirWithSubdir = Files.createTempDirectory("ddev-path-dir-");
        final Path executableDir = Files.createTempDirectory("ddev-path-exec-");
        final Path subdirNamedDdev = Files.createDirectory(dirWithSubdir.resolve("ddev"));
        final Path executable = Files.createFile(executableDir.resolve("ddev"));
        Assertions.assertTrue(executable.toFile().setExecutable(true));

        try {
            final String path = File.pathSeparator + "/bad\0path" + File.pathSeparator + "relative/dir" + File.pathSeparator + dirWithSubdir + File.pathSeparator + executableDir;
            Assertions.assertEquals(executable.toAbsolutePath().toString(),
                    BinaryLocatorImpl.findInNativePath(path, null, File.pathSeparator, false));
            Assertions.assertNull(BinaryLocatorImpl.findInNativePath(dirWithSubdir.toString(), null, File.pathSeparator, false));
            Assertions.assertNull(BinaryLocatorImpl.findInNativePath("", null, File.pathSeparator, false));
            Assertions.assertNull(BinaryLocatorImpl.findInNativePath(null, null, File.pathSeparator, false));

            if (executable.toFile().setExecutable(false) && !Files.isExecutable(executable)) {
                Assertions.assertNull(BinaryLocatorImpl.findInNativePath(executableDir.toString(), null, File.pathSeparator, false));
            }
        } finally {
            Files.deleteIfExists(subdirNamedDdev);
            Files.deleteIfExists(executable);
            Files.deleteIfExists(dirWithSubdir);
            Files.deleteIfExists(executableDir);
        }
    }

    @Test
    void findsWindowsBinaryUsingPathExtAndQuotedDirs() throws IOException {
        final Path binDir = Files.createTempDirectory("ddev-win-path-");
        final Path exe = Files.createFile(binDir.resolve("ddev.exe"));

        try {
            final String quotedPath = "\"\";\";\"unclosed;\"" + binDir + "\"";
            Assertions.assertEquals(exe.toAbsolutePath().toString(),
                    BinaryLocatorImpl.findInNativePath(quotedPath, ".;exe;.EXE;.BAT", ";", true));
            Assertions.assertEquals(exe.toAbsolutePath().toString(),
                    BinaryLocatorImpl.findInNativePath(binDir.toString(), null, ";", true));
            Assertions.assertEquals(exe.toAbsolutePath().toString(),
                    BinaryLocatorImpl.findInNativePath(binDir.toString(), "   ", ";", true));
            Assertions.assertEquals(exe.toAbsolutePath().toString(),
                    BinaryLocatorImpl.findInNativePath(binDir.toString(), ".;exe", ";", true));
        } finally {
            Files.deleteIfExists(exe);
            Files.deleteIfExists(binDir);
        }
    }

    @Test
    void findsWslBinaryViaWhichIgnoringShellBanner() {
        final MockProcessExecutor mockProcessExecutor = (MockProcessExecutor) ApplicationManager.getApplication().getService(ProcessExecutor.class);
        mockProcessExecutor.addProcessOutput("which ddev", new ProcessOutput("Welcome to Ubuntu\n/home/linuxbrew/.linuxbrew/bin/ddev\n", "", 0, false, false));

        final WSLDistribution distribution = Mockito.mock(WSLDistribution.class);
        try (MockedStatic<WslPath> wslPath = Mockito.mockStatic(WslPath.class)) {
            wslPath.when(() -> WslPath.parseWindowsUncPath(WSL_PROJECT)).thenReturn(new WslPath("Ubuntu", "/home/user/project"));
            wslPath.when(() -> WslPath.getDistributionByWindowsUncPath(WSL_PROJECT)).thenReturn(distribution);

            Assertions.assertEquals("/home/linuxbrew/.linuxbrew/bin/ddev", BinaryLocatorImpl.findInPath(WSL_PROJECT, true));
        }
    }

    @Test
    void returnsNullWhenWslBinaryMissingOrTimedOutOrFails() {
        final MockProcessExecutor mockProcessExecutor = (MockProcessExecutor) ApplicationManager.getApplication().getService(ProcessExecutor.class);

        final WSLDistribution distribution = Mockito.mock(WSLDistribution.class);
        try (MockedStatic<WslPath> wslPath = Mockito.mockStatic(WslPath.class)) {
            wslPath.when(() -> WslPath.parseWindowsUncPath(WSL_PROJECT)).thenReturn(new WslPath("Ubuntu", "/home/user/project"));
            wslPath.when(() -> WslPath.getDistributionByWindowsUncPath(WSL_PROJECT)).thenReturn(distribution);

            mockProcessExecutor.addProcessOutput("which ddev", new ProcessOutput("", "", 1, false, false));
            Assertions.assertNull(BinaryLocatorImpl.findInPath(WSL_PROJECT, true));

            mockProcessExecutor.addProcessOutput("which ddev", new ProcessOutput("/usr/bin/ddev", "", 0, true, false));
            Assertions.assertNull(BinaryLocatorImpl.findInPath(WSL_PROJECT, true));

            mockProcessExecutor.addProcessOutput("which ddev", new ProcessOutput("/usr/bin/ddev", "", 0, false, true));
            Assertions.assertNull(BinaryLocatorImpl.findInPath(WSL_PROJECT, true));

            mockProcessExecutor.addProcessFailure("which ddev", new ExecutionException("not startable"));
            Assertions.assertNull(BinaryLocatorImpl.findInPath(WSL_PROJECT, true));
        }
    }

    @Test
    void resolvesNativePathFromEnvironment() throws IOException {
        final Path binDir = Files.createTempDirectory("ddev-env-path-");
        final Path unixBinary = Files.createFile(binDir.resolve("ddev"));
        final Path windowsBinary = Files.createFile(binDir.resolve("ddev.exe"));
        Assertions.assertTrue(unixBinary.toFile().setExecutable(true));

        try (MockedStatic<EnvironmentUtil> envUtil = Mockito.mockStatic(EnvironmentUtil.class);
             MockedStatic<WslPath> wslPath = Mockito.mockStatic(WslPath.class)) {
            envUtil.when(() -> EnvironmentUtil.getValue("PATH")).thenReturn(binDir.toString());
            envUtil.when(() -> EnvironmentUtil.getValue("PATHEXT")).thenReturn(".EXE");
            wslPath.when(() -> WslPath.parseWindowsUncPath("C:\\project")).thenReturn(null);

            Assertions.assertNotNull(new BinaryLocatorImpl().findInPath(this.getProject()));
            Assertions.assertEquals(unixBinary.toAbsolutePath().toString(),
                    BinaryLocatorImpl.findInPath("/home/user/project", false));
            Assertions.assertEquals(windowsBinary.toAbsolutePath().toString(),
                    BinaryLocatorImpl.findInPath(null, true));
            Assertions.assertEquals(windowsBinary.toAbsolutePath().toString(),
                    BinaryLocatorImpl.findInPath("C:\\project", true));
        } finally {
            Files.deleteIfExists(unixBinary);
            Files.deleteIfExists(windowsBinary);
            Files.deleteIfExists(binDir);
        }
    }

    @Test
    void doesNotFallBackToNativePathForMissingWslDistribution() {
        try (MockedStatic<WslPath> wslPath = Mockito.mockStatic(WslPath.class);
             MockedStatic<EnvironmentUtil> envUtil = Mockito.mockStatic(EnvironmentUtil.class)) {
            wslPath.when(() -> WslPath.parseWindowsUncPath(WSL_PROJECT)).thenReturn(new WslPath("Ubuntu", "/home/user/project"));
            wslPath.when(() -> WslPath.getDistributionByWindowsUncPath(WSL_PROJECT)).thenReturn(null);

            Assertions.assertNull(BinaryLocatorImpl.findInPath(WSL_PROJECT, true));
            envUtil.verifyNoInteractions();
        }
    }
}
