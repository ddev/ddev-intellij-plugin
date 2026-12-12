package de.php_perfect.intellij.ddev.cmd;

import com.intellij.execution.ExecutionException;
import com.intellij.execution.configurations.PathEnvironmentVariableUtil;
import com.intellij.execution.process.ProcessOutput;
import com.intellij.execution.wsl.WSLDistribution;
import com.intellij.execution.wsl.WslPath;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.io.File;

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
    void findsNativeBinaryInPath() {
        final File expected = new File("/foo/bar/bin/ddev");
        try (MockedStatic<PathEnvironmentVariableUtil> pathUtil = Mockito.mockStatic(PathEnvironmentVariableUtil.class)) {
            pathUtil.when(() -> PathEnvironmentVariableUtil.findExecutableInPathOnAnyOS("ddev")).thenReturn(expected);

            Assertions.assertEquals(expected.getAbsolutePath(), BinaryLocatorImpl.findInPath("/home/user/project", false));
        }
    }

    @Test
    void returnsNullWhenNativeBinaryNotInPath() {
        try (MockedStatic<PathEnvironmentVariableUtil> pathUtil = Mockito.mockStatic(PathEnvironmentVariableUtil.class)) {
            pathUtil.when(() -> PathEnvironmentVariableUtil.findExecutableInPathOnAnyOS("ddev")).thenReturn(null);

            Assertions.assertNull(BinaryLocatorImpl.findInPath("/home/user/project", false));
        }
    }

    @Test
    void findsWslBinaryViaWhichIgnoringShellBanner() {
        final MockProcessExecutor mockProcessExecutor = (MockProcessExecutor) ApplicationManager.getApplication().getService(ProcessExecutor.class);
        mockProcessExecutor.addProcessOutput("which ddev", new ProcessOutput("Welcome to Ubuntu\n/home/linuxbrew/.linuxbrew/bin/ddev\n", "", 0, false, false));

        try (MockedStatic<WslPath> wslPath = Mockito.mockStatic(WslPath.class)) {
            wslPath.when(() -> WslPath.parseWindowsUncPath(WSL_PROJECT)).thenReturn(new WslPath("Ubuntu", "/home/user/project"));
            wslPath.when(() -> WslPath.getDistributionByWindowsUncPath(WSL_PROJECT)).thenReturn(Mockito.mock(WSLDistribution.class));

            Assertions.assertEquals("/home/linuxbrew/.linuxbrew/bin/ddev", BinaryLocatorImpl.findInPath(WSL_PROJECT, true));
        }
    }

    @Test
    void returnsNullWhenWslBinaryMissingOrTimedOutOrFails() {
        final MockProcessExecutor mockProcessExecutor = (MockProcessExecutor) ApplicationManager.getApplication().getService(ProcessExecutor.class);

        try (MockedStatic<WslPath> wslPath = Mockito.mockStatic(WslPath.class)) {
            wslPath.when(() -> WslPath.parseWindowsUncPath(WSL_PROJECT)).thenReturn(new WslPath("Ubuntu", "/home/user/project"));
            wslPath.when(() -> WslPath.getDistributionByWindowsUncPath(WSL_PROJECT)).thenReturn(Mockito.mock(WSLDistribution.class));

            mockProcessExecutor.addProcessOutput("which ddev", new ProcessOutput("", "", 1, false, false));
            Assertions.assertNull(BinaryLocatorImpl.findInPath(WSL_PROJECT, true));

            mockProcessExecutor.addProcessOutput("which ddev", new ProcessOutput("/usr/bin/ddev", "", 0, true, false));
            Assertions.assertNull(BinaryLocatorImpl.findInPath(WSL_PROJECT, true));

            mockProcessExecutor.addProcessFailure("which ddev", new ExecutionException("not startable"));
            Assertions.assertNull(BinaryLocatorImpl.findInPath(WSL_PROJECT, true));
        }
    }

    @Test
    void doesNotFallBackToNativePathForMissingWslDistribution() {
        try (MockedStatic<WslPath> wslPath = Mockito.mockStatic(WslPath.class);
             MockedStatic<PathEnvironmentVariableUtil> pathUtil = Mockito.mockStatic(PathEnvironmentVariableUtil.class)) {
            wslPath.when(() -> WslPath.parseWindowsUncPath(WSL_PROJECT)).thenReturn(new WslPath("Ubuntu", "/home/user/project"));
            wslPath.when(() -> WslPath.getDistributionByWindowsUncPath(WSL_PROJECT)).thenReturn(null);

            Assertions.assertNull(BinaryLocatorImpl.findInPath(WSL_PROJECT, true));
            pathUtil.verifyNoInteractions();
        }
    }
}
