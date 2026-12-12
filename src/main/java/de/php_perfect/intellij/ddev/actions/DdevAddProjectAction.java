package de.php_perfect.intellij.ddev.actions;

import com.intellij.ide.BrowserUtil;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.fileChooser.FileChooser;
import com.intellij.openapi.fileChooser.FileChooserDescriptor;
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory;
import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.progress.Task;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.MessageDialogBuilder;
import com.intellij.openapi.ui.Messages;
import com.intellij.openapi.ui.popup.JBPopupFactory;
import com.intellij.openapi.util.text.StringUtil;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.ui.SimpleListCellRenderer;
import de.php_perfect.intellij.ddev.DdevIntegrationBundle;
import de.php_perfect.intellij.ddev.cmd.CommandFailedException;
import de.php_perfect.intellij.ddev.cmd.Ddev;
import de.php_perfect.intellij.ddev.cmd.DdevConfigOptions;
import de.php_perfect.intellij.ddev.cmd.DdevConfigOptionsLoader;
import de.php_perfect.intellij.ddev.cmd.DdevProjectName;
import de.php_perfect.intellij.ddev.cmd.DdevRunner;
import de.php_perfect.intellij.ddev.cmd.Description;
import de.php_perfect.intellij.ddev.cms.CmsInstallationRecipe;
import de.php_perfect.intellij.ddev.cms.CmsProjectInstaller;
import de.php_perfect.intellij.ddev.settings.DdevSettingsState;
import de.php_perfect.intellij.ddev.state.DdevStateManager;
import de.php_perfect.intellij.ddev.state.State;
import de.php_perfect.intellij.ddev.util.DdevProjectOpener;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.*;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Registers a directory as a new DDEV project by running {@code ddev config} in it,
 * optionally installing a supported CMS recipe.
 */
public final class DdevAddProjectAction extends DdevRunAction {
    static final String AUTODETECT = DdevIntegrationBundle.message("addProject.type.autodetect");
    static final String INSTALL_CMS = DdevIntegrationBundle.message("addProject.type.installCms");
    private static final String KEY_NAME_TITLE = "addProject.name.title";
    private static final String KEY_CREDENTIALS_TITLE = "cms.install.credentials.title";
    private static final String CONFIG_FILE = "config.yaml";
    private static final String DDEV_DIR = ".ddev";
    private static final Set<String> COMPOSER_METADATA_DIRS = Set.of(".idea", ".git", DDEV_DIR, ".vscode");

    @Override
    protected void run(@NotNull Project project) {
        final FileChooserDescriptor descriptor = FileChooserDescriptorFactory.singleDir()
                .withTitle(DdevIntegrationBundle.message("addProject.chooseDirectory.title"))
                .withDescription(DdevIntegrationBundle.message("addProject.chooseDirectory.description"));

        final VirtualFile directory = FileChooser.chooseFile(descriptor, project, null);

        if (directory == null) {
            return;
        }

        final String defaultName = StringUtil.trimLeading(
                StringUtil.trimTrailing(
                        directory.getName().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9-]", "-"),
                        '-'
                ),
                '-'
        );
        final String projectName = Messages.showInputDialog(
                project,
                DdevIntegrationBundle.message("addProject.name.message"),
                DdevIntegrationBundle.message(KEY_NAME_TITLE),
                null,
                defaultName,
                null
        );

        if (projectName == null || projectName.isBlank()) {
            return;
        }
        final String trimmedName = projectName.trim();
        if (!isValidProjectName(trimmedName)) {
            Messages.showErrorDialog(project,
                    DdevIntegrationBundle.message("addProject.name.invalid", trimmedName),
                    DdevIntegrationBundle.message(KEY_NAME_TITLE));
            return;
        }

