package de.php_perfect.intellij.ddev.actions;

import com.intellij.ide.BrowserUtil;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.ui.Messages;
import com.intellij.openapi.ui.TestDialog;
import com.intellij.openapi.ui.TestDialogManager;
import com.intellij.openapi.ui.TestInputDialog;
import com.intellij.openapi.ui.popup.IPopupChooserBuilder;
import com.intellij.openapi.ui.popup.JBPopup;
import com.intellij.openapi.ui.popup.JBPopupFactory;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.ServiceContainerUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.util.Consumer;
import de.php_perfect.intellij.ddev.cmd.CommandFailedException;
import de.php_perfect.intellij.ddev.cmd.Ddev;
import de.php_perfect.intellij.ddev.cmd.DdevConfigOptions;
import de.php_perfect.intellij.ddev.cmd.DdevConfigOptionsLoader;
import de.php_perfect.intellij.ddev.cmd.DdevRunner;
import de.php_perfect.intellij.ddev.cmd.Description;
import de.php_perfect.intellij.ddev.cms.CmsInstallationRecipe;
import de.php_perfect.intellij.ddev.cms.CmsProjectInstaller;
import de.php_perfect.intellij.ddev.settings.DdevSettingsState;
import de.php_perfect.intellij.ddev.util.DdevProjectOpener;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

final class DdevAddProjectActionTest extends BasePlatformTestCase {
    @TempDir
    private Path tempDir;

    private DdevRunner runner;
    private Ddev ddev;
    private DdevConfigOptionsLoader optionsLoader;

    @Override
    @BeforeEach
    protected void setUp() throws Exception {
        super.setUp();
        this.runner = Mockito.mock(DdevRunner.class);
        this.ddev = Mockito.mock(Ddev.class);
        this.optionsLoader = Mockito.mock(DdevConfigOptionsLoader.class);
        ServiceContainerUtil.replaceService(ApplicationManager.getApplication(), DdevRunner.class, this.runner, getTestRootDisposable());
        ServiceContainerUtil.replaceService(ApplicationManager.getApplication(), Ddev.class, this.ddev, getTestRootDisposable());
        ServiceContainerUtil.replaceService(ApplicationManager.getApplication(), DdevConfigOptionsLoader.class, this.optionsLoader, getTestRootDisposable());
        Mockito.when(this.optionsLoader.load(Mockito.eq(getProject()), Mockito.any(ProgressIndicator.class))).thenReturn(
                new DdevConfigOptions(List.of("php", "laravel"), List.of("8.3"), List.of("22"), List.of("nginx-fpm"), List.of("mariadb:10.11")));
    }

    @Override
    @AfterEach
    protected void tearDown() throws Exception {
        try {
            TestDialogManager.setTestDialog(TestDialog.DEFAULT);
            TestDialogManager.setTestInputDialog(TestInputDialog.DEFAULT);
            DdevSettingsState.getInstance(getProject()).automaticallyInstallCms = false;
        } finally {
            super.tearDown();
        }
    }

    @Test
    void noImplicitReconfigurationOfEnclosingProject() throws Exception {
        Files.createDirectories(this.tempDir.resolve(".ddev"));
        Files.writeString(this.tempDir.resolve(".ddev/config.yaml"), "name: parent\ntype: php\n");
        final Path child = Files.createDirectory(this.tempDir.resolve("empty"));
        TestDialogManager.setTestDialog(TestDialog.NO);
        DdevAddProjectAction.createProject(getProject(), child.toString(), "child", "php", null);
        Mockito.verifyNoInteractions(this.runner);
    }

    @Test
    void activeOnlyWhenDdevAvailable() {
        final DdevAddProjectAction action = new DdevAddProjectAction();
        DdevStateStub.install(getProject(), getTestRootDisposable(), true, false, null);
        assertThat(action.isActive(getProject())).isTrue();

        DdevStateStub.install(getProject(), getTestRootDisposable(), false, false, null);
        assertThat(action.isActive(getProject())).isFalse();
    }

