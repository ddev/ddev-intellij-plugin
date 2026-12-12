package de.php_perfect.intellij.ddev.actions;

import com.intellij.ide.BrowserUtil;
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
 * Lets the user pick a DDEV add-on to install or remove. A {@code null} working directory
 * targets the IDE project; any other directory targets that DDEV project instead.
 */
public final class AddOnChooser {
    private AddOnChooser() {
    }

    public static void install(@NotNull Project project, @NotNull String binary, @Nullable String workingDirectory,
                               @Nullable Runnable afterCompletion) {
        new Task.Backgroundable(project, DdevIntegrationBundle.message("addOn.loadingAvailable"), true) {
            private @Nullable List<AddOn> addOns;

            @Override
            public void run(@NotNull ProgressIndicator indicator) {
                this.addOns = loadAvailableAddOns(project, binary, workingDirectory);
            }

            @Override
            public void onSuccess() {
                if (project.isDisposed() || this.addOns == null || this.addOns.isEmpty()) {
                    return;
                }

                showInstallPopup(project, workingDirectory, this.addOns, afterCompletion);
            }
        }.queue();
    }

    public static void remove(@NotNull Project project, @NotNull String binary, @Nullable String workingDirectory,
                              @Nullable Runnable afterCompletion) {
        new Task.Backgroundable(project, DdevIntegrationBundle.message("addOn.loadingInstalled"), true) {
            private @Nullable List<InstalledAddOn> addOns;

            @Override
            public void run(@NotNull ProgressIndicator indicator) {
                this.addOns = loadInstalledAddOns(project, binary, workingDirectory);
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

                JBPopupFactory.getInstance()
                        .createPopupChooserBuilder(this.addOns)
                        .setTitle(DdevIntegrationBundle.message("addOn.remove.popupTitle"))
                        .setRenderer(new SimpleListCellRenderer<InstalledAddOn>() {
                            @Override
                            public void customize(@NotNull JList<? extends InstalledAddOn> list, InstalledAddOn addOn, int index, boolean selected, boolean hasFocus) {
                                final String name = Objects.requireNonNullElse(addOn.getName(), "");
                                final String version = addOn.getVersion();
                                this.setText(version != null && !version.isBlank() ? name + " (" + version + ")" : name);
                            }
                        })
                        .setNamerForFiltering(addOn -> Objects.requireNonNullElse(addOn.getName(), "")
                                + " " + Objects.requireNonNullElse(addOn.getRepository(), ""))
                        .setFilterAlwaysVisible(true)
                        .setItemChosenCallback(addOn -> confirmAndRemove(project, workingDirectory, addOn, afterCompletion))
                        .createPopup()
                        .showCenteredInCurrentWindow(project);
            }
        }.queue();
    }

    static @Nullable List<AddOn> loadAvailableAddOns(@NotNull Project project, @NotNull String binary,
                                                     @Nullable String workingDirectory) {
        try {
            final Set<String> installedRepositories = Ddev.getInstance()
                    .listInstalledAddOns(binary, project, workingDirectory).stream()
                    .map(InstalledAddOn::getRepository)
                    .filter(Objects::nonNull)
                    .collect(Collectors.toSet());
            return Ddev.getInstance().listAddOns(binary, project).stream()
                    .filter(addOn -> addOn.getTitle() != null)
                    .filter(addOn -> !installedRepositories.contains(addOn.getTitle()))
                    .toList();
        } catch (CommandFailedException exception) {
            DdevNotifier.getInstance(project).notifyAddOnListFailed();
            return null;
        }
    }

    static @Nullable List<InstalledAddOn> loadInstalledAddOns(@NotNull Project project, @NotNull String binary,
                                                              @Nullable String workingDirectory) {
        try {
            return Ddev.getInstance().listInstalledAddOns(binary, project, workingDirectory);
        } catch (CommandFailedException exception) {
            DdevNotifier.getInstance(project).notifyAddOnListFailed();
            return null;
        }
    }

