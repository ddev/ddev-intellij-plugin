package de.php_perfect.intellij.ddev.actions;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.progress.ProgressIndicator;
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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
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
        Mockito.when(this.optionsLoader.load(Mockito.any(ProgressIndicator.class))).thenReturn(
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
    void activeOnlyWhenDdevAvailable() {
        final DdevAddProjectAction action = new DdevAddProjectAction();
        DdevStateStub.install(getProject(), getTestRootDisposable(), true, false, null);
        assertThat(action.isActive(getProject())).isTrue();

        DdevStateStub.install(getProject(), getTestRootDisposable(), false, false, null);
        assertThat(action.isActive(getProject())).isFalse();
    }

    @Test
    void detectsEmptyAndNonEmptyDirectories() throws Exception {
        assertThat(DdevAddProjectAction.isEmptyDirectory(this.tempDir.toString())).isTrue();

        Files.writeString(this.tempDir.resolve("README.md"), "hello");
        assertThat(DdevAddProjectAction.isEmptyDirectory(this.tempDir.toString())).isFalse();
        assertThat(DdevAddProjectAction.isEmptyDirectory(this.tempDir.resolve("does-not-exist").toString())).isFalse();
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
}
