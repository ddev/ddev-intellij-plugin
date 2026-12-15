package de.php_perfect.intellij.ddev.remote;

import com.intellij.execution.CantRunException;
import com.intellij.execution.ExecutionException;
import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.execution.process.CapturingProcessHandler;
import com.intellij.execution.process.ProcessNotCreatedException;
import com.intellij.execution.process.ProcessOutput;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.io.FileUtil;
import com.intellij.util.io.Decompressor;
import de.php_perfect.intellij.ddev.DdevIntegrationBundle;
import de.php_perfect.intellij.ddev.cmd.Description;
import de.php_perfect.intellij.ddev.cmd.wsl.WslAware;
import de.php_perfect.intellij.ddev.state.DdevStateManager;
import de.php_perfect.intellij.ddev.state.State;
import de.php_perfect.intellij.ddev.util.DdevProjectRoot;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.regex.Pattern;

public final class DdevContainerExecutorImpl implements DdevContainerExecutor {
    private static final @NotNull Logger LOG = Logger.getInstance(DdevContainerExecutorImpl.class);
    private static final @NotNull String DDEV_NONINTERACTIVE_ENV = "DDEV_NONINTERACTIVE";
    private static final String CUSTOM_VALUE = "<custom>";
    private static final Pattern SAFE_SERVICE_PATTERN = Pattern.compile("[\\w.-]+");
    private static final Pattern SAFE_EXECUTABLE_PATTERN = Pattern.compile("[\\w.+-]+");
    private static final Pattern SAFE_ENV_NAME_PATTERN = Pattern.compile("[a-zA-Z_]\\w*");
    private static final int POSIX_MODE_EXECUTABLE = 0_755;
    private static final int POSIX_MODE_REGULAR = 0_644;
    private static final int DEFAULT_TIMEOUT_MS = 60_000;
    static final @NotNull String NODE_TCP_BRIDGE_SCRIPT =
            "const s=require(\"net\").connect(Number(process.argv[1]),\"127.0.0.1\");"
                    + "s.setNoDelay(true);"
                    + "process.stdin.pipe(s);"
                    + "s.pipe(process.stdout,{end:false});"
                    + "let c=0;"
                    + "s.on(\"error\",()=>{c=1;});"
                    + "s.on(\"close\",()=>process.stdout.write(\"\",()=>process.exit(c)));"
                    + "process.stdin.on(\"error\",()=>s.destroy());"
                    + "process.stdout.on(\"error\",()=>{s.destroy();process.exit(0);});";

    private final @NotNull Project project;
    private final int timeoutMs;
    private final @NotNull Set<String> uploadedCacheKeys = ConcurrentHashMap.newKeySet();

    public DdevContainerExecutorImpl(@NotNull Project project) {
        this(project, DEFAULT_TIMEOUT_MS);
    }

    DdevContainerExecutorImpl(@NotNull Project project, int timeoutMs) {
        this.project = project;
        this.timeoutMs = timeoutMs;
    }

    @Override
    public @NotNull String requireRunningDdevBinary() throws ExecutionException {
        final State state = DdevStateManager.getInstance(this.project).getState();
        final String ddevBinary = state.getDdevBinary();
        if (!state.isBinaryConfigured() || ddevBinary == null || ddevBinary.isBlank()) {
            throw new CantRunException(DdevIntegrationBundle.message("remote.exec.error.binaryNotConfigured"));
        }

        if (!state.isConfigured()) {
            throw new CantRunException(DdevIntegrationBundle.message("remote.exec.error.projectNotConfigured"));
        }

        final Description description = state.getDescription();
        if (description == null || description.getStatus() != Description.Status.RUNNING) {
            throw new CantRunException(DdevIntegrationBundle.message("remote.exec.error.notRunning"));
        }

        return ddevBinary;
    }

    @Override
    public @Nullable String translateToRemotePath(@Nullable String localPath) {
        if (localPath == null || localPath.isBlank()) {
            return null;
        }

        final String normalizedLocal = normalizePath(localPath);
        final String basePath = DdevProjectRoot.of(this.project);
        if (basePath != null && !basePath.isBlank()) {
            final String normalizedBase = normalizePath(basePath);
            if (normalizedLocal.equals(normalizedBase)) {
                return DdevPathMappingsProvider.CONTAINER_PROJECT_ROOT;
            }
            if (normalizedLocal.startsWith(normalizedBase + "/")) {
                final String relative = normalizedLocal.substring(normalizedBase.length() + 1);
                return DdevPathMappingsProvider.CONTAINER_PROJECT_ROOT + "/" + relative;
            }
        }

        // Only map host paths that actually live under the DDEV project root.
        return null;
    }

