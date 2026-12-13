package de.php_perfect.intellij.ddev.service_actions;

import com.intellij.icons.AllIcons;
import com.intellij.openapi.actionSystem.AnAction;
import de.php_perfect.intellij.ddev.DdevIntegrationBundle;
import de.php_perfect.intellij.ddev.actions.OpenServiceAction;
import de.php_perfect.intellij.ddev.cmd.Description;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

public final class ServiceActionManagerImpl implements ServiceActionManager {
    private final @NotNull AtomicReference<@NotNull List<@NotNull AnAction>> actions = new AtomicReference<>(List.of());

    @Override
    public AnAction @NotNull [] getServiceActions() {
        return this.actions.get().toArray(AnAction.EMPTY_ARRAY);
    }

    @Override
    public void updateActionsByDescription(@Nullable Description description) {
        if (description == null) {
            return;
        }

        final List<AnAction> newActions = new ArrayList<>();
        description.getServices().forEach((key, service) -> {
            if (key == null || key.isBlank() || service == null) {
                return;
            }
            final String address = service.getPreferredUrl();
            if (address != null) {
                final String name = service.getFullName();
                final String displayName = name == null || name.isBlank() ? key : name;
                newActions.add(buildAction(key, URI.create(address).normalize(), displayName));
            }
        });

        this.actions.set(List.copyOf(newActions));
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
}
