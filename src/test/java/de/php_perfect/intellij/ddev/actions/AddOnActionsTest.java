package de.php_perfect.intellij.ddev.actions;

import com.intellij.ide.browsers.BrowserLauncher;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.impl.SimpleDataContext;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.ui.Messages;
import com.intellij.openapi.ui.TestDialog;
import com.intellij.openapi.ui.TestDialogManager;
import com.intellij.openapi.ui.popup.IPopupChooserBuilder;
import com.intellij.openapi.ui.popup.JBPopup;
import com.intellij.openapi.ui.popup.JBPopupFactory;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.ServiceContainerUtil;
import com.intellij.testFramework.TestActionEvent;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.util.Consumer;
import com.intellij.util.Function;
import de.php_perfect.intellij.ddev.cmd.AddOn;
import de.php_perfect.intellij.ddev.cmd.CommandFailedException;
import de.php_perfect.intellij.ddev.cmd.Ddev;
import de.php_perfect.intellij.ddev.cmd.DdevRunner;
import de.php_perfect.intellij.ddev.cmd.InstalledAddOn;
import de.php_perfect.intellij.ddev.notification.DdevNotifier;
import de.php_perfect.intellij.ddev.state.DdevStateManager;
import de.php_perfect.intellij.ddev.state.State;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import javax.swing.*;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

final class AddOnActionsTest extends BasePlatformTestCase {
    private Ddev ddev;
    private DdevRunner runner;
    private DdevNotifier notifier;
    private TestDialog previousDialog;

    @Override
    @BeforeEach
    protected void setUp() throws Exception {
        super.setUp();
        this.ddev = Mockito.mock(Ddev.class);
        this.runner = Mockito.mock(DdevRunner.class);
        this.notifier = Mockito.mock(DdevNotifier.class);
        ServiceContainerUtil.replaceService(ApplicationManager.getApplication(), Ddev.class, this.ddev, getTestRootDisposable());
        ServiceContainerUtil.replaceService(ApplicationManager.getApplication(), DdevRunner.class, this.runner, getTestRootDisposable());
        ServiceContainerUtil.replaceService(getProject(), DdevNotifier.class, this.notifier, getTestRootDisposable());
        this.previousDialog = TestDialogManager.setTestDialog(TestDialog.OK);
    }

    @Override
    @AfterEach
    protected void tearDown() throws Exception {
        try {
            TestDialogManager.setTestDialog(this.previousDialog);
        } finally {
            super.tearDown();
        }
    }

    @Test
    void actionsRequireAvailableAndConfiguredProject() {
        this.installState(true, true);
        Assertions.assertTrue(this.isEnabled(new DdevInstallAddOnAction()));
        Assertions.assertTrue(this.isEnabled(new DdevRemoveAddOnAction()));

        this.installState(true, false);
        Assertions.assertFalse(this.isEnabled(new DdevInstallAddOnAction()));
        Assertions.assertFalse(this.isEnabled(new DdevRemoveAddOnAction()));

        this.installState(false, true);
        Assertions.assertFalse(this.isEnabled(new DdevInstallAddOnAction()));
        Assertions.assertFalse(this.isEnabled(new DdevRemoveAddOnAction()));
    }

    @Test
    void loadAvailableAddOnsFiltersInstalledAndReportsFailure() throws CommandFailedException {
        Mockito.when(this.ddev.listInstalledAddOns("ddev", getProject()))
                .thenReturn(List.of(new InstalledAddOn("redis", "ddev/ddev-redis", "v2.1.0")));
        Mockito.when(this.ddev.listAddOns("ddev", getProject()))
                .thenReturn(List.of(
                        new AddOn("ddev/ddev-redis", "Redis", "official", "v2.1.0"),
                        new AddOn("2ndkauboy/ddev-elasticvue", "Elasticvue", "contrib", "1.1.0")
                ));

        final List<AddOn> available = AddOnChooser.loadAvailableAddOns(getProject(), "ddev");
        Assertions.assertNotNull(available);
        Assertions.assertEquals(1, available.size());
        Assertions.assertEquals("2ndkauboy/ddev-elasticvue", available.get(0).title());
        Assertions.assertTrue(AddOnChooser.isCommunityAddOn(available.get(0)));
        Assertions.assertFalse(AddOnChooser.isCommunityAddOn(new AddOn("ddev/ddev-redis", "Redis", "official", "v2.1.0")));
        Assertions.assertTrue(AddOnChooser.isCommunityAddOn(new AddOn("thirdparty/custom", "Custom", null, null)));
        Assertions.assertFalse(AddOnChooser.isCommunityAddOn(new AddOn("ddev/ddev-solr", "Solr", " ", null)));
        Assertions.assertEquals(1, AddOnChooser.loadInstalledAddOns(getProject(), "ddev").size());

        Mockito.when(this.ddev.listInstalledAddOns("ddev", getProject()))
                .thenThrow(new CommandFailedException("failed", "registry unreachable"));
        Assertions.assertNull(AddOnChooser.loadAvailableAddOns(getProject(), "ddev"));
        Assertions.assertNull(AddOnChooser.loadInstalledAddOns(getProject(), "ddev"));
        Mockito.verify(this.notifier, Mockito.times(2)).notifyDdevCommandFailed("add-on list", "registry unreachable");
    }

