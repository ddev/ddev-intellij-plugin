package de.php_perfect.intellij.ddev.remote.target;

import com.intellij.execution.ExecutionException;
import de.php_perfect.intellij.ddev.remote.DdevContainerExecutor;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

final class DdevTargetPortForwarderTest {
    @Test
    void forwardsBidirectionalTrafficThroughTunnelProcess() throws Exception {
        final DdevContainerExecutor executor = Mockito.mock(DdevContainerExecutor.class);
        Mockito.when(executor.openTcpTunnel("web", 38165)).thenAnswer(inv -> createEchoTunnelProcess("tunnel-stderr\n"));

        try (DdevTargetPortForwarder forwarder = new DdevTargetPortForwarder(executor, "web", null, 38165)) {
            Assertions.assertTrue(forwarder.getLocalPort() > 0);

            try (Socket client = new Socket(ipv4Loopback(), forwarder.getLocalPort())) {
                client.setSoTimeout(5_000);
                final OutputStream out = client.getOutputStream();
                out.write("ping-hello".getBytes(StandardCharsets.UTF_8));
                out.flush();
                client.shutdownOutput();

                final String response = new String(client.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
                Assertions.assertEquals("echo:ping-hello", response);
            }
        }
        Mockito.verify(executor).openTcpTunnel("web", 38165);
    }

    @Test
    void fallsBackToEphemeralPortWhenPreferredPortIsOccupiedOrPrivileged() throws Exception {
        final DdevContainerExecutor executor = Mockito.mock(DdevContainerExecutor.class);

        try (ServerSocket occupied = new ServerSocket(0, 10, ipv4Loopback())) {
            final int busyPort = occupied.getLocalPort();
            try (DdevTargetPortForwarder fallback = new DdevTargetPortForwarder(executor, "web", busyPort, 9229)) {
                Assertions.assertNotEquals(busyPort, fallback.getLocalPort());
                Assertions.assertTrue(fallback.getLocalPort() > 0);
            }
        }

        try (DdevTargetPortForwarder privileged = new DdevTargetPortForwarder(executor, "web", null, 80)) {
            Assertions.assertTrue(privileged.getLocalPort() > 0);
        }
    }

    @Test
    void closesClientCleanlyWhenTunnelOpeningFails() throws Exception {
        final DdevContainerExecutor executor = Mockito.mock(DdevContainerExecutor.class);
        Mockito.when(executor.openTcpTunnel("web", 9229)).thenThrow(new ExecutionException("DDEV not running"));

        try (DdevTargetPortForwarder forwarder = new DdevTargetPortForwarder(executor, "web", null, 9229)) {
            try (Socket client = new Socket(ipv4Loopback(), forwarder.getLocalPort())) {
                client.setSoTimeout(5_000);
                Assertions.assertEquals(-1, client.getInputStream().read());
            }
        }
    }

    @Test
    void closeTearsDownActiveConnectionsAndIsIdempotent() throws Exception {
        final CountDownLatch tunnelStarted = new CountDownLatch(1);
        final CountDownLatch tunnelDestroyed = new CountDownLatch(1);
        final DdevContainerExecutor executor = Mockito.mock(DdevContainerExecutor.class);
        Mockito.when(executor.openTcpTunnel("web", 9230)).thenAnswer(inv -> {
            tunnelStarted.countDown();
            return createBlockingTunnelProcess(tunnelDestroyed);
        });

        final DdevTargetPortForwarder forwarder = new DdevTargetPortForwarder(executor, "web", null, 9230);
        final int localPort = forwarder.getLocalPort();
        final InetAddress loopback = ipv4Loopback();
        try (Socket client = new Socket(loopback, localPort)) {
            client.setSoTimeout(5_000);
            Assertions.assertTrue(tunnelStarted.await(5, TimeUnit.SECONDS));

            forwarder.close();
            forwarder.close();

            Assertions.assertTrue(tunnelDestroyed.await(5, TimeUnit.SECONDS));
            Assertions.assertThrows(IOException.class, () -> openAndClose(loopback, localPort));
        }
    }

    private static InetAddress ipv4Loopback() throws IOException {
        return InetAddress.getByAddress(new byte[]{127, 0, 0, 1});
    }

    private static void openAndClose(InetAddress loopback, int port) throws IOException {
        try (Socket socket = new Socket(loopback, port)) {
            Assertions.assertNotNull(socket);
        }
    }

    private static Process createEchoTunnelProcess(String stderrText) throws IOException {
        final PipedOutputStream toProcess = new PipedOutputStream();
        final PipedInputStream processStdin = new PipedInputStream(toProcess);
        final PipedOutputStream processStdout = new PipedOutputStream();
        final PipedInputStream fromProcess = new PipedInputStream(processStdout);
        final AtomicBoolean alive = new AtomicBoolean(true);

        final Thread worker = new Thread(() -> {
            try (processStdin; processStdout) {
                final byte[] input = processStdin.readAllBytes();
                processStdout.write("echo:".getBytes(StandardCharsets.UTF_8));
                processStdout.write(input);
                processStdout.flush();
            } catch (IOException ignored) {
                // Pipe closed
            } finally {
                alive.set(false);
            }
        }, "test-echo-tunnel");
        worker.setDaemon(true);
        worker.start();

        return new FakeTunnelProcess(toProcess, fromProcess, new ByteArrayInputStream(stderrText.getBytes(StandardCharsets.UTF_8)), alive, null);
    }

    private static Process createBlockingTunnelProcess(CountDownLatch tunnelDestroyed) throws IOException {
        final PipedOutputStream toProcess = new PipedOutputStream();
        final PipedInputStream processStdin = new PipedInputStream(toProcess);
        final PipedOutputStream processStdout = new PipedOutputStream();
        final PipedInputStream fromProcess = new PipedInputStream(processStdout);
        final AtomicBoolean alive = new AtomicBoolean(true);

        return new FakeTunnelProcess(toProcess, fromProcess, InputStream.nullInputStream(), alive, () -> {
            tunnelDestroyed.countDown();
            alive.set(false);
            try {
                processStdin.close();
            } catch (IOException ignored) {
                // Best effort
            }
            try {
                processStdout.close();
            } catch (IOException ignored) {
                // Best effort
            }
        });
    }

    private static final class FakeTunnelProcess extends Process {
        private final OutputStream stdin;
        private final InputStream stdout;
        private final InputStream stderr;
        private final AtomicBoolean alive;
        private final Runnable onDestroy;

        private FakeTunnelProcess(
                OutputStream stdin,
                InputStream stdout,
                InputStream stderr,
                AtomicBoolean alive,
                Runnable onDestroy
        ) {
            this.stdin = stdin;
            this.stdout = stdout;
            this.stderr = stderr;
            this.alive = alive;
            this.onDestroy = onDestroy;
        }

        @Override
        public OutputStream getOutputStream() {
            return this.stdin;
        }

        @Override
        public InputStream getInputStream() {
            return this.stdout;
        }

        @Override
        public InputStream getErrorStream() {
            return this.stderr;
        }

        @Override
        public int waitFor() {
            return 0;
        }

        @Override
        public int exitValue() {
            return 0;
        }

        @Override
        public boolean isAlive() {
            return this.alive.get();
        }

        @Override
        public void destroy() {
            this.alive.set(false);
            if (this.onDestroy != null) {
                this.onDestroy.run();
            }
        }

        @Override
        public Process destroyForcibly() {
            this.destroy();
            return this;
        }
    }
}
