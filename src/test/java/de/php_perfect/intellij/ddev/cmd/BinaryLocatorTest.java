package de.php_perfect.intellij.ddev.cmd;

import com.intellij.execution.ExecutionException;
import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.execution.process.ProcessOutput;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.util.SystemInfo;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

final class BinaryLocatorTest extends BasePlatformTestCase {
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
    void findBinary() {
        String expectedLookup = SystemInfo.isWindows ? "where $PATH:ddev" : "which ddev";

        ProcessOutput processOutput = new ProcessOutput("/foo/bar/bin/ddev\n/other/ddev\n", "", 0, false, false);

        MockProcessExecutor mockProcessExecutor = (MockProcessExecutor) ApplicationManager.getApplication().getService(ProcessExecutor.class);
        mockProcessExecutor.addProcessOutput(expectedLookup, processOutput);

        Assertions.assertEquals("/foo/bar/bin/ddev", new BinaryLocatorImpl().findInPath(getProject()));
    }

    @Test
    void isNotInstalled() {
        String expectedLookup = SystemInfo.isWindows ? "where $PATH:ddev" : "which ddev";

        ProcessOutput processOutput = new ProcessOutput("", "", 1, false, false);

        MockProcessExecutor mockProcessExecutor = (MockProcessExecutor) ApplicationManager.getApplication().getService(ProcessExecutor.class);
        mockProcessExecutor.addProcessOutput(expectedLookup, processOutput);

        Assertions.assertNull(new BinaryLocatorImpl().findInPath(getProject()));
    }

    @Test
    void lookupFailure() {
        final String expectedLookup = SystemInfo.isWindows ? "where $PATH:ddev" : "which ddev";

        MockProcessExecutor mockProcessExecutor = (MockProcessExecutor) ApplicationManager.getApplication().getService(ProcessExecutor.class);
        mockProcessExecutor.addProcessFailure(expectedLookup, new ExecutionException("not startable"));

        Assertions.assertNull(new BinaryLocatorImpl().findInPath(getProject()));
    }

    @Test
    void windowsLookupScopesWhereToPathOutsideProjectDirectory() {
        final GeneralCommandLine cmd = BinaryLocatorImpl.buildLookupCommand("where", "/untrusted/repo");

        Assertions.assertEquals("where $PATH:ddev", cmd.getCommandLineString());
        Assertions.assertNotNull(cmd.getWorkDirectory());
        Assertions.assertNotEquals("/untrusted/repo", cmd.getWorkDirectory().getPath());
    }

    @Test
    void rejectsPartialResultsEvenWithAZeroExitCode() {
        final var executor = (MockProcessExecutor) ProcessExecutor.getInstance();
        final String lookup = SystemInfo.isWindows ? "where $PATH:ddev" : "which ddev";
        for (boolean timeout : new boolean[]{true, false}) {
            executor.addProcessOutput(lookup, new ProcessOutput("/usr/bin/ddev\n", "", 0, timeout, !timeout));
            Assertions.assertNull(new BinaryLocatorImpl().findInPath(getProject()));
        }
    }

    @Test
    void skipsLoginMessagesAndRelativeExecutables() {
        final var executor = (MockProcessExecutor) ProcessExecutor.getInstance();
        final String lookup = SystemInfo.isWindows ? "where $PATH:ddev" : "which ddev";
        executor.addProcessOutput(lookup, new ProcessOutput("Welcome!\n./ddev\n/opt/DDEV Apps/bin/ddev\n", "", 0, false, false));
        Assertions.assertEquals("/opt/DDEV Apps/bin/ddev", new BinaryLocatorImpl().findInPath(getProject()));
    }

    @Test
    void acceptsWindowsAndWslPathsWhileRejectingShellNoise() {
        for (String path : java.util.List.of("C:\\Program Files\\DDEV\\ddev.EXE", "\\\\server\\DDEV\\ddev.cmd", "/opt/bin/ddev")) {
            Assertions.assertTrue(BinaryLocatorImpl.isAbsoluteDdevPath(path), path);
        }
        for (String line : java.util.List.of("Welcome!", "ddev", "./ddev", "C:ddev.exe", "/bin/sh: profile warning", "/root/\0/ddev")) {
            Assertions.assertFalse(BinaryLocatorImpl.isAbsoluteDdevPath(line), line);
        }
    }
}
