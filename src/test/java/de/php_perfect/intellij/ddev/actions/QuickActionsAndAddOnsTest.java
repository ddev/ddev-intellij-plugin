package de.php_perfect.intellij.ddev.actions;

import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.impl.SimpleDataContext;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.ui.TestDialog;
import com.intellij.openapi.ui.TestDialogManager;
import com.intellij.openapi.ui.TestInputDialog;
import com.intellij.openapi.ui.popup.IPopupChooserBuilder;
import com.intellij.openapi.ui.popup.JBPopup;
import com.intellij.openapi.ui.popup.JBPopupFactory;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.ServiceContainerUtil;
import com.intellij.testFramework.TestActionEvent;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.util.Consumer;
import de.php_perfect.intellij.ddev.cmd.AddOn;
import de.php_perfect.intellij.ddev.cmd.CommandFailedException;
import de.php_perfect.intellij.ddev.cmd.Ddev;
import de.php_perfect.intellij.ddev.cmd.DdevConfigOptions;
import de.php_perfect.intellij.ddev.cmd.DdevConfigOptionsLoader;
import de.php_perfect.intellij.ddev.cmd.DdevProject;
import de.php_perfect.intellij.ddev.cmd.DdevRunner;
import de.php_perfect.intellij.ddev.cmd.Description;
import de.php_perfect.intellij.ddev.cmd.InstalledAddOn;
import de.php_perfect.intellij.ddev.notification.DdevNotifier;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Objects;

import static org.assertj.core.api.Assertions.assertThat;

final class QuickActionsAndAddOnsTest extends BasePlatformTestCase {
    private DdevRunner runner;
    private Ddev ddev;
    private DdevNotifier notifier;
    private DdevConfigOptionsLoader optionsLoader;

    @Override
    @BeforeEach
    protected void setUp() throws Exception {
        super.setUp();
        this.runner = Mockito.mock(DdevRunner.class);
        this.ddev = Mockito.mock(Ddev.class);
        this.notifier = Mockito.mock(DdevNotifier.class);
        this.optionsLoader = Mockito.mock(DdevConfigOptionsLoader.class);
        ServiceContainerUtil.replaceService(ApplicationManager.getApplication(), DdevRunner.class, this.runner, getTestRootDisposable());
        ServiceContainerUtil.replaceService(ApplicationManager.getApplication(), Ddev.class, this.ddev, getTestRootDisposable());
        ServiceContainerUtil.replaceService(ApplicationManager.getApplication(), DdevConfigOptionsLoader.class, this.optionsLoader, getTestRootDisposable());
        ServiceContainerUtil.replaceService(getProject(), DdevNotifier.class, this.notifier, getTestRootDisposable());
        Mockito.when(this.optionsLoader.load(Mockito.eq(getProject()), Mockito.any(ProgressIndicator.class))).thenReturn(
                new DdevConfigOptions(List.of("php"), List.of("8.3", "8.2"), List.of("22", "20"), List.of("nginx-fpm", "apache-fpm"), List.of("mariadb:10.11")));
    }

    @Override
    @AfterEach
    protected void tearDown() throws Exception {
        try {
            TestDialogManager.setTestDialog(TestDialog.DEFAULT);
            TestDialogManager.setTestInputDialog(TestInputDialog.DEFAULT);
        } finally {
            super.tearDown();
        }
    }

    @Test
    void xdebugAndMutagenAndDeleteImagesActions() {
        DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.RUNNING);

        final DdevEnableXdebugAction enable = new DdevEnableXdebugAction();
        assertThat(enable.isActive(getProject())).isTrue();
        enable.actionPerformed(event(enable));
        Mockito.verify(this.runner).enableXdebug(getProject());

        final DdevDisableXdebugAction disable = new DdevDisableXdebugAction();
        assertThat(disable.isActive(getProject())).isTrue();
        disable.actionPerformed(event(disable));
        Mockito.verify(this.runner).disableXdebug(getProject());

        final DdevMutagenResetAction mutagen = new DdevMutagenResetAction();
        assertThat(mutagen.isActive(getProject())).isTrue();
        mutagen.actionPerformed(event(mutagen));
        Mockito.verify(this.runner).mutagenReset(getProject());