    @Test
    void detectsEmptyAndNonEmptyDirectoriesAndValidatesProjectNames() throws Exception {
        assertThat(DdevAddProjectAction.isEmptyDirectory(this.tempDir.toString(), CmsInstallationRecipe.byId("laravel"))).isTrue();

        // IDE/VCS/DDEV metadata directories still count as empty for CMS scaffolding
        Files.createDirectories(this.tempDir.resolve(".idea"));
        Files.createDirectories(this.tempDir.resolve(".git"));
        Files.createDirectories(this.tempDir.resolve(".ddev"));
        assertThat(DdevAddProjectAction.isEmptyDirectory(this.tempDir.toString(), CmsInstallationRecipe.byId("laravel"))).isTrue();

        Files.writeString(this.tempDir.resolve("README.md"), "hello");
        assertThat(DdevAddProjectAction.isEmptyDirectory(this.tempDir.toString(), CmsInstallationRecipe.byId("laravel"))).isFalse();
        assertThat(DdevAddProjectAction.isEmptyDirectory(this.tempDir.resolve("does-not-exist").toString(), CmsInstallationRecipe.byId("laravel"))).isFalse();

        // Existing .ddev/config.yaml requires confirmation before reconfiguring
        Files.writeString(this.tempDir.resolve(".ddev/config.yaml"), "name: existing\n");
        TestDialogManager.setTestDialog(TestDialog.NO);
        DdevAddProjectAction.createProject(getProject(), this.tempDir.toString(), "demo", "php", null);
        Mockito.verifyNoInteractions(this.runner);

        // Invalid project names are rejected before running ddev config
        TestDialogManager.setTestDialog(TestDialog.OK);
        DdevAddProjectAction.createProject(getProject(), this.tempDir.toString(), "bad name!", "php", null);
        Mockito.verifyNoInteractions(this.runner);
    }

    @Test
    @SuppressWarnings("unchecked")
    void chooseProjectTypeAndCreateProjectInvokeRunner() {
        final ArgumentCaptor<Consumer<Object>> callbackCaptor = mockPopupFactory();

        DdevAddProjectAction.chooseProjectType(getProject(), this.tempDir.toString(), "demo");
        dispatchEvents();

        // Choosing autodetect creates project without --project-type
        callbackCaptor.getValue().consume(DdevAddProjectAction.AUTODETECT);
        Mockito.verify(this.runner).createProject(Mockito.eq(getProject()), Mockito.eq(this.tempDir.toString()),
                Mockito.any(Runnable.class), Mockito.eq("--project-name=demo"));

        // Choosing explicit type passes --project-type
        callbackCaptor.getValue().consume("php");
        Mockito.verify(this.runner).createProject(Mockito.eq(getProject()), Mockito.eq(this.tempDir.toString()),
                Mockito.any(Runnable.class), Mockito.eq("--project-name=demo"), Mockito.eq("--project-type=php"));

        // Choosing INSTALL_CMS opens recipe chooser
        callbackCaptor.getValue().consume(DdevAddProjectAction.INSTALL_CMS);
        final CmsInstallationRecipe laravel = CmsInstallationRecipe.byId("laravel");
        assertThat(laravel).isNotNull();
        callbackCaptor.getValue().consume(laravel);
        Mockito.verify(this.runner).createProject(Mockito.eq(getProject()), Mockito.eq(this.tempDir.toString()),
                Mockito.any(Runnable.class), Mockito.eq("--project-name=demo"), Mockito.any(), Mockito.any());
    }

    @Test
    void existingDdevMetadataAllowsConfigurationOnlyEvenWhenSourcesAreGone() throws Exception {
        final Path metadata = Files.createDirectories(this.tempDir.resolve(".ddev/db_snapshots"));
        final String root = this.tempDir.toString();
        assertThat(DdevAddProjectAction.isEmptyDirectory(root, CmsInstallationRecipe.byId("laravel"))).isFalse();
        Files.writeString(metadata.getParent().resolve("config.yaml"), "name: existing\ntype: magento2\n");

        TestDialogManager.setTestDialog(TestDialog.YES);
        DdevAddProjectAction.createProject(getProject(), root, "existing", "magento2", CmsInstallationRecipe.byId("magento2"));
        Mockito.verify(this.runner).createProject(Mockito.eq(getProject()), Mockito.eq(root),
                Mockito.any(Runnable.class), Mockito.eq("--project-name=existing"), Mockito.eq("--project-type=magento2"));
    }

