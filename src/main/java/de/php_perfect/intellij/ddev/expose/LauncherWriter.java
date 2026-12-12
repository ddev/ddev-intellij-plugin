package de.php_perfect.intellij.ddev.expose;

import org.jetbrains.annotations.NotNull;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Keeps a directory holding exactly the launchers of the exposed commands.
 */
final class LauncherWriter {
    enum Target {
        /**
         * macOS and Linux: bash launchers.
         */
        UNIX,
        /**
         * Native Windows: {@code .cmd} files for cmd and PowerShell, plus bash launchers for Git Bash.
         */
        WINDOWS,
        /**
         * A project inside a WSL distribution: bash launchers stored in the distribution.
         */
        WSL
    }

    private static final String OWNER_RWX = "rwx------";

    record WriteResult(@NotNull List<Path> writtenBashLaunchers, @NotNull List<Path> allBashLaunchers) {
    }

    /**
     * @param approot    the project root as the launchers' shell sees it
     * @param ddevBinary the DDEV binary as the launchers' shell sees it
     * @return the bash launchers written and the full list of bash launchers (for WSL chmod retry)
     */
    static synchronized @NotNull WriteResult write(@NotNull Path directory, @NotNull Target target, @NotNull String projectName,
                                      @NotNull String approot, @NotNull String ddevBinary,
                                      @NotNull List<ExposedCommands.Launcher> launchers, boolean quietFlag)
            throws IOException {
        final List<String> bashLaunchers = new ArrayList<>();
        final Map<String, String> files = buildFiles(target, projectName, approot, ddevBinary, launchers, quietFlag, bashLaunchers);

        if (Files.isSymbolicLink(directory)) {
            throw new IOException("Refusing to write launchers in a linked directory");
        }
        Files.createDirectories(directory);
        removeStaleFiles(directory, files);
        final List<Path> written = writeChangedFiles(directory, files, bashLaunchers);
        final List<Path> allBash = bashLaunchers.stream().map(directory::resolve).toList();
        return new WriteResult(written, allBash);
    }

    private static @NotNull Map<String, String> buildFiles(@NotNull Target target, @NotNull String projectName,
                                                           @NotNull String approot, @NotNull String ddevBinary,
                                                           @NotNull List<ExposedCommands.Launcher> launchers,
                                                           boolean quietFlag, @NotNull List<String> bashLaunchers) {
        final Map<String, String> files = new LinkedHashMap<>();
        final String bashApproot = target == Target.WINDOWS ? approot.replace('\\', '/') : approot;
        final String bashBinary = target == Target.WINDOWS ? ddevBinary.replace('\\', '/') : ddevBinary;

        for (ExposedCommands.Launcher launcher : launchers) {
            files.put(launcher.name(), LauncherScripts.bash(projectName, bashApproot, bashBinary, launcher.command(), quietFlag));
            bashLaunchers.add(launcher.name());
            if (target == Target.WINDOWS) {
                files.put(launcher.name() + ".cmd", LauncherScripts.cmd(launcher.command()));
            }
        }
        if (target == Target.WINDOWS && !launchers.isEmpty()) {
            final String windowsApproot = approot.replace('/', '\\');
            files.put(LauncherScripts.POWERSHELL_LAUNCHER,
                    LauncherScripts.powershell(projectName, windowsApproot, ddevBinary, quietFlag));
        }
        return files;
    }

    static synchronized void clear(@NotNull Path directory) throws IOException {
        if (!Files.isDirectory(directory, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        removeStaleFiles(directory, Map.of());
    }

    private static void removeStaleFiles(@NotNull Path directory, @NotNull Map<String, String> files) throws IOException {
        try (DirectoryStream<Path> existing = Files.newDirectoryStream(directory)) {
            for (Path file : existing) {
                if (!files.containsKey(file.getFileName().toString())) {
                    Files.deleteIfExists(file);
                }
            }
        }
    }

    private static @NotNull List<Path> writeChangedFiles(@NotNull Path directory, @NotNull Map<String, String> files,
                                                         @NotNull List<String> bashLaunchers) throws IOException {
        final List<Path> written = new ArrayList<>();
        for (Map.Entry<String, String> file : files.entrySet()) {
            final Path path = directory.resolve(file.getKey());
            final boolean isBashLauncher = bashLaunchers.contains(file.getKey());
            if (!Files.isRegularFile(path, java.nio.file.LinkOption.NOFOLLOW_LINKS) || !file.getValue().equals(Files.readString(path, StandardCharsets.UTF_8))) {
                writeAtomically(directory, path, file.getValue(), isBashLauncher);
                if (isBashLauncher) {
                    written.add(path);
                }
            } else if (isBashLauncher && Files.getFileAttributeView(path, PosixFileAttributeView.class) != null) {
                Files.setPosixFilePermissions(path, PosixFilePermissions.fromString(OWNER_RWX));
            }
        }
        return written;
    }

    private static void writeAtomically(@NotNull Path directory, @NotNull Path target, @NotNull String content,
                                        boolean isBashLauncher) throws IOException {
        final Path tempFile = Files.createTempFile(directory, ".tmp-", null);
        try {
            Files.writeString(tempFile, content, StandardCharsets.UTF_8);
            if (isBashLauncher && Files.getFileAttributeView(tempFile, PosixFileAttributeView.class) != null) {
                Files.setPosixFilePermissions(tempFile, PosixFilePermissions.fromString(OWNER_RWX));
            }
            moveAtomically(tempFile, target);
        } catch (IOException exception) {
            Files.deleteIfExists(tempFile);
            throw exception;
        }
    }

    private static void moveAtomically(@NotNull Path source, @NotNull Path target) throws IOException {
        try {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException ignored) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private LauncherWriter() {
    }
}