    @Override
    public @Nullable String translateToLocalPath(@Nullable String remotePath) {
        if (remotePath == null || remotePath.isBlank()) {
            return null;
        }

        final String basePath = DdevProjectRoot.of(this.project);
        if (basePath == null || basePath.isBlank()) {
            return null;
        }

        final String normalizedRemote = normalizePath(remotePath);
        final String normalizedBase = normalizePath(basePath);
        if (normalizedRemote.equals(DdevPathMappingsProvider.CONTAINER_PROJECT_ROOT)) {
            return normalizedBase;
        }
        if (normalizedRemote.startsWith(DdevPathMappingsProvider.CONTAINER_PROJECT_ROOT + "/")) {
            final String relative = normalizedRemote.substring(DdevPathMappingsProvider.CONTAINER_PROJECT_ROOT.length() + 1);
            return normalizedBase + "/" + relative;
        }

        return null;
    }

    @Override
    public @NotNull GeneralCommandLine createExecCommandLine(
            @NotNull String service,
            @Nullable String remoteWorkDir,
            @NotNull Map<String, String> environment,
            @NotNull String executable,
            @NotNull List<String> arguments
    ) throws ExecutionException {
        final String ddevBinary = this.requireRunningDdevBinary();
        return buildExecCommandLine(ddevBinary, DdevProjectRoot.of(this.project), service, remoteWorkDir, environment, executable, arguments);
    }

    private @NotNull GeneralCommandLine createInternalExecCommandLine(
            @NotNull String service,
            @NotNull String executable,
            @NotNull List<String> arguments
    ) throws ExecutionException {
        final String ddevBinary = this.requireRunningDdevBinary();
        return buildExecCommandLine(
                ddevBinary,
                DdevProjectRoot.of(this.project),
                service,
                null,
                buildPosixCommand(Map.of(), executable, arguments),
                true
        );
    }

    static @NotNull GeneralCommandLine buildExecCommandLine(
            @NotNull String ddevBinary,
            @Nullable String projectBasePath,
            @NotNull String service,
            @Nullable String remoteWorkDir,
            @NotNull Map<String, String> environment,
            @NotNull String executable,
            @NotNull List<String> arguments
    ) throws ExecutionException {
        return buildExecCommandLine(
                ddevBinary,
                projectBasePath,
                service,
                remoteWorkDir,
                buildPosixCommand(environment, executable, arguments),
                false
        );
    }

    static @NotNull GeneralCommandLine buildExecCommandLine(
            @NotNull String ddevBinary,
            @Nullable String projectBasePath,
            @NotNull String service,
            @Nullable String remoteWorkDir,
            @NotNull String posixCommand,
            boolean skipHooks
    ) throws ExecutionException {
        final String effectiveService = service.isBlank() ? DdevCredentialsHolder.DEFAULT_SERVICE : service;
        final List<String> params = new ArrayList<>();
        params.add("exec");
        params.add("-s");
        params.add(effectiveService);
        if (remoteWorkDir != null && !remoteWorkDir.isBlank()) {
            params.add("-d");
            params.add(remoteWorkDir);
        }
        // Avoid --raw: ddev's --raw runs a preliminary `echo $PATH` exec that consumes piped stdin
        // (breaking tar uploads and stdio protocols like ESLint). Passing a single POSIX-quoted
        // command string lets ddev pass it verbatim to bash without extra round-trips or stdin loss.
        params.add("--json-output=false");
        if (skipHooks) {
            params.add("--skip-hooks");
        }
        params.add("-q");
        params.add("--");
        params.add(posixCommand);

        final GeneralCommandLine commandLine = new GeneralCommandLine()
                .withExePath(ddevBinary)
                .withParameters(params)
                .withCharset(StandardCharsets.UTF_8)
                .withEnvironment(DDEV_NONINTERACTIVE_ENV, "true");

        if (projectBasePath != null && !projectBasePath.isBlank()) {
            commandLine.withWorkDirectory(projectBasePath);
            return WslAware.patchWithProgress(commandLine);
        }

        return commandLine;
    }