    @Test
    void confirmInstallAndRemoveRespectDialogAnswer() {
        final AddOn addOn = new AddOn("ddev/ddev-redis", "Redis", "official", "v2.1.0");
        final AddOn community = new AddOn("someone/ddev-custom", "Custom", "contrib", "1.0.0");
        final InstalledAddOn installed = new InstalledAddOn("redis", "ddev/ddev-redis", "v2.1.0");

        final AtomicReference<String> lastPrompt = new AtomicReference<>();
        TestDialogManager.setTestDialog(message -> {
            lastPrompt.set(message);
            return Messages.NO;
        });
        AddOnChooser.confirmAndInstall(getProject(), addOn);
        AddOnChooser.confirmAndInstall(getProject(), community);
        Assertions.assertTrue(lastPrompt.get().contains("community"));
        AddOnChooser.confirmAndRemove(getProject(), installed);
        AddOnChooser.confirmAndInstall(getProject(), new AddOn(null, null, null, null));
        AddOnChooser.confirmAndRemove(getProject(), new InstalledAddOn(null, null, null));
        Mockito.verifyNoInteractions(this.runner);

        TestDialogManager.setTestDialog(message -> Messages.YES);
        AddOnChooser.confirmAndInstall(getProject(), addOn);
        AddOnChooser.confirmAndRemove(getProject(), installed);
        Mockito.verify(this.runner).installAddOn(getProject(), "ddev/ddev-redis");
        Mockito.verify(this.runner).removeAddOn(getProject(), "redis");
    }