    @Test
    void nonEmptyDirectoryPromptsBeforeFallbackToConfigOnly() throws Exception {
        Files.writeString(this.tempDir.resolve("existing.txt"), "data");
        final CmsInstallationRecipe laravel = CmsInstallationRecipe.byId("laravel");
        assertThat(laravel).isNotNull();

        TestDialogManager.setTestDialog(TestDialog.NO);
        DdevAddProjectAction.createProject(getProject(), this.tempDir.toString(), "demo", "laravel", laravel);
        Mockito.verifyNoInteractions(this.runner);

        TestDialogManager.setTestDialog(TestDialog.YES);
        DdevAddProjectAction.createProject(getProject(), this.tempDir.toString(), "demo", "laravel", laravel);
        Mockito.verify(this.runner).createProject(Mockito.eq(getProject()), Mockito.eq(this.tempDir.toString()),
                Mockito.any(Runnable.class), Mockito.eq("--project-name=demo"), Mockito.eq("--project-type=laravel"));
    }

    @Test
    void askToOpenAndAskAfterInstallHandleCloseAndUrlFailure() throws Exception {
        DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.RUNNING);
        TestDialogManager.setTestDialog(TestDialog.NO);
        DdevAddProjectAction.askToOpenProject(getProject(), this.tempDir.toString(), "demo");
        dispatchEvents();

        final CmsInstallationRecipe laravel = CmsInstallationRecipe.byId("laravel");
        assertThat(laravel).isNotNull();
        TestDialogManager.setTestDialog(message -> 2); // Close
        DdevAddProjectAction.askAfterCmsInstall(getProject(), this.tempDir.toString(), "demo", laravel,
                CmsProjectInstaller.Credentials.NONE);
        dispatchEvents();

        Mockito.when(this.ddev.describeProject(Mockito.anyString(), Mockito.eq(getProject()), Mockito.eq("demo")))
                .thenThrow(new CommandFailedException("failed"));
        TestDialogManager.setTestDialog(TestDialog.OK);
        DdevAddProjectAction.openInstalledSite(getProject(), "demo", laravel, CmsProjectInstaller.Credentials.NONE);
        dispatchEvents();

        // Missing binary returns cleanly
        DdevStateStub.install(getProject(), getTestRootDisposable(), false, false, null);
        DdevAddProjectAction.openInstalledSite(getProject(), "demo", laravel, CmsProjectInstaller.Credentials.NONE);

        // Request credentials cancellation paths
        TestDialogManager.setTestInputDialog(msg -> null);
        ApplicationManager.getApplication().invokeAndWait(() ->
                assertThat(DdevAddProjectAction.requestCredentials(getProject())).isNull());

