package de.php_perfect.intellij.ddev.remote;

import com.intellij.execution.CantRunException;
import com.intellij.execution.ExecutionException;
import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.execution.process.ProcessOutput;
import com.intellij.openapi.project.Project;
import com.intellij.testFramework.ServiceContainerUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import de.php_perfect.intellij.ddev.cmd.CommandLineRedactor;
import de.php_perfect.intellij.ddev.cmd.Description;
import de.php_perfect.intellij.ddev.state.DdevStateManager;
import de.php_perfect.intellij.ddev.state.State;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.mockito.Mockito;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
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
    void requireRunningFailsWhenBinaryNotConfigured() {
        mockDdevState(null, true, Description.Status.RUNNING);

        final DdevContainerExecutor executor = new DdevContainerExecutorImpl(this.getProject());
        final ExecutionException ex = Assertions.assertThrows(ExecutionException.class, executor::requireRunningDdevBinary);
        Assertions.assertNotNull(ex.getMessage());

        final State blankState = Mockito.mock(State.class);
        Mockito.when(blankState.isBinaryConfigured()).thenReturn(true);
        Mockito.when(blankState.getDdevBinary()).thenReturn("   ");
        final DdevStateManager stateManager = Mockito.mock(DdevStateManager.class);
        Mockito.when(stateManager.getState()).thenReturn(blankState);
        ServiceContainerUtil.replaceService(this.getProject(), DdevStateManager.class, stateManager, this.getTestRootDisposable());
        Assertions.assertThrows(ExecutionException.class, executor::requireRunningDdevBinary);
    }

    @Test
    void requireRunningFailsWhenProjectNotConfigured() {
        mockDdevState("/usr/bin/ddev", false, Description.Status.RUNNING);

        final DdevContainerExecutor executor = new DdevContainerExecutorImpl(this.getProject());
        final ExecutionException ex = Assertions.assertThrows(ExecutionException.class, executor::requireRunningDdevBinary);
        Assertions.assertNotNull(ex.getMessage());
    }

    @Test
    void requireRunningFailsWhenDescriptionNull() {
        final State state = Mockito.mock(State.class);
        Mockito.when(state.isBinaryConfigured()).thenReturn(true);
        Mockito.when(state.getDdevBinary()).thenReturn("/usr/bin/ddev");
        Mockito.when(state.isConfigured()).thenReturn(true);
        Mockito.when(state.getDescription()).thenReturn(null);

        final DdevStateManager stateManager = Mockito.mock(DdevStateManager.class);
        Mockito.when(stateManager.getState()).thenReturn(state);
        ServiceContainerUtil.replaceService(this.getProject(), DdevStateManager.class, stateManager, this.getTestRootDisposable());

        final DdevContainerExecutor executor = new DdevContainerExecutorImpl(this.getProject());
        final ExecutionException ex = Assertions.assertThrows(ExecutionException.class, executor::requireRunningDdevBinary);
        Assertions.assertTrue(ex.getMessage().contains("not running"));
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
        Mockito.when(state.isBinaryConfigured()).thenReturn(binary != null && !binary.isBlank());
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
                        "--json-output=false",
                        "-q", "--",
                        "exec env 'JETBRAINS_REMOTE_RUN=1' 'XDEBUG_MODE=debug' 'php8.3' '-v' '-d' 'display_errors=1'"
                ),
                cmd.getParametersList().getList()
        );

        final GeneralCommandLine internalCmd = DdevContainerExecutorImpl.buildExecCommandLine(
                "/usr/bin/ddev",
                "/tmp/project",
                "web",
                null,
                DdevContainerExecutorImpl.buildPosixCommand(Map.of(), "test", List.of("-d", "/tmp")),
                true
        );
        Assertions.assertTrue(internalCmd.getParametersList().getList().contains("--skip-hooks"));
        Assertions.assertTrue(internalCmd.getParametersList().getList().contains("--json-output=false"));
    }

    @Test
    void buildsExecCommandLineDefaultsServiceAndOmitsBlankOptions() {
        final Map<String, String> env = new HashMap<>();
        env.put("", "ignored");
        env.put(null, "ignored");
        env.put("NULL_VAL", null);
        env.put("PATH", "   ");

        final GeneralCommandLine cmd = DdevContainerExecutorImpl.buildExecCommandLine(
                "/usr/bin/ddev",
                null,
                "   ",
                null,
                env,
                "php",
                List.of()
        );

        Assertions.assertNull(cmd.getWorkDirectory());
        Assertions.assertEquals(
                List.of("exec", "-s", "web", "--json-output=false", "-q", "--", "exec 'php'"),
                cmd.getParametersList().getList()
        );

        final GeneralCommandLine blankOptions = DdevContainerExecutorImpl.buildExecCommandLine(
                "/usr/bin/ddev",
                "   ",
                "web",
                "   ",
                Map.of(),
                "php",
                List.of()
        );
        Assertions.assertNull(blankOptions.getWorkDirectory());
        Assertions.assertEquals(List.of("exec", "-s", "web", "--json-output=false", "-q", "--", "exec 'php'"), blankOptions.getParametersList().getList());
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
                        "--json-output=false",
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
    void buildExecCommandLineRedactsCredentialsThroughCommandLineRedactor() {
        final Map<String, String> env = new LinkedHashMap<>();
        env.put("APP_KEY", "base64:exec-app-key");
        env.put("PWD", "/var/www/html");

        final GeneralCommandLine cmd = DdevContainerExecutorImpl.buildExecCommandLine(
                "/usr/bin/ddev",
                "/tmp/project",
                "web",
                "/var/www/html",
                env,
                "mysql",
                List.of("-uroot", "-pEXEC_SECRET", "--author=Jane")
        );

        final String described = CommandLineRedactor.describe(cmd);
        Assertions.assertTrue(described.contains("APP_KEY=<redacted>"), described);
        Assertions.assertTrue(described.contains("PWD=/var/www/html"), described);
        Assertions.assertTrue(described.contains("-p<redacted>"), described);
        Assertions.assertTrue(described.contains("--author=Jane"), described);
        Assertions.assertFalse(described.contains("exec-app-key"), described);
        Assertions.assertFalse(described.contains("EXEC_SECRET"), described);

        final String summary = DdevContainerExecutorImpl.describeExecSummary(
                "web", "/var/www/html", env, "mysql", List.of("-uroot", "-pEXEC_SECRET", "--author=Jane"));
        Assertions.assertTrue(summary.contains("executable=mysql"), summary);
        Assertions.assertTrue(summary.contains("envKeys=[APP_KEY, PWD]"), summary);
        Assertions.assertTrue(summary.contains("argCount=3"), summary);
        Assertions.assertFalse(summary.contains("exec-app-key"), summary);
        Assertions.assertFalse(summary.contains("EXEC_SECRET"), summary);
        final String custom = DdevContainerExecutorImpl.describeExecSummary(
                "custom --token=PRIVATE", "/PRIVATE", Map.of("NAME=PRIVATE", "value"),
                "bash -c PRIVATE", List.of("PRIVATE"));
        Assertions.assertFalse(custom.contains("PRIVATE"), custom);
    }

    @Test
    void translatesProjectPathsBidirectionally() {
        final DdevContainerExecutorImpl executor = new DdevContainerExecutorImpl(this.getProject());
        final String basePath = this.getProject().getBasePath();
        Assertions.assertNotNull(basePath);

        Assertions.assertNull(executor.translateToRemotePath(null));
        Assertions.assertNull(executor.translateToRemotePath("  "));
        Assertions.assertEquals("/var/www/html", executor.translateToRemotePath(basePath));
        Assertions.assertEquals("/var/www/html", executor.translateToRemotePath(basePath + "/"));
        Assertions.assertEquals("/var/www/html/src/index.php", executor.translateToRemotePath(basePath + "/src/index.php"));
        Assertions.assertNull(executor.translateToRemotePath(basePath + "2/src/index.php"));
        Assertions.assertNull(executor.translateToRemotePath("/opt/phpstorm/plugins/javascript"));
        Assertions.assertNull(executor.translateToRemotePath("/tmp/some-upload"));
        Assertions.assertNull(executor.translateToRemotePath("/completely/unrelated/path"));

        Assertions.assertNull(executor.translateToLocalPath(null));
        Assertions.assertNull(executor.translateToLocalPath("  "));
        Assertions.assertEquals(basePath, executor.translateToLocalPath("/var/www/html"));
        Assertions.assertEquals(basePath, executor.translateToLocalPath("/var/www/html/"));
        Assertions.assertEquals(basePath + "/src/index.php", executor.translateToLocalPath("/var/www/html/src/index.php"));
        Assertions.assertNull(executor.translateToLocalPath("/var/www/html2/index.php"));
        Assertions.assertNull(executor.translateToLocalPath("/tmp/other"));
        Assertions.assertNull(executor.translateToRemotePath("/"));

        final Project noBaseProject = Mockito.mock(Project.class);
        Mockito.when(noBaseProject.getBasePath()).thenReturn(null);
        final DdevContainerExecutorImpl noBaseExecutor = new DdevContainerExecutorImpl(noBaseProject);
        Assertions.assertNull(noBaseExecutor.translateToRemotePath("/some/path"));
        Assertions.assertNull(noBaseExecutor.translateToLocalPath("/var/www/html"));

        Mockito.when(noBaseProject.getBasePath()).thenReturn("   ");
        Assertions.assertNull(noBaseExecutor.translateToRemotePath("/some/path"));
        Assertions.assertNull(noBaseExecutor.translateToLocalPath("/var/www/html"));
    }

    @Test
    void writesDirectoryAndSingleFileAsValidTarArchive() throws IOException {
        final Path tempDir = Files.createTempDirectory("ddev-tar-test");
        try {
            final Path regularFile = tempDir.resolve("a.txt");
            Files.writeString(regularFile, "hello", StandardCharsets.UTF_8);
            final Path execFile = tempDir.resolve("run.sh");
            Files.writeString(execFile, "#!/bin/sh\necho hi\n", StandardCharsets.UTF_8);
            Assertions.assertTrue(execFile.toFile().setExecutable(true));
            Files.createDirectories(tempDir.resolve("nested"));
            Files.writeString(tempDir.resolve("nested/b.php"), "<?php echo 1;", StandardCharsets.UTF_8);

            try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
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
                Assertions.assertTrue(extracted.containsKey("run.sh"));
            }

            try (ByteArrayOutputStream singleOut = new ByteArrayOutputStream()) {
                DdevContainerExecutorImpl.writeDirectoryAsTar(regularFile, singleOut);
                try (TarArchiveInputStream tarIn = new TarArchiveInputStream(new ByteArrayInputStream(singleOut.toByteArray()))) {
                    final TarArchiveEntry entry = tarIn.getNextEntry();
                    Assertions.assertNotNull(entry);
                    Assertions.assertEquals("a.txt", entry.getName());
                    Assertions.assertEquals("hello", new String(tarIn.readAllBytes(), StandardCharsets.UTF_8));
                }
            }
        } finally {
            deleteRecursively(tempDir);
        }
    }

    @Test
    @DisabledOnOs(OS.WINDOWS)
    void executesCommandsAndTransfersFilesThroughFakeDdevBinary() throws Exception {
        final Path sandbox = Files.createTempDirectory("ddev-fake-bin");
        Files.createDirectories(Path.of(this.getProject().getBasePath()));
        try {
            final Path fakeDdev = createFakeDdevScript(sandbox, false);
            mockDdevState(fakeDdev.toString(), true, Description.Status.RUNNING);

            final DdevContainerExecutorImpl executor = new DdevContainerExecutorImpl(this.getProject());

            final ProcessOutput output = executor.executeAndCapture("web", null, Map.of("MY_VAR", "42"), "sh", List.of("-c", "echo $MY_VAR"));
            Assertions.assertEquals(0, output.getExitCode());
            Assertions.assertEquals("42", output.getStdout().trim());

            // Upload & download single file
            final Path remoteFile = sandbox.resolve("remote-root/sub/hello.txt");
            executor.uploadFile("web", "payload".getBytes(StandardCharsets.UTF_8), remoteFile.toString());
            Assertions.assertEquals("payload", Files.readString(remoteFile, StandardCharsets.UTF_8));

            final byte[] downloaded = executor.downloadFile("web", remoteFile.toString());
            Assertions.assertEquals("payload", new String(downloaded, StandardCharsets.UTF_8));

            // Upload directory with caching, cache hit, cache invalidation on missing dir, and clearUploadCache
            final Path localUpload = sandbox.resolve("local-upload");
            Files.createDirectories(localUpload.resolve("dir"));
            Files.writeString(localUpload.resolve("dir/file.txt"), "v1", StandardCharsets.UTF_8);

            final Path remoteUpload = sandbox.resolve("remote-upload");
            executor.uploadDirectory("web", localUpload, remoteUpload.toString(), "cache-key-1");
            Assertions.assertEquals("v1", Files.readString(remoteUpload.resolve("dir/file.txt"), StandardCharsets.UTF_8));

            // Modify local file: cache hit should skip re-upload while remote dir exists
            Files.writeString(localUpload.resolve("dir/file.txt"), "v2", StandardCharsets.UTF_8);
            executor.uploadDirectory("web", localUpload, remoteUpload.toString(), "cache-key-1");
            Assertions.assertEquals("v1", Files.readString(remoteUpload.resolve("dir/file.txt"), StandardCharsets.UTF_8));

            // Delete remote dir: stale cache entry should detect missing dir and re-upload
            executor.deleteRemotePath("web", remoteUpload.toString());
            Assertions.assertFalse(Files.exists(remoteUpload));
            executor.uploadDirectory("web", localUpload, remoteUpload.toString(), "cache-key-1");
            Assertions.assertEquals("v2", Files.readString(remoteUpload.resolve("dir/file.txt"), StandardCharsets.UTF_8));

            // clearUploadCache forces re-upload; uncached upload (null cacheKey) also succeeds
            Files.writeString(localUpload.resolve("dir/file.txt"), "v3", StandardCharsets.UTF_8);
            executor.clearUploadCache();
            executor.uploadDirectory("web", localUpload, remoteUpload.toString(), "cache-key-1");
            Assertions.assertEquals("v3", Files.readString(remoteUpload.resolve("dir/file.txt"), StandardCharsets.UTF_8));
            executor.uploadDirectory("web", localUpload, remoteUpload.toString(), null);

            // Download directory
            final Path localDownload = sandbox.resolve("local-download");
            executor.downloadDirectory("web", remoteUpload.toString(), localDownload);
            Assertions.assertEquals("v3", Files.readString(localDownload.resolve("dir/file.txt"), StandardCharsets.UTF_8));

            // Missing local dir throws IOException
            final Path missingDir = sandbox.resolve("does-not-exist");
            Assertions.assertThrows(IOException.class, () -> executor.uploadDirectory("web", missingDir, remoteUpload.toString(), null));
        } finally {
            deleteRecursively(sandbox);
        }
    }

    @Test
    @DisabledOnOs(OS.WINDOWS)
    void openTcpTunnelStreamsLargePayloadsAndHandlesClosedPortsViaNodeBridge() throws Exception {
        final Path sandbox = Files.createTempDirectory("ddev-tunnel-bin");
        Files.createDirectories(Path.of(this.getProject().getBasePath()));
        try {
            final Path fakeDdev = createFakeDdevScript(sandbox, false);
            mockDdevState(fakeDdev.toString(), true, Description.Status.RUNNING);
            final DdevContainerExecutorImpl executor = new DdevContainerExecutorImpl(this.getProject());

            final String expectedPayload = "chunk-0123456789abcdef\n".repeat(4000);
            try (ServerSocket backend = new ServerSocket(0, 10, InetAddress.getLoopbackAddress())) {
                final int backendPort = backend.getLocalPort();
                final Thread serverThread = new Thread(() -> {
                    try (Socket peer = backend.accept()) {
                        final byte[] request = peer.getInputStream().readAllBytes();
                        final OutputStream out = peer.getOutputStream();
                        out.write(request);
                        out.write(expectedPayload.getBytes(StandardCharsets.UTF_8));
                        out.flush();
                    } catch (IOException ignored) {
                        // Server closed
                    }
                }, "test-tcp-backend");
                serverThread.setDaemon(true);
                serverThread.start();

                final Process tunnel = executor.openTcpTunnel("web", backendPort);
                try {
                    try (OutputStream stdin = tunnel.getOutputStream()) {
                        stdin.write("HEADER:".getBytes(StandardCharsets.UTF_8));
                        stdin.flush();
                    }
                    final String received = new String(tunnel.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
                    Assertions.assertEquals(0, tunnel.waitFor());
                    Assertions.assertEquals("HEADER:" + expectedPayload, received);
                } finally {
                    tunnel.destroyForcibly();
                }
                serverThread.join(5_000);
            }

            // Closed port exits non-zero cleanly
            final int closedPort;
            try (ServerSocket tmp = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
                closedPort = tmp.getLocalPort();
            }
            final Process failedTunnel = executor.openTcpTunnel("web", closedPort);
            try {
                Assertions.assertNotEquals(0, failedTunnel.waitFor());
            } finally {
                failedTunnel.destroyForcibly();
            }
        } finally {
            deleteRecursively(sandbox);
        }
    }

    @Test
    @DisabledOnOs(OS.WINDOWS)
    void transferOperationsThrowIoExceptionWhenDdevExitsNonZero() throws Exception {
        final Path sandbox = Files.createTempDirectory("ddev-fail-bin");
        Files.createDirectories(Path.of(this.getProject().getBasePath()));
        try {
            final Path failingDdev = createFakeDdevScript(sandbox, true);
            mockDdevState(failingDdev.toString(), true, Description.Status.RUNNING);

            final DdevContainerExecutorImpl executor = new DdevContainerExecutorImpl(this.getProject());
            final Path localDir = sandbox.resolve("src");
            Files.createDirectories(localDir);
            Files.writeString(localDir.resolve("a.txt"), "x", StandardCharsets.UTF_8);

            Assertions.assertThrows(IOException.class, () -> executor.uploadDirectory("web", localDir, "/tmp/out", null));
            Assertions.assertThrows(IOException.class, () -> executor.uploadFile("web", new byte[]{1, 2}, "/tmp/out/f"));
            Assertions.assertThrows(IOException.class, () -> executor.downloadFile("web", "/tmp/out/f"));
            final IOException dlDirErr = Assertions.assertThrows(IOException.class, () -> executor.downloadDirectory("web", "/tmp/out", sandbox.resolve("dl")));
            Assertions.assertTrue(dlDirErr.getMessage().contains("simulated failure"));

            // Silent failure without stderr still produces a clean transfer error
            final Path silentFail = sandbox.resolve("silent-fail.sh");
            Files.writeString(silentFail, "#!/bin/sh\nexit 2\n", StandardCharsets.UTF_8);
            Assertions.assertTrue(silentFail.toFile().setExecutable(true));
            mockDdevState(silentFail.toString(), true, Description.Status.RUNNING);
            final IOException silentErr = Assertions.assertThrows(IOException.class, () -> executor.downloadFile("web", "/tmp/out/f"));
            Assertions.assertTrue(silentErr.getMessage().contains("exit 2"));
        } finally {
            deleteRecursively(sandbox);
        }
    }

    @Test
    void missingBinaryOnDiskThrowsCantRunException() throws IOException {
        Files.createDirectories(Path.of(this.getProject().getBasePath()));
        mockDdevState("/nonexistent/ddev-missing-binary", true, Description.Status.RUNNING);

        final DdevContainerExecutorImpl executor = new DdevContainerExecutorImpl(this.getProject());
        final CantRunException startEx = Assertions.assertThrows(
                CantRunException.class,
                () -> executor.startExecProcess("web", null, Map.of(), "php", List.of("-v"))
        );
        Assertions.assertTrue(startEx.getMessage().contains("Could not start DDEV"));

        final CantRunException captureEx = Assertions.assertThrows(
                CantRunException.class,
                () -> executor.executeAndCapture("web", null, Map.of(), "php", List.of("-v"))
        );
        Assertions.assertTrue(captureEx.getMessage().contains("Could not start DDEV"));
    }

    @Test
    @DisabledOnOs(OS.WINDOWS)
    void hangingDdevTimesOutCleanly() throws IOException {
        final Path sandbox = Files.createTempDirectory("ddev-timeout-bin");
        Files.createDirectories(Path.of(this.getProject().getBasePath()));
        try {
            final Path slowDdev = sandbox.resolve("slow-ddev.sh");
            Files.writeString(slowDdev, "#!/bin/sh\nsleep 5\n", StandardCharsets.UTF_8);
            Assertions.assertTrue(slowDdev.toFile().setExecutable(true));
            mockDdevState(slowDdev.toString(), true, Description.Status.RUNNING);

            final DdevContainerExecutorImpl executor = new DdevContainerExecutorImpl(this.getProject(), 150);
            final CantRunException captureTimeout = Assertions.assertThrows(
                    CantRunException.class,
                    () -> executor.executeAndCapture("web", null, Map.of(), "php", List.of("-v"))
            );
            Assertions.assertTrue(captureTimeout.getMessage().contains("Timed out"));

            final IOException transferTimeout = Assertions.assertThrows(
                    IOException.class,
                    () -> executor.downloadFile("web", "/tmp/file")
            );
            Assertions.assertTrue(transferTimeout.getMessage().contains("Timed out"));
        } finally {
            deleteRecursively(sandbox);
        }
    }

    private static Path createFakeDdevScript(Path dir, boolean alwaysFail) throws IOException {
        final Path script = dir.resolve(alwaysFail ? "fake-ddev-fail.sh" : "fake-ddev.sh");
        final String body = alwaysFail
                ? """
                  #!/bin/sh
                  case "$*" in
                    *tar\\ -xf*|*cat\\ \\>*) cat >/dev/null ;;
                    *tar\\ -cf*) printf 'not-a-tar-stream' ;;
                  esac
                  echo 'simulated failure' >&2
                  exit 1
                  """
                : """
                  #!/bin/sh
                  while [ $# -gt 0 ]; do
                    if [ "$1" = "--" ]; then shift; break; fi
                    shift
                  done
                  exec sh -c "$1"
                  """;
        Files.writeString(script, body, StandardCharsets.UTF_8);
        Assertions.assertTrue(script.toFile().setExecutable(true));
        return script;
    }

    private static void deleteRecursively(Path dir) throws IOException {
        if (!Files.exists(dir)) {
            return;
        }
        try (var walk = Files.walk(dir)) {
            walk.sorted((a, b) -> b.compareTo(a)).forEach(p -> p.toFile().delete());
        }
    }
}