    static @NotNull String buildPosixCommand(
            @NotNull Map<String, String> environment,
            @NotNull String executable,
            @NotNull List<String> arguments
    ) {
        final StringBuilder cmd = new StringBuilder();

        String extraPath = null;
        final List<String> envAssignments = new ArrayList<>();
        for (Map.Entry<String, String> entry : environment.entrySet()) {
            final String key = entry.getKey();
            final String value = entry.getValue();
            if (key == null || key.isBlank() || value == null) {
                continue;
            }
            if ("PATH".equals(key)) {
                if (!value.isBlank()) {
                    extraPath = value;
                }
            } else {
                envAssignments.add(key + "=" + value);
            }
        }

        if (extraPath != null) {
            cmd.append("PATH=").append(shellQuote(extraPath)).append(":\"$PATH\" ");
        }

        cmd.append("exec ");
        if (!envAssignments.isEmpty()) {
            cmd.append("env ");
            for (String assignment : envAssignments) {
                cmd.append(shellQuote(assignment)).append(' ');
            }
        }

        cmd.append(shellQuote(executable));
        for (String arg : arguments) {
            cmd.append(' ').append(shellQuote(arg));
        }

        return cmd.toString();
    }

    static @NotNull String shellQuote(@NotNull String value) {
        return "'" + value.replace("'", "'\"'\"'") + "'";
    }

    @Override
    public @NotNull Process startExecProcess(
            @NotNull String service,
            @Nullable String remoteWorkDir,
            @NotNull Map<String, String> environment,
            @NotNull String executable,
            @NotNull List<String> arguments
    ) throws ExecutionException {
        return this.startProcess(
                this.createExecCommandLine(service, remoteWorkDir, environment, executable, arguments),
                () -> describeExecSummary(service, environment, executable, arguments));
    }

    @Override
    public @NotNull Process openTcpTunnel(@NotNull String service, int targetPort) throws ExecutionException {
        return this.startInternalExecProcess(service, "node", List.of("-e", NODE_TCP_BRIDGE_SCRIPT, String.valueOf(targetPort)));
    }

    private @NotNull Process startInternalExecProcess(
            @NotNull String service,
            @NotNull String executable,
            @NotNull List<String> arguments
    ) throws ExecutionException {
        return this.startProcess(
                this.createInternalExecCommandLine(service, executable, arguments),
                () -> describeExecSummary(service, Map.of(), executable, arguments));
    }

    private @NotNull Process startProcess(@NotNull GeneralCommandLine commandLine, @NotNull Supplier<String> summarySupplier) throws ExecutionException {
        if (LOG.isDebugEnabled()) {
            LOG.debug("Starting DDEV exec process: " + summarySupplier.get());
        }
        try {
            return commandLine.createProcess();
        } catch (ProcessNotCreatedException e) {
            throw new CantRunException(DdevIntegrationBundle.message("remote.exec.error.binaryNotExecutable", commandLine.getExePath()));
        }
    }

    @Override
    public @NotNull ProcessOutput executeAndCapture(
            @NotNull String service,
            @Nullable String remoteWorkDir,
            @NotNull Map<String, String> environment,
            @NotNull String executable,
            @NotNull List<String> arguments
    ) throws ExecutionException {
        return this.runAndCapture(
                this.createExecCommandLine(service, remoteWorkDir, environment, executable, arguments),
                () -> describeExecSummary(service, environment, executable, arguments));
    }

    private @NotNull ProcessOutput executeInternalAndCapture(
            @NotNull String service,
            @NotNull String executable,
            @NotNull List<String> arguments
    ) throws ExecutionException {
        return this.runAndCapture(
                this.createInternalExecCommandLine(service, executable, arguments),
                () -> describeExecSummary(service, Map.of(), executable, arguments));
    }

    private @NotNull ProcessOutput runAndCapture(@NotNull GeneralCommandLine commandLine, @NotNull Supplier<String> summarySupplier) throws ExecutionException {
        if (LOG.isDebugEnabled()) {
            LOG.debug("Executing DDEV exec command: " + summarySupplier.get());
        }
        final ProcessOutput output;
        try {
            output = new CapturingProcessHandler(commandLine).runProcess(this.timeoutMs);
        } catch (ProcessNotCreatedException e) {
            throw new CantRunException(DdevIntegrationBundle.message("remote.exec.error.binaryNotExecutable", commandLine.getExePath()));
        }
        if (output.isTimeout()) {
            throw new CantRunException(DdevIntegrationBundle.message("remote.exec.error.timeout"));
        }
        return output;
    }

