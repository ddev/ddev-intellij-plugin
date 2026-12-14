package de.php_perfect.intellij.ddev.actions;

import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.progress.Task;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.MessageDialogBuilder;
import com.intellij.openapi.ui.Messages;
import com.intellij.openapi.ui.popup.JBPopupFactory;
import com.intellij.ui.SimpleListCellRenderer;
import de.php_perfect.intellij.ddev.DdevIntegrationBundle;
import de.php_perfect.intellij.ddev.cmd.CommandFailedException;
import de.php_perfect.intellij.ddev.cmd.Ddev;
import de.php_perfect.intellij.ddev.cmd.DdevRunner;
import de.php_perfect.intellij.ddev.cmd.Snapshot;
import de.php_perfect.intellij.ddev.notification.DdevNotifier;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.*;
import java.util.Comparator;
import java.util.List;

/**
 * Lets the user pick one of the project's database snapshots to restore or delete.
 */
public final class SnapshotChooser {
    private SnapshotChooser() {
    }

    public static void restore(@NotNull Project project, @NotNull String binary) {
        choose(project, binary, true);
    }

    public static void delete(@NotNull Project project, @NotNull String binary) {
        choose(project, binary, false);
    }

    static @Nullable List<Snapshot> loadSnapshots(@NotNull Project project, @NotNull String binary) {
        try {
            return Ddev.getInstance().listSnapshots(binary, project).stream()
                    .filter(snapshot -> snapshot != null && snapshot.hasUsableName())
                    .sorted(Comparator.comparing(Snapshot::created, Comparator.nullsLast(Comparator.reverseOrder())))
                    .toList();
        } catch (CommandFailedException exception) {
            DdevNotifier.getInstance(project).notifySnapshotListFailed();
            return null;
        }
    }

    private static void choose(@NotNull Project project, @NotNull String binary, boolean restore) {
        final String title = DdevIntegrationBundle.message(
                restore ? "snapshot.restore.popupTitle" : "snapshot.delete.popupTitle");
        new Task.Backgroundable(project, DdevIntegrationBundle.message("snapshot.loading"), true) {
            private @Nullable List<Snapshot> snapshots;

            @Override
            public void run(@NotNull ProgressIndicator indicator) {
                this.snapshots = loadSnapshots(project, binary);
            }

            @Override
            public void onSuccess() {
                if (project.isDisposed() || this.snapshots == null) {
                    return;
                }
                showChoices(project, this.snapshots, title, restore);
            }
        }.queue();
    }

    private static void showChoices(@NotNull Project project, @NotNull List<Snapshot> snapshots,
                                    @NotNull String title, boolean restore) {
        if (snapshots.isEmpty()) {
            Messages.showInfoMessage(project, DdevIntegrationBundle.message("snapshot.none.message"), title);
            return;
        }

        JBPopupFactory.getInstance()
                .createPopupChooserBuilder(snapshots)
                .setTitle(title)
                .setRenderer(new SimpleListCellRenderer<>() {
                    @Override
                    public void customize(@NotNull JList<? extends Snapshot> list, Snapshot snapshot, int index,
                                          boolean selected, boolean hasFocus) {
                        this.setText(snapshot.name() + (snapshot.created() == null ? "" : " · " + snapshot.created()));
                    }
                })
                .setNamerForFiltering(Snapshot::name)
                .setFilterAlwaysVisible(true)
                .setItemChosenCallback(snapshot -> confirm(project, snapshot, restore))
                .createPopup()
                .showCenteredInCurrentWindow(project);
    }

    private static void confirm(@NotNull Project project, @NotNull Snapshot snapshot, boolean restore) {
        final String name = snapshot.name();
        if (!snapshot.hasUsableName() || name == null) {
            return;
        }
        final String title = DdevIntegrationBundle.message(
                restore ? "snapshot.restore.confirm.title" : "snapshot.delete.confirm.title");
        final String message = DdevIntegrationBundle.message(
                restore ? "snapshot.restore.confirm.message" : "snapshot.delete.confirm.message", name);
        if (!MessageDialogBuilder.yesNo(title, message).ask(project)) {
            return;
        }
        if (restore) {
            DdevRunner.getInstance().restoreSnapshot(project, name);
        } else {
            DdevRunner.getInstance().deleteSnapshot(project, name);
        }
    }
}
