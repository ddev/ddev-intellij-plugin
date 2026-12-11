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
import java.util.function.Consumer;

/**
 * Lets the user pick one of a project's database snapshots. A {@code null} working directory
 * targets the IDE project; any other directory targets that DDEV project instead.
 */
public final class SnapshotChooser {
    private SnapshotChooser() {
    }

    public static void restore(@NotNull Project project, @NotNull String binary, @Nullable String workingDirectory) {
        choose(project, binary, workingDirectory, DdevIntegrationBundle.message("snapshot.restore.popupTitle"),
                snapshot -> confirmAndRestore(project, workingDirectory, snapshot));
    }

    private static void confirmAndRestore(@NotNull Project project, @Nullable String workingDirectory,
                                          @NotNull Snapshot snapshot) {
        final String name = snapshot.getName();
        if (name == null || !MessageDialogBuilder.yesNo(
                DdevIntegrationBundle.message("snapshot.restore.confirm.title"),
                DdevIntegrationBundle.message("snapshot.restore.confirm.message", name)
        ).ask(project)) {
            return;
        }
        DdevRunner.getInstance().restoreSnapshot(project, workingDirectory, name);
    }

    public static void delete(@NotNull Project project, @NotNull String binary, @Nullable String workingDirectory) {
        choose(project, binary, workingDirectory, DdevIntegrationBundle.message("snapshot.delete.popupTitle"),
                snapshot -> confirmAndDelete(project, workingDirectory, snapshot));
    }

    static @Nullable List<Snapshot> loadSnapshots(@NotNull Project project, @NotNull String binary,
                                                  @Nullable String workingDirectory) {
        try {
            return Ddev.getInstance().listSnapshots(binary, project, workingDirectory).stream()
                    .sorted(Comparator.comparing(Snapshot::getCreated, Comparator.nullsLast(Comparator.reverseOrder())))
                    .toList();
        } catch (CommandFailedException exception) {
            DdevNotifier.getInstance(project).notifySnapshotListFailed();
            return null;
        }
    }

    private static void choose(@NotNull Project project, @NotNull String binary, @Nullable String workingDirectory,
                               @NotNull String title, @NotNull Consumer<Snapshot> onChosen) {
        new Task.Backgroundable(project, DdevIntegrationBundle.message("snapshot.loading"), true) {
            private @Nullable List<Snapshot> snapshots;

            @Override
            public void run(@NotNull ProgressIndicator indicator) {
                this.snapshots = loadSnapshots(project, binary, workingDirectory);
            }

            @Override
            public void onSuccess() {
                if (project.isDisposed() || this.snapshots == null) {
                    return;
                }

                if (this.snapshots.isEmpty()) {
                    Messages.showInfoMessage(project, DdevIntegrationBundle.message("snapshot.none.message"), title);
                    return;
                }

                JBPopupFactory.getInstance()
                        .createPopupChooserBuilder(this.snapshots)
                        .setTitle(title)
                        .setRenderer(new SimpleListCellRenderer<Snapshot>() {
                            @Override
                            public void customize(@NotNull JList<? extends Snapshot> list, Snapshot snapshot, int index, boolean selected, boolean hasFocus) {
                                this.setText(snapshot.getName());
                            }
                        })
                        .setNamerForFiltering(Snapshot::getName)
                        .setFilterAlwaysVisible(true)
                        .setItemChosenCallback(onChosen::accept)
                        .createPopup()
                        .showCenteredInCurrentWindow(project);
            }
        }.queue();
    }

    private static void confirmAndDelete(@NotNull Project project, @Nullable String workingDirectory,
                                         @NotNull Snapshot snapshot) {
        final String name = snapshot.getName();

        if (name == null || !MessageDialogBuilder.yesNo(
                DdevIntegrationBundle.message("snapshot.delete.confirm.title"),
                DdevIntegrationBundle.message("snapshot.delete.confirm.message", name)
        ).ask(project)) {
            return;
        }

        DdevRunner.getInstance().deleteSnapshot(project, workingDirectory, name);
    }
}
