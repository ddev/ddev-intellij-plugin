package de.php_perfect.intellij.ddev.actions;

import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.impl.SimpleDataContext;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.ui.Messages;
import com.intellij.openapi.ui.TestDialog;
import com.intellij.openapi.ui.TestDialogManager;
import com.intellij.testFramework.ServiceContainerUtil;
import com.intellij.testFramework.TestActionEvent;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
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
import org.mockito.Mockito;

import java.util.List;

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

        Mockito.when(this.ddev.listInstalledAddOns("ddev", getProject()))
                .thenThrow(new CommandFailedException("failed", "registry unreachable"));
        Assertions.assertNull(AddOnChooser.loadAvailableAddOns(getProject(), "ddev"));
        Mockito.verify(this.notifier).notifyDdevCommandFailed("add-on list", "registry unreachable");
    }

    @Test
    void confirmInstallAndRemoveRespectDialogAnswer() {
        final AddOn addOn = new AddOn("ddev/ddev-redis", "Redis", "official", "v2.1.0");
        final InstalledAddOn installed = new InstalledAddOn("redis", "ddev/ddev-redis", "v2.1.0");

        TestDialogManager.setTestDialog(message -> Messages.NO);
        AddOnChooser.confirmAndInstall(getProject(), addOn);
        AddOnChooser.confirmAndRemove(getProject(), installed);
        Mockito.verifyNoInteractions(this.runner);

        TestDialogManager.setTestDialog(message -> Messages.YES);
        AddOnChooser.confirmAndInstall(getProject(), addOn);
        AddOnChooser.confirmAndRemove(getProject(), installed);
        Mockito.verify(this.runner).installAddOn(getProject(), "ddev/ddev-redis");
        Mockito.verify(this.runner).removeAddOn(getProject(), "redis");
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