    static @NotNull String describeExecSummary(
            @NotNull String service,
            @NotNull Map<String, String> environment,
            @NotNull String executable,
            @NotNull List<String> arguments
    ) {
        final String effectiveService = service.isBlank() ? DdevCredentialsHolder.DEFAULT_SERVICE : service;
        final List<String> envNames = environment.keySet().stream()
                .filter(name -> name != null && SAFE_ENV_NAME_PATTERN.matcher(name).matches())
                .sorted()
                .toList();
        return "service=" + (SAFE_SERVICE_PATTERN.matcher(effectiveService).matches() ? effectiveService : CUSTOM_VALUE)
                + ", executable=" + (SAFE_EXECUTABLE_PATTERN.matcher(executable).matches() ? executable : CUSTOM_VALUE)
                + ", envKeys=" + envNames
                + ", argCount=" + arguments.size();
    }

    @Override
    public void uploadDirectory(@NotNull String service, @NotNull Path localDir, @NotNull String remoteDir, @Nullable String cacheKey) throws ExecutionException, IOException {
        if (!Files.exists(localDir)) {
            throw new IOException("Local directory does not exist: " + localDir);
        }

        final String effectiveKey = cacheKey != null ? (service + "|" + remoteDir + "|" + cacheKey) : null;
        if (effectiveKey != null && this.uploadedCacheKeys.contains(effectiveKey)) {
            // Confirm directory still exists inside container (e.g. if container was recreated outside IDE)
            final ProcessOutput check = this.executeInternalAndCapture(service, "test", List.of("-d", remoteDir));
            if (check.getExitCode() == 0) {
                return;
            }
            this.uploadedCacheKeys.remove(effectiveKey);
        }

        final Process process = this.startInternalExecProcess(
                service,
                "sh",
                List.of("-c", "mkdir -p \"$1\" && tar -xf - -C \"$1\"", "_", remoteDir)
        );

        final ByteArrayOutputStream stderrBuffer = new ByteArrayOutputStream();
        final Thread stderrReader = drainAsync(process.getErrorStream(), stderrBuffer);
        final Thread stdoutReader = drainAsync(process.getInputStream(), new ByteArrayOutputStream());

        try (OutputStream stdin = process.getOutputStream()) {
            writeDirectoryAsTar(localDir, stdin);
        }

        final int exitCode = waitForProcess(process, stderrReader, stdoutReader, this.timeoutMs);
        if (exitCode != 0) {
            throw transferFailure("upload files", exitCode, stderrBuffer);
        }

        if (effectiveKey != null) {
            this.uploadedCacheKeys.add(effectiveKey);
        }
    }

    @Override
    public void uploadFile(@NotNull String service, byte @NotNull [] content, @NotNull String remotePath) throws ExecutionException, IOException {
        final Process process = this.startInternalExecProcess(
                service,
                "sh",
                List.of("-c", "mkdir -p \"$(dirname \"$1\")\" && cat > \"$1\"", "_", remotePath)
        );

        final ByteArrayOutputStream stderrBuffer = new ByteArrayOutputStream();
        final Thread stderrReader = drainAsync(process.getErrorStream(), stderrBuffer);
        final Thread stdoutReader = drainAsync(process.getInputStream(), new ByteArrayOutputStream());

        try (OutputStream stdin = process.getOutputStream()) {
            stdin.write(content);
        }

        final int exitCode = waitForProcess(process, stderrReader, stdoutReader, this.timeoutMs);
        if (exitCode != 0) {
            throw transferFailure("upload file", exitCode, stderrBuffer);
        }
    }

    @Override
    public byte @NotNull [] downloadFile(@NotNull String service, @NotNull String remotePath) throws ExecutionException, IOException {
        final Process process = this.startInternalExecProcess(service, "cat", List.of(remotePath));

        final ByteArrayOutputStream stdoutBuffer = new ByteArrayOutputStream();
        final ByteArrayOutputStream stderrBuffer = new ByteArrayOutputStream();
        final Thread stdoutReader = drainAsync(process.getInputStream(), stdoutBuffer);
        final Thread stderrReader = drainAsync(process.getErrorStream(), stderrBuffer);

        final int exitCode = waitForProcess(process, stderrReader, stdoutReader, this.timeoutMs);
        if (exitCode != 0) {
            throw transferFailure("download file", exitCode, stderrBuffer);
        }

        return stdoutBuffer.toByteArray();
    }

    @Override
    public void downloadDirectory(@NotNull String service, @NotNull String remoteDir, @NotNull Path localDir) throws ExecutionException, IOException {
        Files.createDirectories(localDir);
        final Process process = this.startInternalExecProcess(service, "tar", List.of("-cf", "-", "-C", remoteDir, "."));

        final ByteArrayOutputStream stderrBuffer = new ByteArrayOutputStream();
        final Thread stderrReader = drainAsync(process.getErrorStream(), stderrBuffer);

        IOException extractFailure = null;
        try (InputStream stdout = process.getInputStream()) {
            new Decompressor.Tar(stdout).extract(localDir);
        } catch (IOException e) {
            extractFailure = e;
        }

        final int exitCode = waitForProcess(process, stderrReader, null, this.timeoutMs);
        if (exitCode != 0) {
            throw transferFailure("download files", exitCode, stderrBuffer);
        }
        if (extractFailure != null) {
            throw extractFailure;
        }
    }

