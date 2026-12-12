package de.php_perfect.intellij.ddev.version;

import com.intellij.ide.util.PropertiesComponent;
import com.intellij.testFramework.ServiceContainerUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import de.php_perfect.intellij.ddev.notification.DdevNotifier;
import de.php_perfect.intellij.ddev.state.State;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

final class DdevUpgradeListenerTest extends BasePlatformTestCase {
    private String originalLastSeen;

    @Override
    @BeforeEach
    protected void setUp() throws Exception {
        super.setUp();
        this.originalLastSeen = PropertiesComponent.getInstance().getValue(DdevUpgradeListener.LAST_SEEN_VERSION);
    }

    @Override
    @AfterEach
    protected void tearDown() throws Exception {
        try {
            PropertiesComponent.getInstance().setValue(DdevUpgradeListener.LAST_SEEN_VERSION, this.originalLastSeen);
        } finally {
            super.tearDown();
        }
    }

    @Test
    void reportsOnlyTheFirstSightingOfANewerVersionPerBinary() {
        final PropertiesComponent properties = properties();

        assertThat(DdevUpgradeListener.recordVersion(properties, "/opt/brew/ddev", new Version("v1.24.10"))).isNull();
        assertThat(DdevUpgradeListener.recordVersion(properties, "/opt/brew/ddev", new Version("v1.25.0"))).isEqualTo("v1.24.10");
        assertThat(DdevUpgradeListener.recordVersion(properties, "/opt/brew/ddev", new Version("v1.25.0"))).isNull();
        // A different project using an older custom binary does not reset the brew binary's stored version.
        assertThat(DdevUpgradeListener.recordVersion(properties, "/custom/ddev", new Version("v1.24.0"))).isNull();
        assertThat(DdevUpgradeListener.recordVersion(properties, "/opt/brew/ddev", new Version("v1.25.0"))).isNull();
    }

    @Test
    void aDowngradeOrInvalidStoredVersionIsNotReported() {
        final PropertiesComponent properties = properties();

        DdevUpgradeListener.recordVersion(properties, null, new Version("v1.25.0"));
        assertThat(DdevUpgradeListener.recordVersion(properties, null, new Version("v1.24.10"))).isNull();

        properties.setValue(DdevUpgradeListener.LAST_SEEN_VERSION, "not-a-version");
        assertThat(DdevUpgradeListener.recordVersion(properties, null, new Version("v1.25.0"))).isNull();
    }

    @Test
    void onStateInitializedNotifiesWhenVersionIncreased() {
        final DdevNotifier notifier = mock(DdevNotifier.class);
        ServiceContainerUtil.replaceService(getProject(), DdevNotifier.class, notifier, getTestRootDisposable());
        final String key = DdevUpgradeListener.versionKey("/usr/local/bin/ddev");
        final String prev = PropertiesComponent.getInstance().getValue(key);
        try {
            PropertiesComponent.getInstance().setValue(key, "v1.24.0");

            final DdevUpgradeListener listener = new DdevUpgradeListener(getProject());
            final State emptyState = mock(State.class);
            listener.onStateInitialized(emptyState);
            verifyNoInteractions(notifier);

            final State upgradedState = mock(State.class);
            when(upgradedState.getDdevBinary()).thenReturn("/usr/local/bin/ddev");
            when(upgradedState.getDdevVersion()).thenReturn(new Version("v1.25.0"));
            listener.onStateInitialized(upgradedState);

            verify(notifier).notifyDdevUpgraded("v1.24.0", "v1.25.0");
        } finally {
            PropertiesComponent.getInstance().setValue(key, prev);
        }
    }

    private static PropertiesComponent properties() {
        final Map<String, String> values = new HashMap<>();
        final PropertiesComponent properties = mock(PropertiesComponent.class);
        when(properties.getValue(anyString())).thenAnswer(invocation -> values.get(invocation.<String>getArgument(0)));
        doAnswer(invocation -> values.put(invocation.getArgument(0), invocation.getArgument(1)))
                .when(properties).setValue(anyString(), anyString());
        return properties;
    }
}
