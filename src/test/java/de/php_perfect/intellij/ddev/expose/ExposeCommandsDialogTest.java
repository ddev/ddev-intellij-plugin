package de.php_perfect.intellij.ddev.expose;

import com.intellij.openapi.util.Disposer;
import com.intellij.testFramework.EdtTestUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.util.ui.UIUtil;
import de.php_perfect.intellij.ddev.actions.DdevStateStub;
import de.php_perfect.intellij.ddev.cmd.Description;
import de.php_perfect.intellij.ddev.settings.DdevApplicationSettings;
import de.php_perfect.intellij.ddev.settings.DdevWorkspaceSettings;
import de.php_perfect.intellij.ddev.state.State;
import de.php_perfect.intellij.ddev.version.Version;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mockito;

import javax.swing.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

final class ExposeCommandsDialogTest extends BasePlatformTestCase {
    @Override
    @BeforeEach
    protected void setUp() throws Exception {
        super.setUp();
        DdevWorkspaceSettings.getInstance(getProject()).exposedCommands = new ArrayList<>();
        DdevApplicationSettings.getInstance().exposedCommands = new ArrayList<>();
    }

    @Override
    @AfterEach
    protected void tearDown() throws Exception {
        DdevWorkspaceSettings.getInstance(getProject()).exposedCommands = new ArrayList<>();
        DdevApplicationSettings.getInstance().exposedCommands = new ArrayList<>();
        super.tearDown();
    }

    @Test
    void editsProjectAndGlobalScopesAndValidatesCustomEntries() throws Exception {
        DdevWorkspaceSettings.getInstance(getProject()).exposedCommands = new ArrayList<>(List.of("wp"));
        DdevApplicationSettings.getInstance().exposedCommands = new ArrayList<>(List.of("drush"));
        final State state = DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.RUNNING).getState();
        Mockito.when(state.getDdevBinary()).thenReturn("/usr/local/bin/ddev");
        Mockito.when(state.getDdevVersion()).thenReturn(new Version("1.24.7"));

        final Path launcherDir = Path.of(ExposedLaunchers.resolveLauncherDirectory(getProject(), null));
        LauncherWriter.clear(launcherDir);

        EdtTestUtil.runInEdtAndWait(() -> {
            final ExposeCommandsDialog dialog = new ExposeCommandsDialog(getProject());
            Disposer.register(getTestRootDisposable(), dialog.getDisposable());

            assertThat(dialog.getPreferredFocusedComponent()).isSameAs(dialog.commands);

            // Blank Enter does nothing and leaves the dialog open.
            dialog.custom.setText("   ");
            dialog.custom.postActionEvent();
            assertThat(dialog.isDisposed()).isFalse();

            // Invalid custom entry keeps text, marks the field as invalid, and clearing the field clears the error.
            dialog.custom.setText("bad command!");
            dialog.addCustom();
            assertThat(dialog.custom.getText()).isEqualTo("bad command!");
            assertThat(dialog.custom.getClientProperty("JComponent.outline")).isEqualTo("error");

            dialog.custom.setText("");
            assertThat(dialog.custom.getClientProperty("JComponent.outline")).isNull();

            // Pressing Enter in the custom field adds the valid entry without closing the dialog.
            dialog.custom.setText("/usr/bin/sqlite3");
            dialog.custom.postActionEvent();
            assertThat(dialog.custom.getText()).isEmpty();
            assertThat(dialog.isDisposed()).isFalse();

            // Switch to global scope, add a global command via the Add button, and save.
            dialog.scope.setSelectedIndex(1);
            dialog.custom.setText("phpstan");
            final JButton addButton = UIUtil.findComponentsOfType((JComponent) dialog.custom.getParent(), JButton.class).stream()
                    .filter(button -> "Add".equals(button.getText()))
                    .findFirst()
                    .orElseThrow();
            addButton.doClick();

            dialog.doOKAction();
        });

        await().atMost(5, TimeUnit.SECONDS).untilAsserted(() ->
                assertThat(launcherDir.resolve("phpstan")).exists()
        );

        assertThat(DdevWorkspaceSettings.getInstance(getProject()).exposedCommands)
                .containsExactlyInAnyOrder("wp", "/usr/bin/sqlite3");
        assertThat(DdevApplicationSettings.getInstance().exposedCommands)
                .containsExactlyInAnyOrder("drush", "phpstan");
    }

    @Test
    void savingProjectOnlyChangesPreparesCurrentProjectAndLoadsVendorBinariesAsync() throws Exception {
        final State state = DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.RUNNING).getState();
        Mockito.when(state.getDdevBinary()).thenReturn("/usr/local/bin/ddev");
        Mockito.when(state.getDdevVersion()).thenReturn(new Version("1.24.7"));

        final Path launcherDir = Path.of(ExposedLaunchers.resolveLauncherDirectory(getProject(), null));
        LauncherWriter.clear(launcherDir);

        final Path basePath = Path.of(getProject().getBasePath());
        final Path vendorBin = Files.createDirectories(basePath.resolve("vendor/bin"));
        final Path tool = Files.writeString(vendorBin.resolve("rector"), "");

        try {
            final ExposeCommandsDialog[] holder = new ExposeCommandsDialog[1];
            EdtTestUtil.runInEdtAndWait(() -> {
                final ExposeCommandsDialog dialog = new ExposeCommandsDialog(getProject());
                Disposer.register(getTestRootDisposable(), dialog.getDisposable());
                holder[0] = dialog;
                assertThat(dialog.vendorBinaries()).contains("rector");
            });

            await().atMost(5, TimeUnit.SECONDS).until(() -> {
                final boolean[] found = new boolean[1];
                EdtTestUtil.runInEdtAndWait(() -> {
                    for (int i = 0; i < holder[0].commands.getItemsCount(); i++) {
                        if ("rector".equals(holder[0].commands.getItemAt(i))) {
                            found[0] = true;
                            break;
                        }
                    }
                });
                return found[0];
            });

            EdtTestUtil.runInEdtAndWait(() -> {
                holder[0].custom.setText("rector");
                holder[0].addCustom();
                holder[0].doOKAction();
            });

            await().atMost(5, TimeUnit.SECONDS).untilAsserted(() ->
                    assertThat(launcherDir.resolve("rector")).exists()
            );
            assertThat(DdevWorkspaceSettings.getInstance(getProject()).exposedCommands).contains("rector");
        } finally {
            Files.deleteIfExists(tool);
            Files.deleteIfExists(vendorBin);
            Files.deleteIfExists(basePath.resolve("vendor"));
        }
    }

    @Test
    void discoversVendorBinariesIgnoringHiddenBatAndInvalidFiles(@TempDir Path root) throws Exception {
        final Path vendorBin = Files.createDirectories(root.resolve("vendor/bin"));
        Files.writeString(vendorBin.resolve("phpstan"), "");
        Files.writeString(vendorBin.resolve("phpunit.bat"), "");
        Files.writeString(vendorBin.resolve(".hidden"), "");
        Files.writeString(vendorBin.resolve("bash"), "");

        assertThat(ExposeCommandsDialog.vendorBinaries(root.toString())).containsExactly("phpstan");
        assertThat(ExposeCommandsDialog.vendorBinaries(null)).isEmpty();
        assertThat(ExposeCommandsDialog.vendorBinaries(root.resolve("missing").toString())).isEmpty();
    }
}