        final DdevDeleteImagesAction deleteImages = new DdevDeleteImagesAction();
        assertThat(deleteImages.isActive(getProject())).isTrue();
        TestDialogManager.setTestDialog(TestDialog.NO);
        deleteImages.actionPerformed(event(deleteImages));
        Mockito.verify(this.runner, Mockito.never()).deleteImages(getProject());

        TestDialogManager.setTestDialog(TestDialog.YES);
        deleteImages.actionPerformed(event(deleteImages));
        Mockito.verify(this.runner).deleteImages(getProject());
    }

    @Test
    @SuppressWarnings("unchecked")
    void configChangeActionsInvokeRunnerWithChosenValues() {
        DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.STOPPED);
        final ArgumentCaptor<Consumer<String>> callbackCaptor = mockPopupFactory();

        final DdevChangePhpVersionAction phpAction = new DdevChangePhpVersionAction();
        assertThat(phpAction.isActive(getProject())).isTrue();
        phpAction.actionPerformed(event(phpAction));
        dispatchEvents();
        callbackCaptor.getValue().consume("8.3");
        Mockito.verify(this.runner).updateConfig(getProject(), "--php-version=8.3");

        final DdevChangeWebserverTypeAction webserverAction = new DdevChangeWebserverTypeAction();
        assertThat(webserverAction.isActive(getProject())).isTrue();
        webserverAction.actionPerformed(event(webserverAction));
        dispatchEvents();
        callbackCaptor.getValue().consume("apache-fpm");
        Mockito.verify(this.runner).updateConfig(getProject(), "--webserver-type=apache-fpm");

        final DdevChangeNodejsVersionAction nodeAction = new DdevChangeNodejsVersionAction();
        assertThat(nodeAction.isActive(getProject())).isTrue();
        nodeAction.actionPerformed(event(nodeAction));
        dispatchEvents();
        callbackCaptor.getValue().consume("22");
        Mockito.verify(this.runner).updateConfig(getProject(), "--nodejs-version=22");

        TestDialogManager.setTestInputDialog(message -> "20.11");
        ApplicationManager.getApplication().invokeAndWait(() -> callbackCaptor.getValue().consume("Custom version..."));
        Mockito.verify(this.runner).updateConfig(getProject(), "--nodejs-version=20.11");

        final DdevChangeDatabaseVersionAction dbAction = new DdevChangeDatabaseVersionAction();
        assertThat(dbAction.isActive(getProject())).isTrue();
        dbAction.actionPerformed(event(dbAction));
        dispatchEvents();
        TestDialogManager.setTestDialog(TestDialog.NO);
        callbackCaptor.getValue().consume("mariadb:10.11");
        Mockito.verify(this.runner, Mockito.never()).updateConfig(getProject(), "--database=mariadb:10.11");
        TestDialogManager.setTestDialog(TestDialog.YES);
        callbackCaptor.getValue().consume("mariadb:10.11");
        Mockito.verify(this.runner).updateConfig(getProject(), "--database=mariadb:10.11");
    }

    @Test
    void renameProjectActionPromptsAndInvokesRunner() {
        final var stub = DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.RUNNING);
        Mockito.when(stub.getState().getDescription()).thenReturn(Description.builder().name("old-site").build());

        final DdevRenameProjectAction action = new DdevRenameProjectAction();
        assertThat(action.isActive(getProject())).isTrue();

        TestDialogManager.setTestInputDialog(message -> "new-site");
        ApplicationManager.getApplication().invokeAndWait(() -> action.actionPerformed(event(action)));
        Mockito.verify(this.runner).renameProject(getProject(), null, "old-site", "new-site", null);

        TestDialogManager.setTestInputDialog(message -> "old-site");
        ApplicationManager.getApplication().invokeAndWait(() -> action.actionPerformed(event(action)));
        Mockito.verifyNoMoreInteractions(this.runner);
    }

    @Test
    void editPhpAndWebserverConfigActionsOpenFilesOrShowInfo() throws Exception {
        DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.RUNNING);
        final Path basePath = Path.of(Objects.requireNonNull(getProject().getBasePath()));

        final DdevEditWebserverConfigAction webserverAction = new DdevEditWebserverConfigAction();
        assertThat(webserverAction.isActive(getProject())).isTrue();
        TestDialogManager.setTestDialog(TestDialog.OK);
        webserverAction.actionPerformed(event(webserverAction));

        final Path nginxConf = basePath.resolve(".ddev/nginx_full/nginx-site.conf");
        Files.createDirectories(nginxConf.getParent());
        Files.writeString(nginxConf, "server {}\n");
        try {
            webserverAction.actionPerformed(event(webserverAction));
            Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> {
                dispatchEvents();
                return java.util.Arrays.stream(FileEditorManager.getInstance(getProject()).getOpenFiles())
                        .anyMatch(file -> file.getName().equals("nginx-site.conf"));
            });
        } finally {
            Files.deleteIfExists(nginxConf);
        }

        final DdevEditPhpConfigAction phpAction = new DdevEditPhpConfigAction();
        assertThat(phpAction.isActive(getProject())).isTrue();
        phpAction.actionPerformed(event(phpAction));
        final Path phpIni = basePath.resolve(".ddev/php/custom-php.ini");
        Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> Files.exists(phpIni));
        assertThat(phpIni).exists();
        dispatchEvents();
        Files.deleteIfExists(phpIni);
    }

    @Test
    @SuppressWarnings("unchecked")
    void addOnChooserLoadsFiltersRemovesAndNotifiesOnFailure() throws Exception {
        DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.RUNNING);
        final InstalledAddOn installed = new InstalledAddOn("redis", "ddev/ddev-redis", "1.0.0");
        final AddOn redisAddOn = new AddOn("ddev/ddev-redis", "Redis", "official", "1.0.0");
        final AddOn solrAddOn = new AddOn("ddev/ddev-solr", "Solr", "official", "1.0.0");

        Mockito.when(this.ddev.listInstalledAddOns("ddev", getProject(), null)).thenReturn(List.of(installed));
        Mockito.when(this.ddev.listAddOns("ddev", getProject())).thenReturn(List.of(redisAddOn, solrAddOn));

        assertThat(AddOnChooser.loadAvailableAddOns(getProject(), "ddev", null)).containsExactly(solrAddOn);
        assertThat(AddOnChooser.loadInstalledAddOns(getProject(), "ddev", null)).containsExactly(installed);

        final DdevInstallAddOnAction installAction = new DdevInstallAddOnAction();
        assertThat(installAction.isActive(getProject())).isTrue();
        ApplicationManager.getApplication().invokeAndWait(() -> {
            installAction.actionPerformed(event(installAction));
            PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
        });

        // Empty available list returns early cleanly
        Mockito.when(this.ddev.listAddOns("ddev", getProject())).thenReturn(List.of(redisAddOn));
        ApplicationManager.getApplication().invokeAndWait(() -> {
            installAction.actionPerformed(event(installAction));
            PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
        });

        final ArgumentCaptor<Consumer<InstalledAddOn>> callbackCaptor = mockPopupFactory();
        final DdevRemoveAddOnAction removeAction = new DdevRemoveAddOnAction();
        assertThat(removeAction.isActive(getProject())).isTrue();
        removeAction.actionPerformed(event(removeAction));
        dispatchEvents();
        TestDialogManager.setTestDialog(TestDialog.NO);
        callbackCaptor.getValue().consume(installed);
        Mockito.verify(this.runner, Mockito.never()).removeAddOn(getProject(), null, "redis", null);

        TestDialogManager.setTestDialog(TestDialog.YES);
        callbackCaptor.getValue().consume(installed);
        Mockito.verify(this.runner).removeAddOn(getProject(), null, "redis", null);

        // Install requires confirmation and distinguishes community add-ons
        final AddOn communityAddOn = new AddOn("someone/ddev-custom", "Custom", "contrib", "1.0.0");
        assertThat(AddOnChooser.isCommunityAddOn(solrAddOn)).isFalse();
        assertThat(AddOnChooser.isCommunityAddOn(communityAddOn)).isTrue();

        final java.util.concurrent.atomic.AtomicReference<String> prompt = new java.util.concurrent.atomic.AtomicReference<>();
        TestDialogManager.setTestDialog(message -> {
            prompt.set(message);
            return com.intellij.openapi.ui.Messages.NO;
        });
        AddOnChooser.confirmAndInstall(getProject(), null, communityAddOn, null);
        assertThat(prompt.get()).contains("community", "someone/ddev-custom");
        Mockito.verify(this.runner, Mockito.never()).installAddOn(Mockito.any(), Mockito.any(), Mockito.any(), Mockito.any());

        TestDialogManager.setTestDialog(TestDialog.YES);
        AddOnChooser.confirmAndInstall(getProject(), null, solrAddOn, null);
        Mockito.verify(this.runner).installAddOn(getProject(), null, "ddev/ddev-solr", null);

        Mockito.when(this.ddev.listInstalledAddOns("ddev", getProject(), "/broken"))
                .thenThrow(new CommandFailedException("boom"));
        assertThat(AddOnChooser.loadAvailableAddOns(getProject(), "ddev", "/broken")).isNull();
        assertThat(AddOnChooser.loadInstalledAddOns(getProject(), "ddev", "/broken")).isNull();
        Mockito.verify(this.notifier, Mockito.times(2)).notifyAddOnListFailed();
    }

    @Test
    @SuppressWarnings("unchecked")
    void openProjectActionsUpdateAndPopulatePopup() throws Exception {
        DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.RUNNING);
        final DdevProject projA = DdevProject.builder().name("alpha").appRoot("/tmp/alpha").shortRoot("~/alpha")
                .status(Description.Status.RUNNING).statusDesc("running").type("php")
                .primaryUrl("https://alpha.ddev.site").docroot("").build();
        final DdevProject projB = DdevProject.builder().name("beta").appRoot("/tmp/beta").shortRoot("~/beta")
                .status(Description.Status.STOPPED).statusDesc("stopped").type("php")
                .primaryUrl("https://beta.ddev.site").docroot("").build();
        Mockito.when(this.ddev.listProjects(Mockito.anyString(), Mockito.eq(getProject())))
                .thenReturn(List.of(projB, projA));

        mockPopupFactory();

        final DdevOpenProjectAction current = new DdevOpenProjectAction.InCurrentWindow();
        final DdevOpenProjectAction inNew = new DdevOpenProjectAction.InNewWindow();
        assertThat(current.getActionUpdateThread()).isEqualTo(ActionUpdateThread.BGT);
        assertThat(current.inNewWindow()).isFalse();
        assertThat(inNew.inNewWindow()).isTrue();

        final AnActionEvent updateEvent = event(current);
        current.update(updateEvent);
        assertThat(updateEvent.getPresentation().isEnabled()).isTrue();

        current.actionPerformed(event(current));
        inNew.actionPerformed(event(inNew));
        dispatchEvents();

        // Handles listProjects failure cleanly
        Mockito.when(this.ddev.listProjects(Mockito.anyString(), Mockito.eq(getProject())))
                .thenThrow(new CommandFailedException("failed"));
        current.actionPerformed(event(current));
        dispatchEvents();
    }

    @SuppressWarnings("unchecked")
    private <T> ArgumentCaptor<Consumer<T>> mockPopupFactory() {
        final JBPopupFactory popupFactory = Mockito.mock(JBPopupFactory.class);
        final IPopupChooserBuilder<T> builder = Mockito.mock(IPopupChooserBuilder.class);
        final JBPopup popup = Mockito.mock(JBPopup.class);
        Mockito.when(popupFactory.createPopupChooserBuilder(Mockito.anyList())).thenReturn((IPopupChooserBuilder) builder);
        Mockito.when(builder.setTitle(Mockito.anyString())).thenReturn(builder);
        Mockito.when(builder.setRenderer(Mockito.any())).thenReturn(builder);
        Mockito.when(builder.setNamerForFiltering(Mockito.any())).thenReturn(builder);
        Mockito.when(builder.setFilterAlwaysVisible(Mockito.anyBoolean())).thenReturn(builder);
        final ArgumentCaptor<Consumer<T>> callbackCaptor = ArgumentCaptor.forClass(Consumer.class);
        Mockito.when(builder.setItemChosenCallback(callbackCaptor.capture())).thenReturn(builder);
        Mockito.when(builder.createPopup()).thenReturn(popup);
        ServiceContainerUtil.replaceService(ApplicationManager.getApplication(), JBPopupFactory.class, popupFactory, getTestRootDisposable());
        return callbackCaptor;
    }

    private void dispatchEvents() {
        ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);
    }

    private AnActionEvent event(AnAction action) {
        return TestActionEvent.createTestEvent(action, SimpleDataContext.getProjectContext(getProject()));
    }
}