    @Test
    @SuppressWarnings("unchecked")
    void installAndRemoveActionsRunThroughChoosersAndEmptyStates() throws CommandFailedException {
        this.installState(true, true);
        final AddOn official = new AddOn("ddev/ddev-redis", "Redis service", "official", "v2.1.0");
        final AddOn contrib = new AddOn("someone/ddev-custom", null, "contrib", "1.0.0");
        final InstalledAddOn installedWithVersion = new InstalledAddOn("redis", "ddev/ddev-redis", "v2.1.0");
        final InstalledAddOn installedNoVersion = new InstalledAddOn("custom", "someone/ddev-custom", "");

        final BrowserLauncher browserLauncher = Mockito.mock(BrowserLauncher.class);
        ServiceContainerUtil.replaceService(ApplicationManager.getApplication(), BrowserLauncher.class, browserLauncher, getTestRootDisposable());
        AddOnChooser.openRepository(null);
        AddOnChooser.openRepository(new AddOn(null, null, null, null));
        AddOnChooser.openRepository(official);
        Mockito.verify(browserLauncher).browse(Mockito.eq("https://github.com/ddev/ddev-redis"), Mockito.any(), Mockito.any());

        // Install action with available add-ons builds the install popup (blank titles are filtered out).
        Mockito.when(this.ddev.listInstalledAddOns("ddev", getProject())).thenReturn(List.of());
        Mockito.when(this.ddev.listAddOns("ddev", getProject())).thenReturn(List.of(official, contrib, new AddOn(" ", null, null, null)));
        final DdevInstallAddOnAction installAction = new DdevInstallAddOnAction();
        ApplicationManager.getApplication().invokeAndWait(() -> {
            installAction.actionPerformed(TestActionEvent.createTestEvent(installAction, SimpleDataContext.getProjectContext(getProject())));
            PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
        });

        // Install action when all add-ons are already installed shows info dialog.
        final AtomicReference<String> infoMessage = new AtomicReference<>();
        TestDialogManager.setTestDialog(message -> {
            infoMessage.set(message);
            return Messages.OK;
        });
        Mockito.when(this.ddev.listAddOns("ddev", getProject())).thenReturn(List.of());
        ApplicationManager.getApplication().invokeAndWait(() -> {
            installAction.actionPerformed(TestActionEvent.createTestEvent(installAction, SimpleDataContext.getProjectContext(getProject())));
            PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
        });
        Assertions.assertTrue(infoMessage.get().contains("already installed"));

        // Remove action when no add-ons are installed shows info dialog.
        final DdevRemoveAddOnAction removeAction = new DdevRemoveAddOnAction();
        ApplicationManager.getApplication().invokeAndWait(() -> {
            removeAction.actionPerformed(TestActionEvent.createTestEvent(removeAction, SimpleDataContext.getProjectContext(getProject())));
            PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
        });
        Assertions.assertTrue(infoMessage.get().contains("No DDEV add-ons"));

        // Remove action with installed add-ons builds chooser, renders items, and invokes confirmation.
        final JBPopupFactory popupFactory = Mockito.mock(JBPopupFactory.class);
        final IPopupChooserBuilder<InstalledAddOn> builder = Mockito.mock(IPopupChooserBuilder.class);
        final JBPopup popup = Mockito.mock(JBPopup.class);
        final ArgumentCaptor<ListCellRenderer<? super InstalledAddOn>> rendererCaptor = ArgumentCaptor.forClass(ListCellRenderer.class);
        final ArgumentCaptor<Function<InstalledAddOn, String>> namerCaptor = ArgumentCaptor.forClass(Function.class);
        final ArgumentCaptor<Consumer<InstalledAddOn>> callbackCaptor = ArgumentCaptor.forClass(Consumer.class);

        Mockito.when(popupFactory.createPopupChooserBuilder(Mockito.anyList())).thenReturn((IPopupChooserBuilder) builder);
        Mockito.when(builder.setTitle(Mockito.anyString())).thenReturn(builder);
        Mockito.when(builder.setRenderer(rendererCaptor.capture())).thenReturn(builder);
        Mockito.when(builder.setNamerForFiltering(namerCaptor.capture())).thenReturn(builder);
        Mockito.when(builder.setFilterAlwaysVisible(Mockito.anyBoolean())).thenReturn(builder);
        Mockito.when(builder.setItemChosenCallback(callbackCaptor.capture())).thenReturn(builder);
        Mockito.when(builder.createPopup()).thenReturn(popup);
        ServiceContainerUtil.replaceService(ApplicationManager.getApplication(), JBPopupFactory.class, popupFactory, getTestRootDisposable());

        Mockito.when(this.ddev.listInstalledAddOns("ddev", getProject()))
                .thenReturn(List.of(installedWithVersion, installedNoVersion));
        ApplicationManager.getApplication().invokeAndWait(() -> {
            removeAction.actionPerformed(TestActionEvent.createTestEvent(removeAction, SimpleDataContext.getProjectContext(getProject())));
            PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
        });

        final JList<InstalledAddOn> dummyList = new JList<>();
        rendererCaptor.getValue().getListCellRendererComponent(dummyList, installedWithVersion, 0, false, false);
        rendererCaptor.getValue().getListCellRendererComponent(dummyList, installedNoVersion, 1, false, false);
        Assertions.assertTrue(namerCaptor.getValue().fun(installedWithVersion).contains("ddev/ddev-redis"));

        TestDialogManager.setTestDialog(message -> Messages.YES);
        callbackCaptor.getValue().consume(installedWithVersion);
        Mockito.verify(this.runner).removeAddOn(getProject(), "redis");

        // Failure during background load notifies cleanly without opening popups.
        Mockito.when(this.ddev.listInstalledAddOns("ddev", getProject()))
                .thenThrow(new CommandFailedException("failed"));
        ApplicationManager.getApplication().invokeAndWait(() -> {
            installAction.actionPerformed(TestActionEvent.createTestEvent(installAction, SimpleDataContext.getProjectContext(getProject())));
            removeAction.actionPerformed(TestActionEvent.createTestEvent(removeAction, SimpleDataContext.getProjectContext(getProject())));
            PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
        });
        Mockito.verify(this.notifier, Mockito.atLeast(2)).notifyDdevCommandFailed(Mockito.eq("add-on list"), Mockito.anyString());
    }

    private boolean isEnabled(DdevRunAction action) {
        final AnActionEvent event = TestActionEvent.createTestEvent(action, SimpleDataContext.getProjectContext(getProject()));
        action.update(event);
        return event.getPresentation().isEnabled();
    }

    private void installState(boolean available, boolean configured) {
        final State state = Mockito.mock(State.class);
        Mockito.when(state.isAvailable()).thenReturn(available);
        Mockito.when(state.isConfigured()).thenReturn(configured);
        Mockito.when(state.getDdevBinary()).thenReturn("ddev");
        final DdevStateManager manager = Mockito.mock(DdevStateManager.class);
        Mockito.when(manager.getState()).thenReturn(state);
        DdevStateStub.install(getProject(), getTestRootDisposable(), manager);
    }
}