        chooseProjectType(project, directory.getPath(), trimmedName);
    }

    static boolean isValidProjectName(@NotNull String name) {
        return DdevProjectName.isValid(name);
    }

    static void chooseProjectType(@NotNull Project project, @NotNull String directory, @NotNull String projectName) {
        new Task.Backgroundable(project, DdevIntegrationBundle.message("configOptions.loading"), true) {
            private DdevConfigOptions options;

            @Override
            public void run(@NotNull ProgressIndicator indicator) {
                this.options = DdevConfigOptionsLoader.getInstance().load(project, indicator);
            }

            @Override
            public void onSuccess() {
                final List<String> projectTypes = new ArrayList<>();
                projectTypes.add(AUTODETECT);
                projectTypes.add(INSTALL_CMS);
                projectTypes.addAll(this.options.projectTypes());

                JBPopupFactory.getInstance()
                        .createPopupChooserBuilder(projectTypes)
                        .setTitle(DdevIntegrationBundle.message("addProject.type.title"))
                        .setNamerForFiltering(type -> type)
                        .setFilterAlwaysVisible(true)
                        .setItemChosenCallback(type -> {
                            if (INSTALL_CMS.equals(type)) {
                                chooseCmsRecipe(project, directory, projectName);
                            } else {
                                final CmsInstallationRecipe automaticRecipe =
                                        DdevSettingsState.getInstance(project).automaticallyInstallCms
                                                ? CmsInstallationRecipe.forAutomaticProjectType(type)
                                                : null;
                                createProject(project, directory, projectName, type, automaticRecipe);
                            }
                        })
                        .createPopup()
                        .showCenteredInCurrentWindow(project);
            }
        }.queue();
    }

    static void chooseCmsRecipe(@NotNull Project project, @NotNull String directory, @NotNull String projectName) {
        final List<CmsInstallationRecipe> recipes = CmsInstallationRecipe.all();
        JBPopupFactory.getInstance().createPopupChooserBuilder(recipes)
                .setTitle(DdevIntegrationBundle.message("cms.install.choose.title"))
                .setRenderer(new SimpleListCellRenderer<>() {
                    @Override
                    public void customize(@NotNull JList<? extends CmsInstallationRecipe> list,
                                          CmsInstallationRecipe value, int index, boolean selected,
                                          boolean hasFocus) {
                        this.setText(value != null ? value.displayName() : "");
                    }
                })
                .setNamerForFiltering(CmsInstallationRecipe::displayName)
                .setFilterAlwaysVisible(true)
                .setItemChosenCallback(recipe -> createProject(project, directory, projectName,
                        recipe.projectType(), recipe))
                .createPopup().showCenteredInCurrentWindow(project);
    }

    static void createProject(@NotNull Project project, @NotNull String directory,
                              @NotNull String projectName, @NotNull String type,
                              @Nullable CmsInstallationRecipe requestedRecipe) {
        if (!isValidProjectName(projectName)) {
            Messages.showErrorDialog(project,
                    DdevIntegrationBundle.message("addProject.name.invalid", projectName),
                    DdevIntegrationBundle.message(KEY_NAME_TITLE));
            return;
        }

        final Selection selected = inspectDirectory(directory);
        if (selected == null) {
            showUnsafeDirectory(project);
            return;
        }
        final boolean existing = selected.config() != null;
        if (existing && !MessageDialogBuilder.yesNo(
                DdevIntegrationBundle.message("addProject.existingConfig.title"),
                DdevIntegrationBundle.message("addProject.existingConfig.message", projectName)
        ).ask(project)) {
            return;
        }

        // Reconfiguring an existing project never grants permission to replace its database.
        CmsInstallationRecipe recipe = existing ? null : requestedRecipe;

        if (recipe != null && !isEmptyDirectory(directory, recipe)) {
            final boolean configureOnly = MessageDialogBuilder.yesNo(
                    DdevIntegrationBundle.message("cms.install.nonEmpty.title"),
                    DdevIntegrationBundle.message("cms.install.nonEmpty.message")
            ).ask(project);

            if (!configureOnly) {
                return;
            }

            recipe = null;
        }

        configureProject(project, directory, projectName, type, selected, recipe);
    }

    private static void configureProject(Project project, String directory, String projectName, String type,
                                         Selection selected, @Nullable CmsInstallationRecipe recipe) {
        final List<String> arguments = new ArrayList<>();
        arguments.add("--project-name=" + projectName);
        if (recipe != null) {
            arguments.addAll(recipe.configArguments());
        } else if (!AUTODETECT.equals(type)) {
            arguments.add("--project-type=" + type);
        }

        final CmsProjectInstaller.Credentials credentials = recipe != null && recipe.requiresCredentials()
                ? requestCredentials(project)
                : CmsProjectInstaller.Credentials.NONE;

        if (credentials == null) {
            return;
        }

        // A modal dialog can outlive the directory or the configuration the user inspected.
        if (!selected.equals(inspectDirectory(directory))
                || (recipe != null && !isEmptyDirectory(directory, recipe))) {
            showUnsafeDirectory(project);
            return;
        }
        DdevRunner.getInstance().createProject(project, directory,
                () -> afterConfiguration(project, directory, projectName, selected.root(), recipe, credentials),
                arguments.toArray(new String[0]));
    }

    private record ConfigStamp(Object key, FileTime modified, long size) {}
    private record Selection(Path root, Object key, @Nullable ConfigStamp config) {}

    private static @Nullable Selection inspectDirectory(String directory) {
        try {
            final Path root = Path.of(directory).toRealPath();
            final Path metadata = root.resolve(DDEV_DIR);
            final Path config = metadata.resolve(CONFIG_FILE);
            if (insideAnotherProject(root) || Files.isSymbolicLink(metadata) || Files.isSymbolicLink(config)) {
                return null;
            }
            final var folder = Files.readAttributes(root, BasicFileAttributes.class);
            if (!folder.isDirectory()) {
                return null;
            }
            if (Files.notExists(config)) {
                return new Selection(root, folder.fileKey(), null);
            }
            final var attrs = Files.readAttributes(config, BasicFileAttributes.class);
            if (!attrs.isRegularFile()) {
                return null;
            }
            return new Selection(root, folder.fileKey(),
                    new ConfigStamp(attrs.fileKey(), attrs.lastModifiedTime(), attrs.size()));
        } catch (IOException | java.nio.file.InvalidPathException exception) {
            return null;
        }
    }

    private static void afterConfiguration(Project project, String directory, String projectName, Path selected,
                                           @Nullable CmsInstallationRecipe recipe, CmsProjectInstaller.Credentials credentials) {
        if (recipe == null) {
            askToOpenProject(project, directory, projectName);
        } else if (!ownsConfig(selected, directory)) {
            showUnsafeDirectory(project);
        } else {
            CmsProjectInstaller.install(project, directory, projectName, recipe, credentials,
                    () -> requestCredentials(project),
                    finalCredentials -> askAfterCmsInstall(project, directory, projectName, recipe, finalCredentials));
        }
    }

    static void askAfterCmsInstall(@NotNull Project project, @NotNull String directory,
                                   @NotNull String projectName,
                                   @NotNull CmsInstallationRecipe recipe,
                                   @NotNull CmsProjectInstaller.Credentials credentials) {
        ApplicationManager.getApplication().invokeLater(() -> {
            final String[] options = {
                    DdevIntegrationBundle.message("cms.install.result.openBrowser"),
                    DdevIntegrationBundle.message("cms.install.result.openIde"),
                    DdevIntegrationBundle.message("cms.install.result.close")
            };
            final int choice = Messages.showDialog(project,
                    DdevIntegrationBundle.message("cms.install.result.message", recipe.displayName()),
                    DdevIntegrationBundle.message("cms.install.result.title"), options, 0,
                    Messages.getInformationIcon());
            if (choice == 0) {
                openInstalledSite(project, projectName, recipe, credentials);
            } else if (choice == 1) {
                DdevProjectOpener.openInNewWindow(directory);
            }
        }, project.getDisposed());
    }

    static void openInstalledSite(@NotNull Project project, @NotNull String projectName,
                                  @NotNull CmsInstallationRecipe recipe,
                                  @NotNull CmsProjectInstaller.Credentials credentials) {
        final State state = DdevStateManager.getInstance(project).getState();
        final String binary = state.getDdevBinary();
        if (!state.isAvailable() || binary == null || binary.isBlank()) {
            return;
        }

        new Task.Backgroundable(project, DdevIntegrationBundle.message("cms.install.result.loadingUrl"), true) {
            private String url;

            @Override
            public void run(@NotNull ProgressIndicator indicator) {
                try {
                    final Description description = Ddev.getInstance().describeProject(binary, project, projectName);
                    if (description.getPrimaryUrl() != null) {
                        this.url = recipe.firstLaunchUrl(description.getPrimaryUrl(), credentials.username(),
                                credentials.loginToken());
                    }
                } catch (CommandFailedException ignored) {
                    this.url = null;
                }
            }

            @Override
            public void onSuccess() {
                if (project.isDisposed()) {
                    return;
                }
                if (this.url != null) {
                    BrowserUtil.browse(this.url);
                } else {
                    Messages.showErrorDialog(project,
                            DdevIntegrationBundle.message("cms.install.primaryUrl.failed"),
                            DdevIntegrationBundle.message("cms.install.failed.title"));
                }
            }
        }.queue();
    }

    static void askToOpenProject(@NotNull Project project, @NotNull String directory,
                                 @NotNull String projectName) {
        ApplicationManager.getApplication().invokeLater(() -> {
            final boolean openProject = MessageDialogBuilder.yesNo(
                    DdevIntegrationBundle.message("addProject.open.title"),
                    DdevIntegrationBundle.message("addProject.open.message", projectName)
            ).ask(project);

            if (openProject) {
                DdevProjectOpener.openInNewWindow(directory);
            }
        }, project.getDisposed());
    }

    static @Nullable CmsProjectInstaller.Credentials requestCredentials(@NotNull Project project) {
        final String username = Messages.showInputDialog(project,
                DdevIntegrationBundle.message("cms.install.credentials.username"),
                DdevIntegrationBundle.message(KEY_CREDENTIALS_TITLE), null, "admin", null);
        if (username == null || username.isBlank()) {
            return null;
        }

        final String password = Messages.showPasswordDialog(project,
                DdevIntegrationBundle.message("cms.install.credentials.password"),
                DdevIntegrationBundle.message(KEY_CREDENTIALS_TITLE), null);
        if (password == null || password.isBlank()) {
            return null;
        }

        final String email = Messages.showInputDialog(project,
                DdevIntegrationBundle.message("cms.install.credentials.email"),
                DdevIntegrationBundle.message(KEY_CREDENTIALS_TITLE), null,
                "admin@example.com", null);
        if (email == null || email.isBlank()) {
            return null;
        }

        return CmsProjectInstaller.Credentials.create(username.trim(), password, email.trim());
    }

    private static void showUnsafeDirectory(@NotNull Project project) {
        Messages.showErrorDialog(project, DdevIntegrationBundle.message("addProject.directory.unsafe"),
                DdevIntegrationBundle.message(KEY_NAME_TITLE));
    }

    static boolean ownsConfig(@NotNull Path selected, @NotNull String directory) {
        try {
            final Path config = Path.of(directory, DDEV_DIR, CONFIG_FILE);
            return Files.isRegularFile(config) && config.toRealPath().equals(selected.resolve(".ddev/config.yaml"));
        } catch (IOException exception) {
            return false;
        }
    }

    private static boolean insideAnotherProject(@NotNull Path selected) {
        if (hasExistingConfig(selected.toString())) {
            return !ownsConfig(selected, selected.toString());
        }
        for (Path parent = selected.getParent(); parent != null; parent = parent.getParent()) {
            if (hasExistingConfig(parent.toString())) {
                return true;
            }
        }
        return false;
    }

    static boolean hasExistingConfig(@NotNull String directory) {
        return Files.isRegularFile(Path.of(directory, DDEV_DIR, CONFIG_FILE));
    }

    static boolean isEmptyDirectory(@NotNull String directory, @NotNull CmsInstallationRecipe recipe) {
        final Path metadata = Path.of(directory, DDEV_DIR);
        if (Files.exists(metadata)) {
            try (var entries = Files.list(metadata)) {
                if (entries.findAny().isPresent()) {
                    return false;
                }
            } catch (IOException exception) {
                return false;
            }
        }
        try (var entries = Files.list(Path.of(directory))) {
            // DDEV skips metadata directories during composer create-project, but rejects root files.
            if (recipe.usesComposerCreateProject()) {
                return entries.allMatch(entry -> COMPOSER_METADATA_DIRS.contains(entry.getFileName().toString())
                        && Files.isDirectory(entry, java.nio.file.LinkOption.NOFOLLOW_LINKS));
            }
            return entries.allMatch(entry -> !Files.isSymbolicLink(entry)
                    && CmsProjectInstaller.IGNORED_EMPTY_ENTRIES.contains(entry.getFileName().toString()));
        } catch (IOException exception) {
            return false;
        }
    }

    @Override
    protected boolean isActive(@NotNull Project project) {
        final State state = DdevStateManager.getInstance(project).getState();

        return state.isAvailable();
    }
}
