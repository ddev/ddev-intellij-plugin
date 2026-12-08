package de.php_perfect.intellij.ddev.remote.target;

import com.intellij.execution.ExecutionException;
import com.intellij.openapi.diagnostic.Logger;
import de.php_perfect.intellij.ddev.remote.DdevContainerExecutor;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Listens on a local loopback port and forwards each accepted TCP connection into a DDEV container
 * via {@link DdevContainerExecutor#openTcpTunnel(String, int)}.
 */
final class DdevTargetPortForwarder implements AutoCloseable {
    private static final @NotNull Logger LOG = Logger.getInstance(DdevTargetPortForwarder.class);
    private static final int BACKLOG = 50;
    private static final int MIN_UNPRIVILEGED_PORT = 1024;
    private static final int MAX_PORT = 65_535;
    private static final int BUFFER_SIZE = 8192;
    private static final long DRAIN_JOIN_TIMEOUT_MS = 200;
    private static final long CLOSE_JOIN_TIMEOUT_MS = 1_000;

    private final @NotNull DdevContainerExecutor executor;
    private final @NotNull String service;
    private final int targetPort;
    private final @NotNull ServerSocket serverSocket;
    private final @NotNull AtomicBoolean closed = new AtomicBoolean(false);
    private final @NotNull Set<Socket> activeSockets = ConcurrentHashMap.newKeySet();
    private final @NotNull Set<Process> activeProcesses = ConcurrentHashMap.newKeySet();
    private final @NotNull Thread acceptThread;

    DdevTargetPortForwarder(
            @NotNull DdevContainerExecutor executor,
            @NotNull String service,
            @Nullable Integer requestedLocalPort,
            int targetPort
    ) throws IOException {
        this.executor = executor;
        this.service = service;
        this.targetPort = targetPort;
        this.serverSocket = openServerSocket(requestedLocalPort, targetPort);
        this.acceptThread = startDaemon("ddev-port-forward-" + targetPort, this::acceptLoop);
    }

    int getLocalPort() {
        return this.serverSocket.getLocalPort();
    }

    private static @NotNull ServerSocket openServerSocket(@Nullable Integer requestedLocalPort, int targetPort) throws IOException {
        final InetAddress loopback = InetAddress.getByAddress(new byte[]{127, 0, 0, 1});
        final int preferredPort;
        if (requestedLocalPort != null && requestedLocalPort > 0) {
            preferredPort = requestedLocalPort;
        } else if (targetPort >= MIN_UNPRIVILEGED_PORT && targetPort <= MAX_PORT) {
            preferredPort = targetPort;
        } else {
            preferredPort = 0;
        }

        if (preferredPort > 0) {
            try {
                return new ServerSocket(preferredPort, BACKLOG, loopback);
            } catch (IOException e) {
                LOG.debug("Preferred local port " + preferredPort + " unavailable for DDEV target port " + targetPort + ", falling back to ephemeral port", e);
            }
        }
        return new ServerSocket(0, BACKLOG, loopback);
    }

    private void acceptLoop() {
        while (!this.closed.get()) {
            final Socket clientSocket;
            try {
                clientSocket = this.serverSocket.accept();
            } catch (IOException e) {
                if (!this.closed.get()) {
                    LOG.debug("DDEV port forwarder accept loop stopped for target port " + this.targetPort, e);
                }
                return;
            }
            this.activeSockets.add(clientSocket);
            if (this.closed.get()) {
                this.activeSockets.remove(clientSocket);
                closeQuietly(clientSocket);
                return;
            }
            startDaemon("ddev-port-forward-conn-" + this.targetPort, () -> this.handleConnection(clientSocket));
        }
    }

    private void handleConnection(@NotNull Socket clientSocket) {
        Process tunnel = null;
        try {
            clientSocket.setTcpNoDelay(true);
            tunnel = this.executor.openTcpTunnel(this.service, this.targetPort);
            this.activeProcesses.add(tunnel);
            if (this.closed.get()) {
                this.activeProcesses.remove(tunnel);
                tunnel.destroyForcibly();
                return;
            }

            final Process activeTunnel = tunnel;
            final Thread stderrDrainer = startDaemon(
                    "ddev-port-forward-err-" + this.targetPort,
                    () -> drainStderr(activeTunnel, this.targetPort)
            );
            final Thread socketToTunnel = startDaemon(
                    "ddev-port-forward-up-" + this.targetPort,
                    () -> pumpSocketToTunnel(clientSocket, activeTunnel)
            );

            pumpTunnelToSocket(activeTunnel, clientSocket);

            joinQuietly(socketToTunnel, DRAIN_JOIN_TIMEOUT_MS);
            joinQuietly(stderrDrainer, DRAIN_JOIN_TIMEOUT_MS);
        } catch (ExecutionException | IOException e) {
            if (!this.closed.get()) {
                LOG.debug("DDEV port forward connection failed for target port " + this.targetPort, e);
            }
        } finally {
            this.activeSockets.remove(clientSocket);
            closeQuietly(clientSocket);
            if (tunnel != null) {
                this.activeProcesses.remove(tunnel);
                if (tunnel.isAlive()) {
                    tunnel.destroyForcibly();
                }
            }
        }
    }

    private static void pumpSocketToTunnel(@NotNull Socket socket, @NotNull Process tunnel) {
        try (OutputStream out = tunnel.getOutputStream()) {
            copyStream(socket.getInputStream(), out);
        } catch (IOException ignored) {
            // Expected when client socket or tunnel closes
        }
    }

    private static void pumpTunnelToSocket(@NotNull Process tunnel, @NotNull Socket socket) {
        try (InputStream in = tunnel.getInputStream()) {
            copyStream(in, socket.getOutputStream());
            if (!socket.isClosed() && !socket.isOutputShutdown()) {
                socket.shutdownOutput();
            }
        } catch (IOException ignored) {
            // Expected when tunnel exits or client disconnects
        }
    }

    private static void copyStream(@NotNull InputStream in, @NotNull OutputStream out) throws IOException {
        final byte[] buffer = new byte[BUFFER_SIZE];
        int read;
        while ((read = in.read(buffer)) != -1) {
            out.write(buffer, 0, read);
            out.flush();
        }
    }

    private static void drainStderr(@NotNull Process tunnel, int targetPort) {
        try (InputStream err = tunnel.getErrorStream()) {
            final byte[] bytes = err.readAllBytes();
            if (bytes.length > 0 && LOG.isDebugEnabled()) {
                LOG.debug("DDEV port tunnel (" + targetPort + ") stderr: " + new String(bytes, StandardCharsets.UTF_8).trim());
            }
        } catch (IOException ignored) {
            // Stream closed when tunnel process exits
        }
    }

    @Override
    public void close() {
        if (!this.closed.compareAndSet(false, true)) {
            return;
        }
        closeQuietly(this.serverSocket);
        for (Socket socket : this.activeSockets) {
            closeQuietly(socket);
        }
        this.activeSockets.clear();
        for (Process process : this.activeProcesses) {
            if (process.isAlive()) {
                process.destroyForcibly();
            }
        }
        this.activeProcesses.clear();
        joinQuietly(this.acceptThread, CLOSE_JOIN_TIMEOUT_MS);
    }

    private static @NotNull Thread startDaemon(@NotNull String name, @NotNull Runnable task) {
        final Thread thread = new Thread(task, name);
        thread.setDaemon(true);
        thread.start();
        return thread;
    }

    private static void joinQuietly(@NotNull Thread thread, long timeoutMs) {
        try {
            thread.join(timeoutMs);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void closeQuietly(@NotNull AutoCloseable closeable) {
        try {
            closeable.close();
        } catch (Exception ignored) {
            // Best-effort cleanup
        }
    }
}
