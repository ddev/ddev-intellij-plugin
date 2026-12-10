package de.php_perfect.intellij.ddev.settings;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

final class DdevSettingsStateTest {
    @Test
    void defaultsEnableAllFeaturesWithoutBinary() {
        final DdevSettingsState state = new DdevSettingsState();

        Assertions.assertEquals("", state.getDdevBinary());
        Assertions.assertEquals("", state.getLegacyDdevBinary());
        Assertions.assertTrue(state.checkForUpdates);
        Assertions.assertTrue(state.watchDdev);
        Assertions.assertTrue(state.autoConfigureDataSource);
        Assertions.assertTrue(state.autoConfigurePhpInterpreter);
        Assertions.assertTrue(state.autoConfigureNodeJsInterpreter);
    }

    @Test
    void stateIsTheSettingsObjectItself() {
        final DdevSettingsState state = new DdevSettingsState();

        Assertions.assertSame(state, state.getState());
    }

    @Test
    void loadStateCapturesLegacyBinaryWithoutPersistingItBack() {
        final DdevSettingsState stored = new DdevSettingsState();
        stored.setDdevBinary("/usr/bin/ddev");
        stored.checkForUpdates = false;
        stored.watchDdev = false;
        stored.autoConfigureDataSource = false;
        stored.autoConfigurePhpInterpreter = false;
        stored.autoConfigureNodeJsInterpreter = false;

        final DdevSettingsState state = new DdevSettingsState();
        state.loadState(stored);

        Assertions.assertEquals("", state.getDdevBinary());
        Assertions.assertEquals("/usr/bin/ddev", state.getLegacyDdevBinary());
        Assertions.assertFalse(state.checkForUpdates);
        Assertions.assertFalse(state.watchDdev);
        Assertions.assertFalse(state.autoConfigureDataSource);
        Assertions.assertFalse(state.autoConfigurePhpInterpreter);
        Assertions.assertFalse(state.autoConfigureNodeJsInterpreter);
    }

    @Test
    void workspaceSettingsStoresBinaryLocally() {
        final DdevWorkspaceSettings stored = new DdevWorkspaceSettings();
        stored.ddevBinary = "/custom/bin/ddev";
        stored.legacyBinaryMigrated = true;

        final DdevWorkspaceSettings loaded = new DdevWorkspaceSettings();
        loaded.loadState(stored);

        Assertions.assertSame(loaded, loaded.getState());
        Assertions.assertEquals("/custom/bin/ddev", loaded.ddevBinary);
        Assertions.assertTrue(loaded.legacyBinaryMigrated);

        final DdevWorkspaceSettings withNull = new DdevWorkspaceSettings();
        withNull.ddevBinary = null;
        loaded.loadState(withNull);
        Assertions.assertEquals("", loaded.ddevBinary);

        final DdevSettingsState state = new DdevSettingsState();
        state.setDdevBinary(null);
        Assertions.assertEquals("", state.getDdevBinary());
        Assertions.assertEquals("", state.getLegacyDdevBinary());
    }
}
