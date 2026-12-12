package de.php_perfect.intellij.ddev.cms;

import com.intellij.execution.ExecutionException;
import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.execution.configurations.PtyCommandLine;
import com.intellij.execution.process.ProcessOutput;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.Messages;
import de.php_perfect.intellij.ddev.DdevIntegrationBundle;
import de.php_perfect.intellij.ddev.cmd.CommandFailedException;
import de.php_perfect.intellij.ddev.cmd.DatabaseInfo;
import de.php_perfect.intellij.ddev.cmd.Ddev;
import de.php_perfect.intellij.ddev.cmd.Description;
import de.php_perfect.intellij.ddev.cmd.ProcessExecutor;
import de.php_perfect.intellij.ddev.cmd.Runner;
import de.php_perfect.intellij.ddev.state.DdevStateManager;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Collectors;

public final class CmsProjectInstaller {
    private static final String KEY_INSTALL_FAILED_TITLE = "cms.install.failed.title";
    // Metadata entries ignored when checking if a folder is empty for CMS scaffolding.
    public static final Set<String> IGNORED_EMPTY_ENTRIES = Set.of(
            ".idea", ".git", ".ddev", ".vscode", ".gitignore", ".DS_Store", "Thumbs.db"
    );

    private CmsProjectInstaller() {
    }

    public static void install(@NotNull Project project, @NotNull String workingDirectory,
                               @NotNull String projectName, @NotNull CmsInstallationRecipe recipe,
                               @NotNull Credentials credentials, @Nullable Runnable afterCompletion) {
        install(project, workingDirectory, projectName, recipe, credentials, null,
                afterCompletion != null ? ignored -> afterCompletion.run() : null);
    }

    public static void install(@NotNull Project project, @NotNull String workingDirectory,
                               @NotNull String projectName, @NotNull CmsInstallationRecipe recipe,
                               @NotNull Credentials credentials,
                               @Nullable Supplier<Credentials> credentialsPrompter,
                               @Nullable Consumer<Credentials> afterCompletion) {
        final String binary = DdevStateManager.getInstance(project).getState().getDdevBinary();
        if (binary == null || binary.isBlank()) {
            Messages.showErrorDialog(project, DdevIntegrationBundle.message("addProject.config.failed.message"),
                    DdevIntegrationBundle.message(KEY_INSTALL_FAILED_TITLE));
            return;
        }
        final Path root;
        try {
            root = Path.of(workingDirectory).toRealPath();
        } catch (IOException exception) {
            Messages.showErrorDialog(project, DdevIntegrationBundle.message("addProject.directory.unsafe"),
                    DdevIntegrationBundle.message(KEY_INSTALL_FAILED_TITLE));
            return;
        }
        final InstallPlan plan = new InstallPlan(project, binary, root.toString(), projectName, recipe, credentials,
                credentialsPrompter, afterCompletion);
        runStep(plan, 0, null);
    }

    private static void runStep(@NotNull InstallPlan plan, int index, @Nullable String primaryUrl) {
        if (!plan.canContinue()) {
            return;
        }
        if (index >= plan.recipe().steps().size()) {
            if (plan.afterCompletion() != null) {
                plan.afterCompletion().accept(plan.credentials());
            }
            return;
        }

        final CmsInstallationRecipe.Step step = plan.recipe().steps().get(index);
        final CmsInstallationRecipe.Context context = new CmsInstallationRecipe.Context(
                plan.projectName(), primaryUrl != null ? primaryUrl : "", plan.credentials().username(),
                plan.credentials().password(), plan.credentials().email(), plan.credentials().loginToken());
        final List<String> arguments = plan.recipe().resolveArguments(step, context);
        final List<CmsInstallationRecipe.FileAction> fileActions = plan.recipe().resolveFileActions(step, context);

        if (arguments.isEmpty()) {
            applyFileActions(plan, index, primaryUrl, fileActions);
            return;
        }

        final GeneralCommandLine commandLine = step.sensitive() ? new GeneralCommandLine() : new PtyCommandLine();
        commandLine.setExePath(plan.binary());
        final byte[] standardInput;
        if (step.sensitive()) {
            commandLine.addParameters("exec", "bash", "-s");
            standardInput = ("set -euo pipefail\nexec " + arguments.stream()
                    .map(CmsProjectInstaller::shellQuote)
                    .collect(Collectors.joining(" ")) + "\n")
                    .getBytes(StandardCharsets.UTF_8);
        } else {
            commandLine.addParameters(arguments);
            standardInput = null;
        }
        commandLine.setWorkDirectory(plan.workingDirectory());
        commandLine.setCharset(StandardCharsets.UTF_8);
        commandLine.withEnvironment("DDEV_NONINTERACTIVE", "true");

        Runner.getInstance(plan.project()).runWithOutcome(commandLine, step.title(), standardInput, () -> {
            if (fileActions.isEmpty()) {
                continueAfterStep(plan, index, primaryUrl);
            } else {
                applyFileActions(plan, index, primaryUrl, fileActions);
            }
        }, () -> showStepFailure(plan, step, index, primaryUrl));
    }