    @Override
    public void deleteRemotePath(@NotNull String service, @NotNull String remotePath) throws ExecutionException {
        this.executeInternalAndCapture(service, "rm", List.of("-rf", remotePath));
    }

    @Override
    public void clearUploadCache() {
        this.uploadedCacheKeys.clear();
    }

    static void writeDirectoryAsTar(@NotNull Path sourcePath, @NotNull OutputStream targetStream) throws IOException {
        try (TarArchiveOutputStream tarOut = new TarArchiveOutputStream(targetStream)) {
            tarOut.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX);
            tarOut.setBigNumberMode(TarArchiveOutputStream.BIGNUMBER_POSIX);

            if (Files.isRegularFile(sourcePath)) {
                addFileEntry(tarOut, sourcePath, sourcePath.getFileName().toString());
                tarOut.finish();
                return;
            }

            Files.walkFileTree(sourcePath, new SimpleFileVisitor<>() {
                @Override
                public @NotNull FileVisitResult preVisitDirectory(@NotNull Path dir, @NotNull BasicFileAttributes attrs) throws IOException {
                    if (!dir.equals(sourcePath)) {
                        final String rel = FileUtil.toSystemIndependentName(sourcePath.relativize(dir).toString()) + "/";
                        final TarArchiveEntry entry = new TarArchiveEntry(rel);
                        entry.setMode(POSIX_MODE_EXECUTABLE);
                        tarOut.putArchiveEntry(entry);
                        tarOut.closeArchiveEntry();
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public @NotNull FileVisitResult visitFile(@NotNull Path file, @NotNull BasicFileAttributes attrs) throws IOException {
                    final String rel = FileUtil.toSystemIndependentName(sourcePath.relativize(file).toString());
                    addFileEntry(tarOut, file, rel);
                    return FileVisitResult.CONTINUE;
                }
            });
            tarOut.finish();
        }
    }

    private static void addFileEntry(@NotNull TarArchiveOutputStream tarOut, @NotNull Path file, @NotNull String entryName) throws IOException {
        final TarArchiveEntry entry = new TarArchiveEntry(entryName);
        entry.setSize(Files.size(file));
        entry.setMode(Files.isExecutable(file) ? POSIX_MODE_EXECUTABLE : POSIX_MODE_REGULAR);
        tarOut.putArchiveEntry(entry);
        Files.copy(file, tarOut);
        tarOut.closeArchiveEntry();
    }

    private static @NotNull Thread drainAsync(@NotNull InputStream inputStream, @NotNull OutputStream target) {
        final Thread thread = new Thread(() -> {
            try (InputStream in = inputStream) {
                in.transferTo(target);
            } catch (IOException ignored) {
                // Stream closed when process exits
            }
        }, "ddev-exec-stream-drain");
        thread.setDaemon(true);
        thread.start();
        return thread;
    }

    private static @NotNull IOException transferFailure(String operation, int exitCode, ByteArrayOutputStream stderrBuffer) {
        final String details = stderrBuffer.toString(StandardCharsets.UTF_8).trim();
        if (details.isEmpty()) {
            return new IOException(DdevIntegrationBundle.message("remote.exec.error.transferFailedNoOutput", operation, exitCode));
        }
        return new IOException(DdevIntegrationBundle.message("remote.exec.error.transferFailed", operation, exitCode, details));
    }

    private static int waitForProcess(Process process, @Nullable Thread t1, @Nullable Thread t2, long timeoutMs) throws IOException {
        try {
            if (!process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)) {
                process.destroyForcibly();
                throw new IOException(DdevIntegrationBundle.message("remote.exec.error.timeout"));
            }
            final int exitCode = process.exitValue();
            if (t1 != null) t1.join(5_000);
            if (t2 != null) t2.join(5_000);
            return exitCode;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            process.destroyForcibly();
            throw new IOException("Interrupted while waiting for DDEV process", e);
        }
    }

    private static @NotNull String normalizePath(@NotNull String path) {
        String normalized = FileUtil.toSystemIndependentName(path);
        while (normalized.length() > 1 && normalized.endsWith("/")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        return normalized;
    }
}
