package de.php_perfect.intellij.ddev.actions;

import com.intellij.ide.BrowserUtil;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.progress.Task;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.MessageDialogBuilder;
import com.intellij.openapi.ui.Messages;
import com.intellij.openapi.ui.popup.JBPopupFactory;
import com.intellij.openapi.ui.popup.PopupChooserBuilder;
import com.intellij.openapi.util.SystemInfo;
import com.intellij.ui.ColoredListCellRenderer;
import com.intellij.ui.SimpleListCellRenderer;
import com.intellij.ui.SimpleTextAttributes;
import com.intellij.ui.components.JBList;
import de.php_perfect.intellij.ddev.DdevIntegrationBundle;
import de.php_perfect.intellij.ddev.cmd.AddOn;
import de.php_perfect.intellij.ddev.cmd.CommandFailedException;
import de.php_perfect.intellij.ddev.cmd.Ddev;
import de.php_perfect.intellij.ddev.cmd.DdevRunner;
import de.php_perfect.intellij.ddev.cmd.InstalledAddOn;
import de.php_perfect.intellij.ddev.notification.DdevNotifier;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.*;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Lets the user pick a DDEV add-on to install or remove for the current project.
 */
public final class AddOnChooser {
    private static final Logger LOG = Logger.getInstance(AddOnChooser.class);

    private AddOnChooser() {
    }

    public static void install(@NotNull Project project, @NotNull String binary) {
        new Task.Backgroundable(project, DdevIntegrationBundle.message("addOn.loadingAvailable"), true) {
            private @Nullable List<AddOn> addOns;

            @Override
            public void run(@NotNull ProgressIndicator indicator) {
                this.addOns = loadAvailableAddOns(project, binary);
            }

            @Override
            public void onSuccess() {
                if (project.isDisposed() || this.addOns == null) {
                    return;
                }
                if (this.addOns.isEmpty()) {
                    Messages.showInfoMessage(project,
                            DdevIntegrationBundle.message("addOn.install.none"),
                            DdevIntegrationBundle.message("addOn.install.popupTitle"));
                    return;
                }
                showInstallPopup(project, this.addOns);
            }
        }.queue();
    }

    public static void remove(@NotNull Project project, @NotNull String binary) {
        new Task.Backgroundable(project, DdevIntegrationBundle.message("addOn.loadingInstalled"), true) {
            private @Nullable List<InstalledAddOn> addOns;

            @Override
            public void run(@NotNull ProgressIndicator indicator) {
                this.addOns = loadInstalledAddOns(project, binary);
            }

            @Override
            public void onSuccess() {
                if (project.isDisposed() || this.addOns == null) {
                    return;
                }
                if (this.addOns.isEmpty()) {
                    Messages.showInfoMessage(project,
                            DdevIntegrationBundle.message("addOn.remove.none"),
                            DdevIntegrationBundle.message("addOn.remove.popupTitle"));
                    return;
                }
                showRemovePopup(project, this.addOns);
            }
        }.queue();
    }

    static @Nullable List<AddOn> loadAvailableAddOns(@NotNull Project project, @NotNull String binary) {
        try {
            final Set<String> installedRepositories = Ddev.getInstance()
                    .listInstalledAddOns(binary, project).stream()
                    .map(InstalledAddOn::repository)
                    .filter(Objects::nonNull)
                    .collect(Collectors.toSet());
            return Ddev.getInstance().listAddOns(binary, project).stream()
                    .filter(addOn -> addOn.title() != null && !addOn.title().isBlank())
                    .filter(addOn -> !installedRepositories.contains(addOn.title()))
                    .toList();
        } catch (CommandFailedException exception) {
            notifyListFailure(project, exception);
            return null;
        }
    }

    static @Nullable List<InstalledAddOn> loadInstalledAddOns(@NotNull Project project, @NotNull String binary) {
        try {
            return Ddev.getInstance().listInstalledAddOns(binary, project);
        } catch (CommandFailedException exception) {
            notifyListFailure(project, exception);
            return null;
        }
    }

    private static void notifyListFailure(@NotNull Project project, @NotNull CommandFailedException exception) {
        LOG.warn("Failed to list DDEV add-ons: " + exception.getMessage());
        if (!project.isDisposed()) {
            final String reason = Objects.requireNonNullElse(exception.getDdevMessage(),
                    Objects.requireNonNullElse(exception.getMessage(), "Unknown error"));
            DdevNotifier.getInstance(project).notifyDdevCommandFailed("add-on list", reason);
        }
    }