        // Automatically install CMS flag picks recipe for automatic project types
        DdevSettingsState.getInstance(getProject()).automaticallyInstallCms = true;
        final ArgumentCaptor<Consumer<Object>> callbackCaptor = mockPopupFactory();
        DdevAddProjectAction.chooseProjectType(getProject(), this.tempDir.toString(), "auto-laravel");
        dispatchEvents();
        callbackCaptor.getValue().consume("laravel");
        final ArgumentCaptor<Runnable> afterCreate = ArgumentCaptor.forClass(Runnable.class);
        Mockito.verify(this.runner).createProject(Mockito.eq(getProject()), Mockito.eq(this.tempDir.toString()),
                afterCreate.capture(), Mockito.eq("--project-name=auto-laravel"), Mockito.any(), Mockito.any());
        // Also exercise non-CMS afterCreate callback
        final ArgumentCaptor<Runnable> afterPhp = ArgumentCaptor.forClass(Runnable.class);
        DdevAddProjectAction.createProject(getProject(), this.tempDir.toString(), "plain-php", "php", null);
        Mockito.verify(this.runner).createProject(Mockito.eq(getProject()), Mockito.eq(this.tempDir.toString()),
                afterPhp.capture(), Mockito.eq("--project-name=plain-php"), Mockito.eq("--project-type=php"));
        TestDialogManager.setTestDialog(TestDialog.NO);
        afterPhp.getValue().run();
        dispatchEvents();
    }

    @Test
    void openInstalledSiteOpensBrowserAndAskAfterInstallHandlesChoices() throws Exception {
        DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.RUNNING);
        final CmsInstallationRecipe laravel = CmsInstallationRecipe.byId("laravel");
        assertThat(laravel).isNotNull();

        final Description description = Description.builder()
                .name("demo")
                .primaryUrl("https://demo.ddev.site")
                .status(Description.Status.RUNNING)
                .build();
        Mockito.when(this.ddev.describeProject(Mockito.anyString(), Mockito.eq(getProject()), Mockito.eq("demo")))
                .thenReturn(description);

        ApplicationManager.getApplication().invokeAndWait(() -> {
            try (MockedStatic<BrowserUtil> browserMock = Mockito.mockStatic(BrowserUtil.class);
                 MockedStatic<DdevProjectOpener> openerMock = Mockito.mockStatic(DdevProjectOpener.class)) {
                TestDialogManager.setTestDialog(message -> 0); // Open in Browser
                DdevAddProjectAction.askAfterCmsInstall(getProject(), this.tempDir.toString(), "demo", laravel,
                        CmsProjectInstaller.Credentials.NONE);
                PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
                browserMock.verify(() -> BrowserUtil.browse("https://demo.ddev.site"));

                TestDialogManager.setTestDialog(message -> 1); // Open in IDE
                DdevAddProjectAction.askAfterCmsInstall(getProject(), this.tempDir.toString(), "demo", laravel,
                        CmsProjectInstaller.Credentials.NONE);
                PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
                openerMock.verify(() -> DdevProjectOpener.openInNewWindow(this.tempDir.toString()));

                TestDialogManager.setTestDialog(TestDialog.YES);
                DdevAddProjectAction.askToOpenProject(getProject(), this.tempDir.toString(), "demo");
                PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
                openerMock.verify(() -> DdevProjectOpener.openInNewWindow(this.tempDir.toString()), Mockito.times(2));
            }
        });
    }

    @Test
    void requestCredentialsHandlesSuccessAndCancellationPaths() {
        final CmsInstallationRecipe wordpress = CmsInstallationRecipe.byId("wordpress");
        assertThat(wordpress).isNotNull();

        try (MockedStatic<Messages> messagesMock = Mockito.mockStatic(Messages.class)) {
            // Cancelled at username
            messagesMock.when(() -> Messages.showInputDialog(Mockito.eq(getProject()), Mockito.anyString(),
                    Mockito.anyString(), Mockito.isNull(), Mockito.eq("admin"), Mockito.isNull())).thenReturn("");
            assertThat(DdevAddProjectAction.requestCredentials(getProject())).isNull();

            // Cancelled at password
            messagesMock.when(() -> Messages.showInputDialog(Mockito.eq(getProject()), Mockito.anyString(),
                    Mockito.anyString(), Mockito.isNull(), Mockito.eq("admin"), Mockito.isNull())).thenReturn("editor");
            messagesMock.when(() -> Messages.showPasswordDialog(Mockito.eq(getProject()), Mockito.anyString(),
                    Mockito.anyString(), Mockito.isNull())).thenReturn(null);
            assertThat(DdevAddProjectAction.requestCredentials(getProject())).isNull();

            // Cancelled at email
            messagesMock.when(() -> Messages.showPasswordDialog(Mockito.eq(getProject()), Mockito.anyString(),
                    Mockito.anyString(), Mockito.isNull())).thenReturn("s3cr3t");
            messagesMock.when(() -> Messages.showInputDialog(Mockito.eq(getProject()), Mockito.anyString(),
                    Mockito.anyString(), Mockito.isNull(), Mockito.eq("admin@example.com"), Mockito.isNull()))
                    .thenReturn("   ");
            assertThat(DdevAddProjectAction.requestCredentials(getProject())).isNull();

            // Full success
            messagesMock.when(() -> Messages.showInputDialog(Mockito.eq(getProject()), Mockito.anyString(),
                    Mockito.anyString(), Mockito.isNull(), Mockito.eq("admin@example.com"), Mockito.isNull()))
                    .thenReturn(" editor@example.com ");
            final CmsProjectInstaller.Credentials credentials = DdevAddProjectAction.requestCredentials(getProject());
            assertThat(credentials).isNotNull();
            assertThat(credentials.username()).isEqualTo("editor");
            assertThat(credentials.password()).isEqualTo("s3cr3t");
            assertThat(credentials.email()).isEqualTo("editor@example.com");

            // createProject aborts when credentials dialog is cancelled
            messagesMock.when(() -> Messages.showInputDialog(Mockito.eq(getProject()), Mockito.anyString(),
                    Mockito.anyString(), Mockito.isNull(), Mockito.eq("admin"), Mockito.isNull())).thenReturn(null);
            DdevAddProjectAction.createProject(getProject(), this.tempDir.toString(), "wp-site", "wordpress", wordpress);
            Mockito.verifyNoInteractions(this.runner);
        }
    }

    @SuppressWarnings("unchecked")
    private ArgumentCaptor<Consumer<Object>> mockPopupFactory() {
        final JBPopupFactory popupFactory = Mockito.mock(JBPopupFactory.class);
        final IPopupChooserBuilder<Object> builder = Mockito.mock(IPopupChooserBuilder.class);
        final JBPopup popup = Mockito.mock(JBPopup.class);
        Mockito.when(popupFactory.createPopupChooserBuilder(Mockito.anyList())).thenReturn((IPopupChooserBuilder) builder);
        Mockito.when(builder.setTitle(Mockito.anyString())).thenReturn(builder);
        Mockito.when(builder.setRenderer(Mockito.any())).thenReturn(builder);
        Mockito.when(builder.setNamerForFiltering(Mockito.any())).thenReturn(builder);
        Mockito.when(builder.setFilterAlwaysVisible(Mockito.anyBoolean())).thenReturn(builder);
        final ArgumentCaptor<Consumer<Object>> callbackCaptor = ArgumentCaptor.forClass(Consumer.class);
        Mockito.when(builder.setItemChosenCallback(callbackCaptor.capture())).thenReturn(builder);
        Mockito.when(builder.createPopup()).thenReturn(popup);
        ServiceContainerUtil.replaceService(ApplicationManager.getApplication(), JBPopupFactory.class, popupFactory, getTestRootDisposable());
        return callbackCaptor;
    }

    private void dispatchEvents() {
        ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);
    }

    @Test
    void composerRejectsRootFilesBeforeConfigWhileOtherRecipesCanMergeThem() throws Exception {
        final String root = this.tempDir.toString();
        final CmsInstallationRecipe laravel = CmsInstallationRecipe.byId("laravel");
        for (String name : List.of(".gitignore", ".DS_Store", "Thumbs.db", ".idea")) {
            final Path file = Files.writeString(this.tempDir.resolve(name), "build/\n");
            assertThat(DdevAddProjectAction.isEmptyDirectory(root, laravel)).as(name).isFalse();
            Files.delete(file);
        }
        Files.writeString(this.tempDir.resolve(".gitignore"), "build/\n");
        assertThat(DdevAddProjectAction.isEmptyDirectory(root, CmsInstallationRecipe.byId("astro"))).isTrue();
        TestDialogManager.setTestDialog(TestDialog.NO);
        DdevAddProjectAction.createProject(getProject(), root, "demo", "laravel", laravel);
        Mockito.verifyNoInteractions(this.runner);
        TestDialogManager.setTestDialog(TestDialog.YES);
        DdevAddProjectAction.createProject(getProject(), root, "demo", "laravel", laravel);
        Mockito.verify(this.runner).createProject(Mockito.eq(getProject()), Mockito.eq(root),
                Mockito.any(Runnable.class), Mockito.eq("--project-name=demo"), Mockito.eq("--project-type=laravel"));
    }

    @Test
    void requiresAnExactConfigBeforeScaffolding() throws Exception {
        final Path selected = this.tempDir.toRealPath();
        assertThat(DdevAddProjectAction.ownsConfig(selected, this.tempDir.toString())).isFalse();
        Files.createDirectory(selected.resolve(".ddev"));
        Files.writeString(selected.resolve(".ddev/config.yaml"), "name: example");
        assertThat(DdevAddProjectAction.ownsConfig(selected, this.tempDir.toString())).isTrue();
        assertThat(DdevAddProjectAction.isValidProjectName("hello.world")).isTrue();
        assertThat(DdevAddProjectAction.isValidProjectName("hello-.world")).isFalse();
        assertThat(DdevAddProjectAction.isValidProjectName("hello.-world")).isFalse();
        assertThat(DdevAddProjectAction.isValidProjectName("hello..world")).isFalse();
    }

    @Test
    void configCreatedDuringThePromptRequiresFreshConfirmation() throws Exception {
        Files.writeString(this.tempDir.resolve("existing.txt"), "source");
        final Path config = Files.createDirectory(this.tempDir.resolve(".ddev")).resolve("config.yaml");
        TestDialogManager.setTestDialog(message -> {
            try {
                if (Files.notExists(config)) {
                    Files.writeString(config, "name: existing\n");
                }
            } catch (java.io.IOException exception) {
                throw new java.io.UncheckedIOException(exception);
            }
            return 0;
        });
        DdevAddProjectAction.createProject(getProject(), this.tempDir.toString(), "demo", "laravel",
                CmsInstallationRecipe.byId("laravel"));
        Mockito.verifyNoInteractions(this.runner);
    }
}
