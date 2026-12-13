package de.php_perfect.intellij.ddev.service_actions;

import com.intellij.icons.AllIcons;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.actionSystem.ActionManager;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.serviceContainer.NonInjectable;
import de.php_perfect.intellij.ddev.DdevIntegrationBundle;
import de.php_perfect.intellij.ddev.actions.OpenServiceAction;
import de.php_perfect.intellij.ddev.cmd.Description;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.jetbrains.annotations.TestOnly;

import java.net.URI;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public final class ServiceActionManagerImpl implements ServiceActionManager, Disposable {
    private static final @NotNull String ACTION_PREFIX = "DdevIntegration.Services.";

    private final @NotNull Map<@NotNull String, @NotNull AnAction> actionMap;

    public ServiceActionManagerImpl() {
        this(new ConcurrentHashMap<>());
    }

    @NonInjectable
    @TestOnly
    public ServiceActionManagerImpl(@NotNull Map<@NotNull String, @NotNull AnAction> existingActionsMap) {
        this.actionMap = existingActionsMap;
    }

    public AnAction @NotNull [] getServiceActions() {
        return this.actionMap.values().toArray(new AnAction[0]);
    }

    @Override
    public void updateActionsByDescription(@Nullable Description description) {
        if (description == null) {
            return;
        }

        final Map<String, AnAction> newActionsMap = new HashMap<>();
        description.getServices().forEach((key, service) -> {
            if (key == null || key.isBlank() || service == null) {
                return;
            }
            final String address = service.getPreferredUrl();
            if (address != null) {
                final String name = service.getFullName();
                final String displayName = name == null || name.isBlank() ? key : name;
                // DDEV service keys are unique. Full names can be missing or shared.
                newActionsMap.put(ACTION_PREFIX + key, buildAction(key, URI.create(address).normalize(), displayName));
            }
        });

        this.actionMap.clear();
        this.actionMap.putAll(newActionsMap);
    }

    private @NotNull AnAction buildAction(String key, URI uri, String fullName) {
        final String text = buildActionText(key, fullName);
        final String descriptionText = DdevIntegrationBundle.message("action.services.open.description", fullName);
        return new OpenServiceAction(uri, text, descriptionText, AllIcons.General.Web);
    }

    private @NotNull String buildActionText(String key, String fullName) {
        return switch (key) {
            case "web" -> DdevIntegrationBundle.message("action.services.open.web");
            case "mailhog" -> DdevIntegrationBundle.message("action.services.open.mailHog");
            case "mailpit" -> DdevIntegrationBundle.message("action.services.open.mailpit");
            default -> DdevIntegrationBundle.message("action.services.open.any", fullName);
        };
    }

    @Override
    public void dispose() {
        if (this.actionMap.isEmpty()) {
            return;
        }
        final ActionManager manager = ActionManager.getInstance();
        this.actionMap.forEach((id, action) -> {
            if (manager.getAction(id) == action) {
                manager.unregisterAction(id);
            }
        });
        this.actionMap.clear();
    }
}
