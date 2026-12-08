package de.php_perfect.intellij.ddev.remote.target;

import com.intellij.execution.CantRunException;
import com.intellij.execution.ExecutionException;
import com.intellij.execution.Platform;
import com.intellij.execution.target.HostPort;
import com.intellij.execution.target.ResolvedPortBinding;
import com.intellij.execution.target.TargetEnvironment;
import com.intellij.execution.target.TargetEnvironmentRequest;
import com.intellij.execution.target.TargetPlatform;
import com.intellij.execution.target.TargetProgressIndicator;
import com.intellij.execution.target.TargetedCommandLine;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.io.FileUtil;
import de.php_perfect.intellij.ddev.remote.DdevContainerExecutor;
import de.php_perfect.intellij.ddev.remote.DdevPathMappingsProvider;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class DdevTargetEnvironment extends TargetEnvironment {
    private static final @NotNull Logger LOG = Logger.getInstance(DdevTargetEnvironment.class);
    private static final @NotNull TargetPlatform UNIX_PLATFORM = new TargetPlatform(Platform.UNIX);
    private static final @NotNull String REMOTE_UPLOAD_ROOT = "/tmp/.ddev-intellij-uploads";
    private static final @NotNull String REMOTE_DOWNLOAD_ROOT = "/tmp/.ddev-intellij-downloads";
    private static final @NotNull String HOST_DOCKER_INTERNAL = "host.docker.internal";
    private static final @NotNull String LOOPBACK_HOST = "127.0.0.1";

    private final @NotNull Project project;
    private final @NotNull DdevTargetEnvironmentConfiguration configuration;
    private final @NotNull Map<UploadRoot, UploadableVolume> uploadVolumes;
    private final @NotNull Map<DownloadRoot, DownloadableVolume> downloadVolumes;
    private final @NotNull Map<LocalPortBinding, ResolvedPortBinding> localPortBindings;
    private final @NotNull Map<TargetPortBinding, ResolvedPortBinding> targetPortBindings;
    private final @NotNull List<String> pathsToRemoveOnShutdown = new ArrayList<>();
    private final @NotNull List<DdevTargetPortForwarder> portForwarders = new ArrayList<>();

    public DdevTargetEnvironment(
            @NotNull TargetEnvironmentRequest request,
            @NotNull Project project,
            @NotNull DdevTargetEnvironmentConfiguration configuration
    ) throws ExecutionException {
        super(request);
        this.project = project;
        this.configuration = configuration;

        final DdevContainerExecutor executor = DdevContainerExecutor.getInstance(project);
        final String service = configuration.getServiceName();

        final Map<UploadRoot, UploadableVolume> uploads = new LinkedHashMap<>();
        for (UploadRoot uploadRoot : request.getUploadVolumes()) {
            uploads.put(uploadRoot, createUploadableVolume(executor, service, uploadRoot));
        }
        this.uploadVolumes = Collections.unmodifiableMap(uploads);

        final Map<DownloadRoot, DownloadableVolume> downloads = new LinkedHashMap<>();
        for (DownloadRoot downloadRoot : request.getDownloadVolumes()) {
            downloads.put(downloadRoot, createDownloadableVolume(executor, service, downloadRoot));
        }
        this.downloadVolumes = Collections.unmodifiableMap(downloads);

        final Map<LocalPortBinding, ResolvedPortBinding> locals = new LinkedHashMap<>();
        for (LocalPortBinding binding : request.getLocalPortBindings()) {
            final int localPort = binding.getLocal();
            locals.put(binding, new ResolvedPortBinding(
                    new HostPort(LOOPBACK_HOST, localPort),
                    new HostPort(HOST_DOCKER_INTERNAL, localPort)
            ));
        }
        this.localPortBindings = Collections.unmodifiableMap(locals);

        final Map<TargetPortBinding, ResolvedPortBinding> targets = new LinkedHashMap<>();
        try {
            for (TargetPortBinding binding : request.getTargetPortBindings()) {
                final int targetPort = binding.getTarget();
                final DdevTargetPortForwarder forwarder = new DdevTargetPortForwarder(executor, service, binding.getLocal(), targetPort);
                this.portForwarders.add(forwarder);
                targets.put(binding, new ResolvedPortBinding(
                        new HostPort(LOOPBACK_HOST, forwarder.getLocalPort()),
                        new HostPort(LOOPBACK_HOST, targetPort)
                ));
            }
        } catch (IOException e) {
            this.closePortForwarders();
            throw new ExecutionException("Failed to open local port forwarder for DDEV target.", e);
        }
        this.targetPortBindings = Collections.unmodifiableMap(targets);
    }

    private @NotNull UploadableVolume createUploadableVolume(
            @NotNull DdevContainerExecutor executor,
            @NotNull String service,
            @NotNull UploadRoot uploadRoot
    ) {
        final Path localRoot = uploadRoot.getLocalRootPath();
        final String mapped = executor.translateToRemotePath(localRoot.toString());
        if (mapped != null) {
            return new BindMountedUploadableVolume(localRoot, mapped);
        }

        final String targetRoot = resolveTargetRoot(uploadRoot.getTargetRootPath(), REMOTE_UPLOAD_ROOT, localRoot);
        if (uploadRoot.getRemoveAtShutdown()) {
            this.pathsToRemoveOnShutdown.add(targetRoot);
        }
        return new DdevUploadableVolume(executor, service, localRoot, targetRoot, !uploadRoot.getRemoveAtShutdown());
    }

    private @NotNull DownloadableVolume createDownloadableVolume(
            @NotNull DdevContainerExecutor executor,
            @NotNull String service,
            @NotNull DownloadRoot downloadRoot
    ) {
        final Path localRoot = downloadRoot.getLocalRootPath();
        if (localRoot != null) {
            final String mapped = executor.translateToRemotePath(localRoot.toString());
            if (mapped != null) {
                return new BindMountedDownloadableVolume(localRoot, mapped);
            }
        }

        final Path effectiveLocal = localRoot != null ? localRoot : Path.of(FileUtil.getTempDirectory(), "ddev-downloads");
        final String targetRoot = resolveTargetRoot(downloadRoot.getTargetRootPath(), REMOTE_DOWNLOAD_ROOT, effectiveLocal);
        return new DdevDownloadableVolume(executor, service, effectiveLocal, targetRoot);
    }

    @Override
    public @NotNull Map<UploadRoot, UploadableVolume> getUploadVolumes() {
        return this.uploadVolumes;
    }

    @Override
    public @NotNull Map<DownloadRoot, DownloadableVolume> getDownloadVolumes() {
        return this.downloadVolumes;
    }

    @Override
    public @NotNull Map<LocalPortBinding, ResolvedPortBinding> getLocalPortBindings() {
        return this.localPortBindings;
    }

    @Override
    public @NotNull Map<TargetPortBinding, ResolvedPortBinding> getTargetPortBindings() {
        return this.targetPortBindings;
    }

    @Override
    public @NotNull Process createProcess(@NotNull TargetedCommandLine commandLine, @NotNull ProgressIndicator indicator) throws ExecutionException {
        final List<String> commands = commandLine.collectCommandsSynchronously();
        if (commands.isEmpty()) {
            throw new CantRunException("Cannot execute an empty command in the DDEV container.");
        }

        final String executable = commands.get(0);
        final List<String> arguments = commands.subList(1, commands.size());
        final String workingDirectory = commandLine.getWorkingDirectory();
        final String effectiveWorkDir = (workingDirectory != null && !workingDirectory.isBlank())
                ? workingDirectory
                : DdevPathMappingsProvider.CONTAINER_PROJECT_ROOT;
        final Map<String, String> environment = commandLine.getEnvironmentVariables();

        try {
            return DdevContainerExecutor.getInstance(this.project).startExecProcess(
                    this.configuration.getServiceName(),
                    effectiveWorkDir,
                    environment,
                    executable,
                    arguments
            );
        } catch (CantRunException e) {
            throw withTrailingPeriod(e);
        }
    }

    static @NotNull CantRunException withTrailingPeriod(@NotNull CantRunException e) {
        final String message = e.getMessage();
        if (message == null || message.isBlank() || message.endsWith(".")) {
            return e;
        }
        return new CantRunException(message + ".");
    }

    @Override
    public @NotNull TargetPlatform getTargetPlatform() {
        return UNIX_PLATFORM;
    }

    @Override
    public void shutdown() {
        this.closePortForwarders();
        if (this.pathsToRemoveOnShutdown.isEmpty() || this.project.isDisposed()) {
            return;
        }
        final DdevContainerExecutor executor = DdevContainerExecutor.getInstance(this.project);
        final String service = this.configuration.getServiceName();
        for (String remotePath : this.pathsToRemoveOnShutdown) {
            if (remotePath.startsWith(REMOTE_UPLOAD_ROOT + "/")) {
                try {
                    executor.deleteRemotePath(service, remotePath);
                } catch (Exception e) {
                    LOG.debug("Best-effort cleanup failed for " + remotePath, e);
                }
            }
        }
    }

    private void closePortForwarders() {
        for (DdevTargetPortForwarder forwarder : this.portForwarders) {
            forwarder.close();
        }
        this.portForwarders.clear();
    }

    static @NotNull String resolveTargetRoot(@NotNull TargetPath targetPath, @NotNull String defaultParent, @NotNull Path localRoot) {
        if (targetPath instanceof TargetPath.Persistent persistent && !persistent.getAbsolutePath().isBlank()) {
            return persistent.getAbsolutePath();
        }
        String parent = defaultParent;
        if (targetPath instanceof TargetPath.Temporary temp && temp.getParentDirectory() != null && !temp.getParentDirectory().isBlank()) {
            parent = temp.getParentDirectory();
        }
        return joinUnixPath(parent, stableHash(localRoot.toAbsolutePath().normalize().toString()));
    }

    static @NotNull String joinUnixPath(@NotNull String base, @Nullable String relative) {
        if (relative == null || relative.isEmpty() || ".".equals(relative)) {
            return base;
        }
        final String cleanRel = FileUtil.toSystemIndependentName(relative);
        final String strippedRel = cleanRel.startsWith("/") ? cleanRel.substring(1) : cleanRel;
        if (base.endsWith("/")) {
            return base + strippedRel;
        }
        return base + "/" + strippedRel;
    }

    static @NotNull String stableHash(@NotNull String input) {
        try {
            final MessageDigest digest = MessageDigest.getInstance("SHA-256");
            final byte[] hash = digest.digest(input.getBytes(StandardCharsets.UTF_8));
            final StringBuilder hex = new StringBuilder(16);
            for (int i = 0; i < 8; i++) {
                hex.append(String.format("%02x", hash[i]));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            return Integer.toHexString(input.hashCode());
        }
    }

    private abstract static class BaseVolume {
        private final Path localRoot;
        private final String targetRoot;

        protected BaseVolume(Path localRoot, String targetRoot) {
            this.localRoot = localRoot;
            this.targetRoot = targetRoot;
        }

        public @NotNull Path getLocalRoot() {
            return this.localRoot;
        }

        public @NotNull String getTargetRoot() {
            return this.targetRoot;
        }

        public @NotNull String resolveTargetPath(@NotNull String relativePath) {
            return joinUnixPath(this.targetRoot, relativePath);
        }

        protected Path resolveLocalPath(String relativePath) {
            return (relativePath.isEmpty() || ".".equals(relativePath))
                    ? this.localRoot
                    : this.localRoot.resolve(relativePath);
        }
    }

    private static final class BindMountedUploadableVolume extends BaseVolume implements UploadableVolume {
        private BindMountedUploadableVolume(Path localRoot, String targetRoot) {
            super(localRoot, targetRoot);
        }

        @Override
        public void upload(@NotNull String relativePath, @NotNull TargetProgressIndicator targetProgressIndicator) {
            // Project files are already bind-mounted at /var/www/html inside DDEV.
        }
    }

    private static final class DdevUploadableVolume extends BaseVolume implements UploadableVolume {
        private final DdevContainerExecutor executor;
        private final String service;
        private final boolean cacheable;

        private DdevUploadableVolume(
                DdevContainerExecutor executor,
                String service,
                Path localRoot,
                String targetRoot,
                boolean cacheable
        ) {
            super(localRoot, targetRoot);
            this.executor = executor;
            this.service = service;
            this.cacheable = cacheable;
        }

        @Override
        public void upload(@NotNull String relativePath, @NotNull TargetProgressIndicator targetProgressIndicator) throws IOException {
            final Path source = this.resolveLocalPath(relativePath);
            final String remoteDest = this.resolveTargetPath(relativePath);

            try {
                if (Files.isDirectory(source)) {
                    final String cacheKey = this.cacheable ? source.toAbsolutePath().normalize().toString() : null;
                    this.executor.uploadDirectory(this.service, source, remoteDest, cacheKey);
                } else if (Files.isRegularFile(source)) {
                    this.executor.uploadFile(this.service, Files.readAllBytes(source), remoteDest);
                }
            } catch (ExecutionException e) {
                throw new IOException("Failed to upload " + source + " to DDEV container: " + e.getMessage(), e);
            }
        }
    }

    private static final class BindMountedDownloadableVolume extends BaseVolume implements DownloadableVolume {
        private BindMountedDownloadableVolume(Path localRoot, String targetRoot) {
            super(localRoot, targetRoot);
        }

        @Override
        public void download(@NotNull String relativePath, @NotNull ProgressIndicator progressIndicator) {
            // Project files are already shared with the host.
        }
    }

    private static final class DdevDownloadableVolume extends BaseVolume implements DownloadableVolume {
        private final DdevContainerExecutor executor;
        private final String service;

        private DdevDownloadableVolume(
                DdevContainerExecutor executor,
                String service,
                Path localRoot,
                String targetRoot
        ) {
            super(localRoot, targetRoot);
            this.executor = executor;
            this.service = service;
        }

        @Override
        public void download(@NotNull String relativePath, @NotNull ProgressIndicator progressIndicator) throws IOException {
            final Path destination = this.resolveLocalPath(relativePath);
            final String remoteSource = this.resolveTargetPath(relativePath);

            try {
                if (Files.isDirectory(destination) || relativePath.isEmpty() || ".".equals(relativePath)) {
                    this.executor.downloadDirectory(this.service, remoteSource, destination);
                } else {
                    final byte[] bytes = this.executor.downloadFile(this.service, remoteSource);
                    final Path parent = destination.getParent();
                    if (parent != null) {
                        Files.createDirectories(parent);
                    }
                    Files.write(destination, bytes);
                }
            } catch (ExecutionException e) {
                throw new IOException("Failed to download " + remoteSource + " from DDEV container: " + e.getMessage(), e);
            }
        }
    }
}