    private static void showInstallPopup(@NotNull Project project, @Nullable String workingDirectory,
                                         @NotNull List<AddOn> addOns, @Nullable Runnable afterCompletion) {
        final JBList<AddOn> list = new JBList<>(addOns);
        // Add-ons are identified by their GitHub repository, which describes them in detail.
        list.registerKeyboardAction(event -> {
            final AddOn selected = list.getSelectedValue();
            if (selected != null && selected.getTitle() != null) {
                BrowserUtil.browse("https://github.com/" + selected.getTitle());
            }
        }, KeyStroke.getKeyStroke(KeyEvent.VK_B, SystemInfo.isMac ? InputEvent.META_DOWN_MASK : InputEvent.CTRL_DOWN_MASK),
                JComponent.WHEN_IN_FOCUSED_WINDOW);

        new PopupChooserBuilder<>(list)
                .setTitle(DdevIntegrationBundle.message("addOn.install.popupTitle"))
                .setAdText(DdevIntegrationBundle.message(SystemInfo.isMac
                        ? "addOn.install.openRepository.mac" : "addOn.install.openRepository"))
                .setRenderer(new ColoredListCellRenderer<AddOn>() {
                    @Override
                    protected void customizeCellRenderer(@NotNull JList<? extends AddOn> list, AddOn addOn, int index, boolean selected, boolean hasFocus) {
                        this.append(String.valueOf(addOn.getTitle()), SimpleTextAttributes.REGULAR_ATTRIBUTES);
                        if (isCommunityAddOn(addOn)) {
                            this.append(" " + DdevIntegrationBundle.message("addOn.install.communityBadge"),
                                    SimpleTextAttributes.GRAYED_ITALIC_ATTRIBUTES);
                        }
                        if (addOn.getDescription() != null) {
                            this.append("  " + addOn.getDescription(), SimpleTextAttributes.GRAYED_ATTRIBUTES);
                        }
                    }
                })
                .setNamerForFiltering(addOn -> Objects.requireNonNullElse(addOn.getTitle(), "")
                        + (isCommunityAddOn(addOn) ? " community" : "")
                        + " " + Objects.requireNonNullElse(addOn.getDescription(), ""))
                .setFilterAlwaysVisible(true)
                .setItemChosenCallback(addOn -> confirmAndInstall(project, workingDirectory, addOn, afterCompletion))
                .createPopup()
                .showCenteredInCurrentWindow(project);
    }

    static boolean isCommunityAddOn(@NotNull AddOn addOn) {
        final String type = addOn.getType();
        if (type != null && !type.isBlank()) {
            return !"official".equalsIgnoreCase(type);
        }
        final String title = addOn.getTitle();
        return title != null && !title.startsWith("ddev/");
    }

    static void confirmAndInstall(@NotNull Project project, @Nullable String workingDirectory,
                                  @NotNull AddOn addOn, @Nullable Runnable afterCompletion) {
        final String title = addOn.getTitle();
        if (title == null) {
            return;
        }
        final String messageKey = isCommunityAddOn(addOn)
                ? "addOn.install.confirm.communityMessage"
                : "addOn.install.confirm.message";
        if (!MessageDialogBuilder.yesNo(
                DdevIntegrationBundle.message("addOn.install.confirm.title"),
                DdevIntegrationBundle.message(messageKey, title)
        ).ask(project)) {
            return;
        }
        DdevRunner.getInstance().installAddOn(project, workingDirectory, title, afterCompletion);
    }

    static void confirmAndRemove(@NotNull Project project, @Nullable String workingDirectory,
                                 @NotNull InstalledAddOn addOn, @Nullable Runnable afterCompletion) {
        final String name = addOn.getName();
        if (name == null) {
            return;
        }
        if (!MessageDialogBuilder.yesNo(
                DdevIntegrationBundle.message("addOn.remove.confirm.title"),
                DdevIntegrationBundle.message("addOn.remove.confirm.message", name)
        ).ask(project)) {
            return;
        }
        DdevRunner.getInstance().removeAddOn(project, workingDirectory, name, afterCompletion);
    }
}
