package de.php_perfect.intellij.ddev.remote;

import com.intellij.execution.ExecutionException;
import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.testFramework.ServiceContainerUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import de.php_perfect.intellij.ddev.cmd.Description;
import de.php_perfect.intellij.ddev.state.DdevStateManager;
import de.php_perfect.intellij.ddev.state.State;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class DdevContainerExecutorImplTest extends BasePlatformTestCase {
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
    void requireRunningFailsWhenStopped() {
        mockDdevState("/usr/bin/ddev", true, Description.Status.STOPPED);

        final DdevContainerExecutor executor = new DdevContainerExecutorImpl(this.getProject());
        final ExecutionException ex = Assertions.assertThrows(ExecutionException.class, executor::requireRunningDdevBinary);
        Assertions.assertTrue(ex.getMessage().contains("not running"));
    }

    @Test
    void requireRunningSucceedsWhenRunning() throws ExecutionException {
        mockDdevState("/usr/bin/ddev", true, Description.Status.RUNNING);

        final DdevContainerExecutor executor = new DdevContainerExecutorImpl(this.getProject());
        Assertions.assertEquals("/usr/bin/ddev", executor.requireRunningDdevBinary());
    }

    private void mockDdevState(String binary, boolean configured, Description.Status status) {
        final State state = Mockito.mock(State.class);
        Mockito.when(state.isBinaryConfigured()).thenReturn(binary != null && !binary.isEmpty());
        Mockito.when(state.getDdevBinary()).thenReturn(binary);
        Mockito.when(state.isConfigured()).thenReturn(configured);
        Mockito.when(state.getDescription()).thenReturn(Description.builder().name("demo").status(status).build());

        final DdevStateManager stateManager = Mockito.mock(DdevStateManager.class);
        Mockito.when(stateManager.getState()).thenReturn(state);
        ServiceContainerUtil.replaceService(this.getProject(), DdevStateManager.class, stateManager, this.getTestRootDisposable());
    }

    @Test
    void buildsPosixExecCommandLineWithEnvAndSeparator() {
        final Map<String, String> env = new LinkedHashMap<>();
        env.put("JETBRAINS_REMOTE_RUN", "1");
        env.put("XDEBUG_MODE", "debug");

        final GeneralCommandLine cmd = DdevContainerExecutorImpl.buildExecCommandLine(
                "/usr/bin/ddev",
                "/tmp/project",
                "web",
                "/var/www/html/sub",
                env,
                "php8.3",
                List.of("-v", "-d", "display_errors=1")
        );

        Assertions.assertEquals("/usr/bin/ddev", cmd.getExePath());
        Assertions.assertEquals("true", cmd.getEnvironment().get("DDEV_NONINTERACTIVE"));
        Assertions.assertEquals(
                List.of(
                        "exec", "-s", "web",
                        "-d", "/var/www/html/sub",
                        "-q", "--",
                        "exec env 'JETBRAINS_REMOTE_RUN=1' 'XDEBUG_MODE=debug' 'php8.3' '-v' '-d' 'display_errors=1'"
                ),
                cmd.getParametersList().getList()
        );
    }

    @Test
    void prependsPathWithoutClobberingContainerPath() {
        final Map<String, String> env = new LinkedHashMap<>();
        env.put("PATH", "/usr/local/bin");
        env.put("NODE_ENV", "test");

        final GeneralCommandLine cmd = DdevContainerExecutorImpl.buildExecCommandLine(
                "/usr/bin/ddev",
                "/tmp/project",
                "web",
                "/var/www/html",
                env,
                "node",
                List.of("-v")
        );

        Assertions.assertEquals(
                List.of(
                        "exec", "-s", "web",
                        "-d", "/var/www/html",
                        "-q", "--",
                        "PATH='/usr/local/bin':\"$PATH\" exec env 'NODE_ENV=test' 'node' '-v'"
                ),
                cmd.getParametersList().getList()
        );
    }

    @Test
    void quotesArgumentsWithSingleQuotesSafely() {
        Assertions.assertEquals("'a'\"'\"'b'", DdevContainerExecutorImpl.shellQuote("a'b"));
    }

    @Test
    void translatesProjectPathsBidirectionally() {
        final DdevContainerExecutorImpl executor = new DdevContainerExecutorImpl(this.getProject());
        final String basePath = this.getProject().getBasePath();
        Assertions.assertNotNull(basePath);

        Assertions.assertEquals("/var/www/html", executor.translateToRemotePath(basePath));
        Assertions.assertEquals("/var/www/html/src/index.php", executor.translateToRemotePath(basePath + "/src/index.php"));
        Assertions.assertNull(executor.translateToRemotePath("/opt/phpstorm/plugins/javascript"));
        Assertions.assertNull(executor.translateToRemotePath("/tmp/some-upload"));
        Assertions.assertNull(executor.translateToRemotePath("/completely/unrelated/path"));

        Assertions.assertEquals(basePath, executor.translateToLocalPath("/var/www/html"));
        Assertions.assertEquals(basePath + "/src/index.php", executor.translateToLocalPath("/var/www/html/src/index.php"));
        Assertions.assertNull(executor.translateToLocalPath("/tmp/other"));
    }

    @Test
    void writesDirectoryAsValidTarArchive() throws IOException {
        final Path tempDir = Files.createTempDirectory("ddev-tar-test");
        try {
            Files.writeString(tempDir.resolve("a.txt"), "hello", StandardCharsets.UTF_8);
            Files.createDirectories(tempDir.resolve("nested"));
            Files.writeString(tempDir.resolve("nested/b.php"), "<?php echo 1;", StandardCharsets.UTF_8);

            final ByteArrayOutputStream out = new ByteArrayOutputStream();
            DdevContainerExecutorImpl.writeDirectoryAsTar(tempDir, out);

            final Map<String, String> extracted = new HashMap<>();
            try (TarArchiveInputStream tarIn = new TarArchiveInputStream(new ByteArrayInputStream(out.toByteArray()))) {
                TarArchiveEntry entry;
                while ((entry = tarIn.getNextEntry()) != null) {
                    if (!entry.isDirectory()) {
                        extracted.put(entry.getName(), new String(tarIn.readAllBytes(), StandardCharsets.UTF_8));
                    }
                }
            }

            Assertions.assertEquals("hello", extracted.get("a.txt"));
            Assertions.assertEquals("<?php echo 1;", extracted.get("nested/b.php"));
        } finally {
            Files.walk(tempDir).sorted((a, b) -> b.compareTo(a)).forEach(p -> p.toFile().delete());
        }
    }
}