    static @NotNull String shellQuote(@NotNull String value) {
        return "'" + value.replace("'", "'\\''") + "'";
    }

    private static void applyFileActions(@NotNull InstallPlan plan, int index, @Nullable String primaryUrl,
                                         @NotNull List<CmsInstallationRecipe.FileAction> fileActions) {
        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            try {
                if (!plan.canContinue()) {
                    return;
                }
                final Path projectRoot = Path.of(plan.workingDirectory());
                for (CmsInstallationRecipe.FileAction fileAction : fileActions) {
                    switch (fileAction) {
                        case CmsInstallationRecipe.WriteFile writeFile ->
                                writeProjectFile(projectRoot, writeFile);
                        case CmsInstallationRecipe.MoveContents(String relativeDirectory) ->
                                moveProjectContents(projectRoot, relativeDirectory);
                    }
                }
                ApplicationManager.getApplication().invokeLater(
                        () -> continueAfterStep(plan, index, primaryUrl), plan.project().getDisposed());
            } catch (Exception exception) {
                ApplicationManager.getApplication().invokeLater(() -> {
                    final String[] options = new String[]{
                            DdevIntegrationBundle.message("cms.install.retry"),
                            DdevIntegrationBundle.message("cms.install.stop")
                    };
                    final int choice = Messages.showDialog(plan.project(),
                            DdevIntegrationBundle.message("cms.install.files.failed", exception.getMessage()) + "\n\n"
                                    + DdevIntegrationBundle.message("cms.install.partialState"),
                            DdevIntegrationBundle.message(KEY_INSTALL_FAILED_TITLE), options, 0, Messages.getErrorIcon());
                    if (choice == 0) {
                        applyFileActions(plan, index, primaryUrl, fileActions);
                    }
                }, plan.project().getDisposed());
            }
        });
    }

    private static void showStepFailure(@NotNull InstallPlan plan, @NotNull CmsInstallationRecipe.Step step,
                                        int index, @Nullable String primaryUrl) {
        final Project project = plan.project();
        ApplicationManager.getApplication().invokeLater(() -> {
            String message = DdevIntegrationBundle.message("cms.install.step.failed", step.title());
            if (step.failureHelp() != null && !step.failureHelp().isBlank()) {
                message += "\n\n" + step.failureHelp();
            }
            message += "\n\n" + DdevIntegrationBundle.message("cms.install.partialState");
            final boolean canChangeCredentials = step.sensitive() && plan.credentialsPrompter() != null;
            final String[] options = canChangeCredentials
                    ? new String[]{
                            DdevIntegrationBundle.message("cms.install.retry"),
                            DdevIntegrationBundle.message("cms.install.changeCredentials"),
                            DdevIntegrationBundle.message("cms.install.stop")}
                    : new String[]{
                            DdevIntegrationBundle.message("cms.install.retry"),
                            DdevIntegrationBundle.message("cms.install.stop")};
            final int choice = Messages.showDialog(project, message,
                    DdevIntegrationBundle.message(KEY_INSTALL_FAILED_TITLE), options, 0, Messages.getErrorIcon());
            if (choice == 0) {
                runStep(plan, index, primaryUrl);
            } else if (canChangeCredentials && choice == 1) {
                final Credentials updated = plan.credentialsPrompter().get();
                if (updated != null) {
                    runStep(plan.withCredentials(updated), index, primaryUrl);
                }
            }
        }, project.getDisposed());
    }

    static void writeProjectFile(@NotNull Path projectRoot,
                                 @NotNull CmsInstallationRecipe.WriteFile writeFile)
            throws IOException {
        final Path target = resolveWithinProject(projectRoot, writeFile.relativePath());
        Files.createDirectories(target.getParent());
        replaceContents(target, writeFile.content());
    }

    static void moveProjectContents(@NotNull Path projectRoot, @NotNull String relativeDirectory)
            throws IOException {
        final Path source = resolveWithinProject(projectRoot, relativeDirectory);
        if (!Files.isDirectory(source)) {
            throw new IOException("Generated project directory does not exist: " + relativeDirectory);
        }

        final List<Path> entryList;
        try (var entries = Files.list(source)) {
            entryList = entries.toList();
        }
        // Check all conflicts up front so failures never leave a half-populated root.
        for (Path entry : entryList) {
            final String fileName = entry.getFileName().toString();
            final Path target = resolveWithinProject(projectRoot, fileName);
            if (Files.isSymbolicLink(entry)) {
                throw new IOException("Cannot move a linked project entry: " + fileName);
            }
            if (Files.exists(target, LinkOption.NOFOLLOW_LINKS) && (!IGNORED_EMPTY_ENTRIES.contains(fileName)
                    || (".gitignore".equals(fileName) && (!Files.isRegularFile(entry) || !Files.isRegularFile(target))))) {
                throw new IOException("Generated project conflicts with existing file: " + fileName);
            }
        }
        for (Path entry : entryList) {
            final String fileName = entry.getFileName().toString();
            final Path target = resolveWithinProject(projectRoot, fileName);
            if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
                mergeOrDiscardIgnoredEntry(entry, target, fileName);
            } else {
                Files.move(entry, target);
            }
        }
        Files.delete(source);
    }

    private static void mergeOrDiscardIgnoredEntry(@NotNull Path sourceEntry, @NotNull Path targetEntry,
                                                   @NotNull String fileName) throws IOException {
        if (".gitignore".equals(fileName) && Files.isRegularFile(sourceEntry) && Files.isRegularFile(targetEntry)) {
            final List<String> existingLines = Files.readAllLines(targetEntry, StandardCharsets.UTF_8);
            final Set<String> seen = new HashSet<>(existingLines);
            final List<String> mergedLines = new ArrayList<>(existingLines);
            for (final String line : Files.readAllLines(sourceEntry, StandardCharsets.UTF_8)) {
                if (!line.isBlank() && seen.add(line)) {
                    mergedLines.add(line);
                }
            }
            if (mergedLines.size() != existingLines.size()) {
                final String original = Files.readString(targetEntry, StandardCharsets.UTF_8);
                final String newline = original.contains("\r\n") ? "\r\n" : "\n";
                replaceContents(targetEntry, String.join(newline, mergedLines) + newline);
            }
        }
        deleteRecursively(sourceEntry);
    }

    private static void deleteRecursively(@NotNull Path root) throws IOException {
        if (!Files.exists(root)) {
            return;
        }
        try (var stream = Files.walk(root)) {
            for (final Path path : stream.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        }
    }

    // Replace the directory entry instead of truncating an inode shared with another checkout.
    private static void replaceContents(Path target, String contents) throws IOException {
        final Path temp = Files.createTempFile(target.getParent(), ".ddev-install-", ".tmp");
        try {
            if (Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) {
                Files.copy(target, temp, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES,
                        LinkOption.NOFOLLOW_LINKS);
            }
            Files.writeString(temp, contents, StandardCharsets.UTF_8, StandardOpenOption.TRUNCATE_EXISTING,
                    LinkOption.NOFOLLOW_LINKS);
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    static @NotNull Path resolveWithinProject(@NotNull Path projectRoot, @NotNull String relativePath) throws IOException {
        final Path relative = Path.of(relativePath);
        final Path resolved = projectRoot.resolve(relative).normalize();
        if (relative.isAbsolute() || resolved.equals(projectRoot) || !resolved.startsWith(projectRoot)) {
            throw new IllegalArgumentException("CMS installation path escapes the project root");
        }
        Path current = projectRoot;
        if (Files.isSymbolicLink(current)) {
            throw new IOException("CMS installation root is a symbolic link");
        }
        for (Path component : projectRoot.relativize(resolved)) {
            current = current.resolve(component);
            if (Files.isSymbolicLink(current)) {
                throw new IOException("CMS installation path includes a symbolic link: " + relativePath);
            }
        }
        return resolved;
    }

    private static void continueAfterStep(@NotNull InstallPlan plan, int index, @Nullable String primaryUrl) {
        if (index == 0) {
            prepareInstallation(plan, plan.binary(),
                    resolvedUrl -> runStep(plan, index + 1, resolvedUrl));
        } else {
            runStep(plan, index + 1, primaryUrl);
        }
    }

    private record InstallPlan(
            @NotNull Project project,
            @NotNull String binary,
            @NotNull String workingDirectory,
            @NotNull String projectName,
            @NotNull CmsInstallationRecipe recipe,
            @NotNull Credentials credentials,
            @Nullable Supplier<Credentials> credentialsPrompter,
            @Nullable Consumer<Credentials> afterCompletion
    ) {
        // DDEV would walk up to the nearest enclosing project if this config disappeared.
        private boolean canContinue() {
            if (this.project.isDisposed()) {
                return false;
            }
            final Path root = Path.of(this.workingDirectory);
            try {
                final Path config = root.resolve(".ddev/config.yaml");
                if (Files.isRegularFile(config) && config.equals(config.toRealPath())) {
                    return true;
                }
            } catch (IOException ignored) {
                // Refuse to run a command in an unverified directory.
            }
            ApplicationManager.getApplication().invokeLater(() -> Messages.showErrorDialog(this.project,
                    DdevIntegrationBundle.message("addProject.directory.unsafe"),
                    DdevIntegrationBundle.message(KEY_INSTALL_FAILED_TITLE)), this.project.getDisposed());
            return false;
        }

        private InstallPlan withCredentials(@NotNull Credentials updated) {
            return new InstallPlan(this.project, this.binary, this.workingDirectory, this.projectName, this.recipe, updated,
                    this.credentialsPrompter, this.afterCompletion);
        }
    }

    // A project name can reuse a database volume even when the source directory is new.
    static boolean hasEmptyDatabase(@NotNull String binary, @NotNull String directory, @Nullable DatabaseInfo info) {
        if (info == null || info.type() == null) {
            return false;
        }
        final GeneralCommandLine check = new GeneralCommandLine(binary)
                .withWorkDirectory(directory)
                .withEnvironment("DDEV_NONINTERACTIVE", "true");
        if (info.type() == DatabaseInfo.Type.POSTGRESQL) {
            check.addParameters("psql", "-XAt", "-d", "db", "-c",
                    "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema NOT IN ('pg_catalog', 'information_schema')");
        } else {
            check.addParameters("mysql", "--batch", "--skip-column-names", "--database=db", "-e",
                    "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE()");
        }
        try {
            final ProcessOutput output = ProcessExecutor.getInstance().executeCommandLine(check, 30_000, false);
            return !output.isTimeout() && !output.isCancelled() && output.getExitCode() == 0
                    && "0".equals(output.getStdout().trim());
        } catch (ExecutionException exception) {
            return false;
        }
    }

    private static void prepareInstallation(@NotNull InstallPlan plan, @NotNull String binary,
                                             @NotNull Consumer<String> callback) {
        final Project project = plan.project();
        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            try {
                if (!plan.canContinue()) {
                    return;
                }
                final Description description = Ddev.getInstance().describeProject(binary, project, plan.projectName());
                final String primaryUrl = description.getPrimaryUrl();

                if (primaryUrl == null || primaryUrl.isBlank()) {
                    throw new CommandFailedException("DDEV did not report a primary URL");
                }

                if (!plan.recipe().configArguments().contains("--omit-containers=db")
                        && !hasEmptyDatabase(binary, plan.workingDirectory(), description.getDatabaseInfo())) {
                    ApplicationManager.getApplication().invokeLater(() -> Messages.showErrorDialog(project,
                            DdevIntegrationBundle.message("cms.install.databaseNotEmpty"),
                            DdevIntegrationBundle.message(KEY_INSTALL_FAILED_TITLE)), project.getDisposed());
                    return;
                }
                ApplicationManager.getApplication().invokeLater(() -> callback.accept(primaryUrl), project.getDisposed());
            } catch (CommandFailedException exception) {
                ApplicationManager.getApplication().invokeLater(() -> Messages.showErrorDialog(project,
                        DdevIntegrationBundle.message("cms.install.primaryUrl.failed"),
                        DdevIntegrationBundle.message(KEY_INSTALL_FAILED_TITLE)), project.getDisposed());
            }
        });
    }

    public record Credentials(@NotNull String username, @NotNull String password, @NotNull String email,
                              @NotNull String loginToken) {
        private static final SecureRandom SECURE_RANDOM = new SecureRandom();
        public static final Credentials NONE = new Credentials("", "", "", "");

        @Override
        public String toString() {
            return "Credentials[redacted]";
        }

        public static @NotNull Credentials create(@NotNull String username, @NotNull String password,
                                                   @NotNull String email) {
            final byte[] token = new byte[32];
            SECURE_RANDOM.nextBytes(token);
            return new Credentials(username, password, email, HexFormat.of().formatHex(token));
        }
    }
}