    private static void showInstallPopup(@NotNull Project project, @NotNull List<AddOn> addOns) {
        final JBList<AddOn> list = new JBList<>(addOns);
        list.registerKeyboardAction(event -> openRepository(list.getSelectedValue()),
                KeyStroke.getKeyStroke(KeyEvent.VK_B, SystemInfo.isMac ? InputEvent.META_DOWN_MASK : InputEvent.CTRL_DOWN_MASK),
                JComponent.WHEN_IN_FOCUSED_WINDOW);

        new PopupChooserBuilder<>(list)
                .setTitle(DdevIntegrationBundle.message("addOn.install.popupTitle"))
                .setAdText(DdevIntegrationBundle.message(SystemInfo.isMac
                        ? "addOn.install.openRepository.mac" : "addOn.install.openRepository"))
                .setRenderer(new ColoredListCellRenderer<>() {
                    @Override
                    protected void customizeCellRenderer(@NotNull JList<? extends AddOn> list, AddOn addOn, int index, boolean selected, boolean hasFocus) {
                        this.append(String.valueOf(addOn.title()), SimpleTextAttributes.REGULAR_ATTRIBUTES);
                        if (isCommunityAddOn(addOn)) {
                            this.append(" " + DdevIntegrationBundle.message("addOn.install.communityBadge"),
                                    SimpleTextAttributes.GRAYED_ITALIC_ATTRIBUTES);
                        }
                        if (addOn.description() != null) {
                            this.append("  " + addOn.description(), SimpleTextAttributes.GRAYED_ATTRIBUTES);
                        }
                    }
                })
                .setNamerForFiltering(addOn -> Objects.requireNonNullElse(addOn.title(), "")
                        + (isCommunityAddOn(addOn) ? " community" : "")
                        + " " + Objects.requireNonNullElse(addOn.description(), ""))
                .setFilterAlwaysVisible(true)
                .setItemChosenCallback(addOn -> confirmAndInstall(project, addOn))
                .createPopup()
                .showCenteredInCurrentWindow(project);
    }

    private static void showRemovePopup(@NotNull Project project, @NotNull List<InstalledAddOn> addOns) {
        JBPopupFactory.getInstance()
                .createPopupChooserBuilder(addOns)
                .setTitle(DdevIntegrationBundle.message("addOn.remove.popupTitle"))
                .setRenderer(new SimpleListCellRenderer<>() {
                    @Override
                    public void customize(@NotNull JList<? extends InstalledAddOn> list, InstalledAddOn addOn, int index, boolean selected, boolean hasFocus) {
                        final String name = Objects.requireNonNullElse(addOn.name(), "");
                        final String version = addOn.version();
                        this.setText(version != null && !version.isBlank() ? name + " (" + version + ")" : name);
                    }
                })
                .setNamerForFiltering(addOn -> Objects.requireNonNullElse(addOn.name(), "")
                        + " " + Objects.requireNonNullElse(addOn.repository(), ""))
                .setFilterAlwaysVisible(true)
                .setItemChosenCallback(addOn -> confirmAndRemove(project, addOn))
                .createPopup()
                .showCenteredInCurrentWindow(project);
    }

    static void openRepository(@Nullable AddOn addOn) {
        if (addOn != null && addOn.title() != null) {
            BrowserUtil.browse("https://github.com/" + addOn.title());
        }
    }

    static boolean isCommunityAddOn(@NotNull AddOn addOn) {
        final String type = addOn.type();
        if (type != null && !type.isBlank()) {
            return !"official".equalsIgnoreCase(type);
        }
        final String title = addOn.title();
        return title != null && !title.startsWith("ddev/");
    }

    static void confirmAndInstall(@NotNull Project project, @NotNull AddOn addOn) {
        final String title = addOn.title();
        if (title == null) {
            return;
        }
        final String messageKey = isCommunityAddOn(addOn)
                ? "addOn.install.confirm.communityMessage"
                : "addOn.install.confirm.message";
        if (MessageDialogBuilder.yesNo(
                DdevIntegrationBundle.message("addOn.install.confirm.title"),
                DdevIntegrationBundle.message(messageKey, title)
        ).ask(project)) {
            DdevRunner.getInstance().installAddOn(project, title);
        }
    }

    static void confirmAndRemove(@NotNull Project project, @NotNull InstalledAddOn addOn) {
        final String name = addOn.name();
        if (name == null) {
            return;
        }
        if (MessageDialogBuilder.yesNo(
                DdevIntegrationBundle.message("addOn.remove.confirm.title"),
                DdevIntegrationBundle.message("addOn.remove.confirm.message", name)
        ).asWarning().ask(project)) {
            DdevRunner.getInstance().removeAddOn(project, name);
        }
    }
}
