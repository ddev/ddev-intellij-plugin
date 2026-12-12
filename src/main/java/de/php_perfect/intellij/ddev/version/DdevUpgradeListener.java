package de.php_perfect.intellij.ddev.version;

import com.intellij.ide.util.PropertiesComponent;
import com.intellij.openapi.project.Project;
import de.php_perfect.intellij.ddev.StateInitializedListener;
import de.php_perfect.intellij.ddev.notification.DdevNotifier;
import de.php_perfect.intellij.ddev.state.State;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Offers to delete the Docker images of the previous DDEV version once a newer DDEV is detected,
 * however it was upgraded.
 */
public final class DdevUpgradeListener implements StateInitializedListener {
    static final @NotNull String LAST_SEEN_VERSION = "de.php_perfect.intellij.ddev.lastSeenDdevVersion";

    private final @NotNull Project project;

    public DdevUpgradeListener(@NotNull Project project) {
        this.project = project;
    }

    @Override
    public void onStateInitialized(@NotNull State state) {
        final Version current = state.getDdevVersion();

        if (current == null) {
            return;
        }

        final String previous = recordVersion(PropertiesComponent.getInstance(), state.getDdevBinary(), current);
        if (previous != null) {
            DdevNotifier.getInstance(this.project).notifyDdevUpgraded(previous, current.toString());
        }
    }

    /**
     * Stores {@code current} per DDEV binary path and returns the replaced version when it is older,
     * so projects configured with different binaries do not re-trigger upgrade notifications.
     */
    static synchronized @Nullable String recordVersion(@NotNull PropertiesComponent properties,
                                                       @Nullable String binary,
                                                       @NotNull Version current) {
        final String key = versionKey(binary);
        final String stored = properties.getValue(key);
        properties.setValue(key, current.toString());

        if (stored == null || stored.equals(current.toString())) {
            return null;
        }
        try {
            return new Version(stored).compareTo(current) < 0 ? stored : null;
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    static @NotNull String versionKey(@Nullable String binary) {
        if (binary == null || binary.isBlank()) {
            return LAST_SEEN_VERSION;
        }
        return LAST_SEEN_VERSION + "." + Integer.toHexString(binary.hashCode());
    }
}
