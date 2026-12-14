package de.php_perfect.intellij.ddev.dbmanager;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.ui.TestDialog;
import com.intellij.openapi.ui.TestDialogManager;
import com.intellij.openapi.ui.popup.IPopupChooserBuilder;
import com.intellij.openapi.ui.popup.JBPopup;
import com.intellij.openapi.ui.popup.JBPopupFactory;
import com.intellij.openapi.wm.ToolWindow;
import com.intellij.openapi.wm.ToolWindowManager;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.ServiceContainerUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import de.php_perfect.intellij.ddev.actions.DdevStateStub;
import de.php_perfect.intellij.ddev.cmd.CommandFailedException;
import de.php_perfect.intellij.ddev.cmd.DatabaseInfo;
import de.php_perfect.intellij.ddev.cmd.Ddev;
import de.php_perfect.intellij.ddev.cmd.DdevRunner;
import de.php_perfect.intellij.ddev.cmd.Description;
import de.php_perfect.intellij.ddev.cmd.Service;
import de.php_perfect.intellij.ddev.notification.DdevNotifier;
import de.php_perfect.intellij.ddev.settings.DdevWorkspaceSettings;
import de.php_perfect.intellij.ddev.state.DdevStateManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

final class DatabaseOpenerTest extends BasePlatformTestCase {
    private DdevRunner runner;
    private Ddev ddev;
    private DdevNotifier notifier;
    private String originalDatabaseManager;

