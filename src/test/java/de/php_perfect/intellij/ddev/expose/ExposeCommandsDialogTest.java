package de.php_perfect.intellij.ddev.expose;

import com.intellij.openapi.util.Disposer;
import com.intellij.testFramework.EdtTestUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import de.php_perfect.intellij.ddev.settings.DdevApplicationSettings;
import de.php_perfect.intellij.ddev.settings.DdevWorkspaceSettings;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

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
    void editsProjectAndGlobalScopesAndValidatesCustomEntries() {
        DdevWorkspaceSettings.getInstance(getProject()).exposedCommands = new ArrayList<>(List.of("wp"));
        DdevApplicationSettings.getInstance().exposedCommands = new ArrayList<>(List.of("drush"));

        EdtTestUtil.runInEdtAndWait(() -> {
            final ExposeCommandsDialog dialog = new ExposeCommandsDialog(getProject());
            Disposer.register(getTestRootDisposable(), dialog.getDisposable());

            assertThat(dialog.getPreferredFocusedComponent()).isSameAs(dialog.commands);

            // Invalid custom entry keeps text and does not add to list.
            dialog.custom.setText("bad command!");
            dialog.addCustom();
            assertThat(dialog.custom.getText()).isEqualTo("bad command!");

            // Valid custom entry is added and checked in project scope.
            dialog.custom.setText("/usr/bin/sqlite3");
            dialog.addCustom();
            assertThat(dialog.custom.getText()).isEmpty();

            // Switch to global scope, add a global command, and save.
            dialog.scope.setSelectedIndex(1);
            dialog.custom.setText("phpstan");
            dialog.addCustom();

            dialog.doOKAction();
        });

        assertThat(DdevWorkspaceSettings.getInstance(getProject()).exposedCommands)
                .containsExactlyInAnyOrder("wp", "/usr/bin/sqlite3");
        assertThat(DdevApplicationSettings.getInstance().exposedCommands)
                .containsExactlyInAnyOrder("drush", "phpstan");
    }

    @Test
    void discoversVendorBinariesIgnoringHiddenAndBatFiles(@TempDir Path root) throws Exception {
        final Path vendorBin = Files.createDirectories(root.resolve("vendor/bin"));
        Files.writeString(vendorBin.resolve("phpstan"), "");
        Files.writeString(vendorBin.resolve("phpunit.bat"), "");
        Files.writeString(vendorBin.resolve(".hidden"), "");

        assertThat(ExposeCommandsDialog.vendorBinaries(root.toString())).containsExactly("phpstan");
        assertThat(ExposeCommandsDialog.vendorBinaries(null)).isEmpty();
        assertThat(ExposeCommandsDialog.vendorBinaries(root.resolve("missing").toString())).isEmpty();
    }
}
