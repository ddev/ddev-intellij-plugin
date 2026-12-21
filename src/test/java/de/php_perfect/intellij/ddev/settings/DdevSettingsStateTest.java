package de.php_perfect.intellij.ddev.settings;

import com.intellij.util.xmlb.XmlSerializer;
import org.jdom.Element;
import org.jdom.output.XMLOutputter;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

final class DdevSettingsStateTest {
    @Test
    void defaultsEnableAllFeatures() {
        final DdevSettingsState state = new DdevSettingsState();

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
    void loadStateCopiesAllFields() {
        final DdevSettingsState stored = new DdevSettingsState();
        stored.checkForUpdates = false;
        stored.watchDdev = false;
        stored.autoConfigureDataSource = false;
        stored.autoConfigurePhpInterpreter = false;
        stored.autoConfigureNodeJsInterpreter = false;

        final DdevSettingsState state = new DdevSettingsState();
        state.loadState(stored);

        Assertions.assertFalse(state.checkForUpdates);
        Assertions.assertFalse(state.watchDdev);
        Assertions.assertFalse(state.autoConfigureDataSource);
        Assertions.assertFalse(state.autoConfigurePhpInterpreter);
        Assertions.assertFalse(state.autoConfigureNodeJsInterpreter);
    }

    @Test
    void ignoresLegacyBinaryOptionInXml() {
        final Element xml = new Element("state");
        xml.addContent(new Element("option").setAttribute("name", "ddevBinary")
                .setAttribute("value", "/opt/old/ddev"));

        final DdevSettingsState loaded = XmlSerializer.deserialize(xml, DdevSettingsState.class);
        final DdevSettingsState state = new DdevSettingsState();
        state.loadState(loaded);

        final Element written = XmlSerializer.serialize(state);
        Assertions.assertFalse(new XMLOutputter().outputString(written).contains("ddevBinary"));
    }

    @Test
    void workspaceSettingsStoresBinaryLocally() {
        final DdevWorkspaceSettings stored = new DdevWorkspaceSettings();
        Assertions.assertFalse(stored.autoStart);
        stored.ddevBinary = "/custom/bin/ddev";
        stored.autoStart = true;

        final DdevWorkspaceSettings loaded = new DdevWorkspaceSettings();
        loaded.loadState(stored);

        Assertions.assertSame(loaded, loaded.getState());
        Assertions.assertEquals("/custom/bin/ddev", loaded.ddevBinary);
        Assertions.assertTrue(loaded.autoStart);

        final DdevWorkspaceSettings withNull = new DdevWorkspaceSettings();
        withNull.ddevBinary = null;
        loaded.loadState(withNull);
        Assertions.assertEquals("", loaded.ddevBinary);
    }
}