    @Override
    @BeforeEach
    protected void setUp() throws Exception {
        super.setUp();
        this.originalDatabaseManager = DdevWorkspaceSettings.getInstance(getProject()).databaseManager;
        this.runner = Mockito.mock(DdevRunner.class);
        this.ddev = Mockito.mock(Ddev.class);
        this.notifier = Mockito.mock(DdevNotifier.class);
        ServiceContainerUtil.replaceService(ApplicationManager.getApplication(), DdevRunner.class, this.runner, getTestRootDisposable());
        ServiceContainerUtil.replaceService(ApplicationManager.getApplication(), Ddev.class, this.ddev, getTestRootDisposable());
        ServiceContainerUtil.replaceService(getProject(), DdevNotifier.class, this.notifier, getTestRootDisposable());
        DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.RUNNING);
    }

    @Override
    @AfterEach
    protected void tearDown() throws Exception {
        try {
            TestDialogManager.setTestDialog(TestDialog.DEFAULT);
            DdevWorkspaceSettings.getInstance(getProject()).databaseManager = this.originalDatabaseManager;
        } finally {
            super.tearDown();
        }
    }

    @Test
    void openUsesConfiguredHostCommandManager() {
        DdevWorkspaceSettings.getInstance(getProject()).databaseManager = DatabaseManager.DBEAVER.name();

        DatabaseOpener.open(getProject());

        Mockito.verify(this.runner).runHostCommand(getProject(), "dbeaver");
    }

    @Test
    @SuppressWarnings("unchecked")
    void openFallsBackToFilteredChooserWhenSavedManagerIsIncompatibleWithPostgreSql() {
        final var state = DdevStateManager.getInstance(getProject()).getState();
        Mockito.when(state.getDescription()).thenReturn(Description.builder()
                .status(Description.Status.RUNNING)
                .databaseInfo(new DatabaseInfo(DatabaseInfo.Type.POSTGRESQL, "16", 5432, "db", "db", "db", "db", 54320))
                .build());
        DdevWorkspaceSettings.getInstance(getProject()).databaseManager = DatabaseManager.PHPMYADMIN.name();

        final JBPopupFactory popupFactory = Mockito.mock(JBPopupFactory.class);
        final IPopupChooserBuilder<DatabaseManager> builder = Mockito.mock(IPopupChooserBuilder.class);
        final JBPopup popup = Mockito.mock(JBPopup.class);
        final ArgumentCaptor<List<DatabaseManager>> optionsCaptor = ArgumentCaptor.forClass(List.class);
        Mockito.when(popupFactory.createPopupChooserBuilder(optionsCaptor.capture())).thenReturn((IPopupChooserBuilder) builder);
        Mockito.when(builder.setTitle(Mockito.anyString())).thenReturn(builder);
        Mockito.when(builder.setItemChosenCallback(Mockito.any())).thenReturn(builder);
        Mockito.when(builder.createPopup()).thenReturn(popup);
        ServiceContainerUtil.replaceService(ApplicationManager.getApplication(), JBPopupFactory.class, popupFactory, getTestRootDisposable());

        DatabaseOpener.open(getProject());

        Mockito.verify(popup).showCenteredInCurrentWindow(getProject());
        assertThat(optionsCaptor.getValue())
                .contains(DatabaseManager.IDE, DatabaseManager.ADMINER, DatabaseManager.DBEAVER)
                .doesNotContain(DatabaseManager.PHPMYADMIN, DatabaseManager.SEQUEL_ACE, DatabaseManager.QUERIOUS);
        Mockito.verifyNoInteractions(this.runner);
    }

    @Test
    void openToolWindowNotifiesWhenDatabasePluginIsMissing() {
        final ToolWindowManager toolWindowManager = Mockito.mock(ToolWindowManager.class);
        ServiceContainerUtil.replaceService(getProject(), ToolWindowManager.class, toolWindowManager, getTestRootDisposable());

        DatabaseOpener.openToolWindow(getProject(), DatabaseManager.IDE);

        Mockito.verify(this.notifier).notifyMissingPlugin("Database Tools and SQL", DatabaseManager.IDE.label());
    }

    @Test
    void openToolWindowActivatesExistingToolWindow() {
        final ToolWindowManager toolWindowManager = Mockito.mock(ToolWindowManager.class);
        final ToolWindow toolWindow = Mockito.mock(ToolWindow.class);
        Mockito.when(toolWindowManager.getToolWindow("Database")).thenReturn(toolWindow);
        ServiceContainerUtil.replaceService(getProject(), ToolWindowManager.class, toolWindowManager, getTestRootDisposable());

        DatabaseOpener.open(getProject(), DatabaseManager.IDE);

        Mockito.verify(toolWindow).activate(null);
    }

    @Test
    void openAddOnBrowsesPreferredUrlWhenInstalled() throws Exception {
        final Description description = Description.builder()
                .name("my-site")
                .services(Map.of("phpmyadmin", new Service("ddev-my-site-phpmyadmin", "https://my-site.ddev.site:8037", "http://my-site.ddev.site:8036")))
                .build();
        Mockito.when(this.ddev.describe(Mockito.anyString(), Mockito.eq(getProject()))).thenReturn(description);

        final List<String> opened = new ArrayList<>();
        DatabaseOpener.openAddOn(getProject(), DatabaseManager.PHPMYADMIN, true, opened::add);

        assertThat(opened).containsExactly("https://my-site.ddev.site:8037");
        Mockito.verifyNoInteractions(this.runner);
    }

    @Test
    void openAddOnOffersInstallAndRestartsAndOpensUrlWhenConfirmed() throws Exception {
        TestDialogManager.setTestDialog(TestDialog.YES);
        final Description withoutAddOn = Description.builder()
                .name("my-site")
                .services(Map.of())
                .build();
        final Description withAddOn = Description.builder()
                .name("my-site")
                .services(Map.of("adminer", new Service("ddev-my-site-adminer", "https://my-site.ddev.site:9101", "http://my-site.ddev.site:9100")))
                .build();
        Mockito.when(this.ddev.describe(Mockito.anyString(), Mockito.eq(getProject())))
                .thenReturn(withoutAddOn, withAddOn);

        final List<String> opened = new ArrayList<>();
        DatabaseOpener.openAddOn(getProject(), DatabaseManager.ADMINER, true, opened::add);
        ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);

        final ArgumentCaptor<Runnable> afterInstall = ArgumentCaptor.forClass(Runnable.class);
        Mockito.verify(this.runner).installAddOn(Mockito.eq(getProject()), Mockito.eq("ddev/ddev-adminer"), afterInstall.capture());
        afterInstall.getValue().run();

        final ArgumentCaptor<Runnable> afterRestart = ArgumentCaptor.forClass(Runnable.class);
        Mockito.verify(this.runner).restart(Mockito.eq(getProject()), afterRestart.capture());
        afterRestart.getValue().run();
        ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);

        assertThat(opened).containsExactly("https://my-site.ddev.site:9101");
    }

    @Test
    void openAddOnSkipsInstallWhenDeclined() throws Exception {
        TestDialogManager.setTestDialog(TestDialog.NO);
        final Description description = Description.builder()
                .name("my-site")
                .services(Map.of())
                .build();
        Mockito.when(this.ddev.describe(Mockito.anyString(), Mockito.eq(getProject())))
                .thenReturn(description);

        DatabaseOpener.openAddOn(getProject(), DatabaseManager.ADMINER, true, url -> {
        });
        ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);

        Mockito.verifyNoInteractions(this.runner);
    }

    @Test
    void openAddOnNotifiesWhenDescribeFailsOrUrlRemainsUnavailable() throws Exception {
        Mockito.when(this.ddev.describe(Mockito.anyString(), Mockito.eq(getProject())))
                .thenThrow(new CommandFailedException("boom"));

        final List<String> opened = new ArrayList<>();
        DatabaseOpener.openAddOn(getProject(), DatabaseManager.PHPMYADMIN, true, opened::add);

        assertThat(opened).isEmpty();
        Mockito.verifyNoInteractions(this.runner);
        Mockito.verify(this.notifier).notifyOpenDatabaseFailed(DatabaseManager.PHPMYADMIN.label());

        Mockito.reset(this.notifier);
        Mockito.when(this.ddev.describe(Mockito.anyString(), Mockito.eq(getProject())))
                .thenReturn(Description.builder().name("my-site").services(Map.of()).build());
        DatabaseOpener.openAddOn(getProject(), DatabaseManager.ADMINER, false, opened::add);

        assertThat(opened).isEmpty();
        Mockito.verify(this.notifier).notifyOpenDatabaseFailed(DatabaseManager.ADMINER.label());
    }

    @Test
    @SuppressWarnings("unchecked")
    void openFallsBackToChooserWhenUnconfiguredAndHandlesAddOnEdgeCases() throws Exception {
        DdevWorkspaceSettings.getInstance(getProject()).databaseManager = "";
        final JBPopupFactory popupFactory = Mockito.mock(JBPopupFactory.class);
        final IPopupChooserBuilder<DatabaseManager> builder = Mockito.mock(IPopupChooserBuilder.class);
        final JBPopup popup = Mockito.mock(JBPopup.class);
        Mockito.when(popupFactory.createPopupChooserBuilder(Mockito.anyList())).thenReturn((IPopupChooserBuilder) builder);
        Mockito.when(builder.setTitle(Mockito.anyString())).thenReturn(builder);
        Mockito.when(builder.setItemChosenCallback(Mockito.any())).thenReturn(builder);
        Mockito.when(builder.createPopup()).thenReturn(popup);
        ServiceContainerUtil.replaceService(ApplicationManager.getApplication(), JBPopupFactory.class, popupFactory, getTestRootDisposable());

        DatabaseOpener.open(getProject());
        Mockito.verify(popup).showCenteredInCurrentWindow(getProject());

        // Service already exists without usable URL (even with project name & offerInstall=true) -> notifies failure, does not prompt to install.
        TestDialogManager.setTestDialog(TestDialog.YES);
        Mockito.when(this.ddev.describe(Mockito.anyString(), Mockito.eq(getProject())))
                .thenReturn(Description.builder()
                        .name("my-site")
                        .services(Map.of("phpmyadmin", new Service("ddev-phpmyadmin", null, null)))
                        .build());
        DatabaseOpener.openAddOn(getProject(), DatabaseManager.PHPMYADMIN, true, url -> {
        });
        ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);
        Mockito.verify(this.notifier).notifyOpenDatabaseFailed(DatabaseManager.PHPMYADMIN.label());
        Mockito.verifyNoInteractions(this.runner);

        // Missing service and missing project name -> notifies failure instead of prompting to install.
        Mockito.reset(this.notifier);
        Mockito.when(this.ddev.describe(Mockito.anyString(), Mockito.eq(getProject())))
                .thenReturn(Description.builder().services(Map.of()).build());
        DatabaseOpener.openAddOn(getProject(), DatabaseManager.PHPMYADMIN, true, url -> {
        });
        Mockito.verify(this.notifier).notifyOpenDatabaseFailed(DatabaseManager.PHPMYADMIN.label());
        Mockito.verifyNoInteractions(this.runner);

        // Missing DDEV binary -> describe returns null and notifies failure.
        Mockito.reset(this.notifier);
        final var state = DdevStateManager.getInstance(getProject()).getState();
        Mockito.when(state.getDdevBinary()).thenReturn(null);
        DatabaseOpener.open(getProject(), DatabaseManager.ADMINER);
        ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);
        Mockito.verify(this.notifier).notifyOpenDatabaseFailed(DatabaseManager.ADMINER.label());
    }
}
