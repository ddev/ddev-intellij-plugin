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
import de.php_perfect.intellij.ddev.cmd.DdevProjectFiles;
import de.php_perfect.intellij.ddev.cmd.DdevRunner;
import de.php_perfect.intellij.ddev.cmd.Snapshot;
import de.php_perfect.intellij.ddev.notification.DdevNotifier;
import de.php_perfect.intellij.ddev.state.DdevStateManager;
import de.php_perfect.intellij.ddev.util.DdevProjectRoot;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.*;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;

/**
 * Lets the user pick one of a project's database snapshots. A {@code null} working directory
 * targets the IDE project; any other directory targets that DDEV project instead.
 */
public final class SnapshotChooser {
    private SnapshotChooser() {
    }

    public static void restore(@NotNull Project project, @NotNull String binary, @Nullable String workingDirectory) {
        choose(project, binary, workingDirectory, true);
    }

    public static void delete(@NotNull Project project, @NotNull String binary, @Nullable String workingDirectory) {
        choose(project, binary, workingDirectory, false);
    }

    private static @Nullable DdevProjectFiles.ConfigIdentity identity(@NotNull String root) {
        try {
            return DdevProjectFiles.identity(Path.of(root));
        } catch (IOException exception) {
            return null;
        }
    }

    private record Target(String binary, String root, boolean current, DdevProjectFiles.ConfigIdentity config) {
        private boolean unchanged(Project project) {
            return binary.equals(DdevStateManager.getInstance(project).getState().getDdevBinary())
                    && (!current || root.equals(DdevProjectRoot.refresh(project)))
                    && config != null && config.equals(identity(root));
        }
    }

    static @Nullable List<Snapshot> loadSnapshots(@NotNull Project project, @NotNull String binary,
                                                  @Nullable String workingDirectory) {
        try {
            return Ddev.getInstance().listSnapshots(binary, project, workingDirectory).stream()
                    .filter(item -> item != null && item.getName() != null && !item.getName().isBlank())
                    .sorted(Comparator.comparing(Snapshot::getCreated, Comparator.nullsLast(Comparator.reverseOrder())))
                    .toList();
        } catch (CommandFailedException exception) {
            DdevNotifier.getInstance(project).notifySnapshotListFailed();
            return null;
        }
    }

    private static void choose(@NotNull Project project, @NotNull String binary, @Nullable String workingDirectory,
                               boolean restore) {
        final String root = workingDirectory != null ? workingDirectory : DdevProjectRoot.of(project);
        if (root == null) {
            return;
        }
        final String title = restore ? DdevIntegrationBundle.message("snapshot.restore.popupTitle")
                : DdevIntegrationBundle.message("snapshot.delete.popupTitle");
        new Task.Backgroundable(project, DdevIntegrationBundle.message("snapshot.loading"), true) {
            private @Nullable List<Snapshot> snapshots;
            private Target target;

            @Override
            public void run(@NotNull ProgressIndicator indicator) {
                this.target = new Target(binary, root, workingDirectory == null, identity(root));
                this.snapshots = loadSnapshots(project, binary, root);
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
                        .setItemChosenCallback(snapshot -> confirm(project, this.target, snapshot, restore))
                        .createPopup()
                        .showCenteredInCurrentWindow(project);
            }
        }.queue();
    }

    private static void confirm(@NotNull Project project, @NotNull Target target,
                                @NotNull Snapshot snapshot, boolean restore) {
        final String name = snapshot.getName();
        if (name == null || name.isBlank()) {
            return;
        }
        final String title = restore ? DdevIntegrationBundle.message("snapshot.restore.confirm.title")
                : DdevIntegrationBundle.message("snapshot.delete.confirm.title");
        final String message = restore ? DdevIntegrationBundle.message("snapshot.restore.confirm.message", name)
                : DdevIntegrationBundle.message("snapshot.delete.confirm.message", name);
        if (!MessageDialogBuilder.yesNo(title, message + "\n" + target.root()).ask(project)) {
            return;
        }
        if (!target.unchanged(project)) {
            Messages.showErrorDialog(project, DdevIntegrationBundle.message("snapshot.targetChanged"), title);
            return;
        }
        if (restore) {
            DdevRunner.getInstance().restoreSnapshot(project, target.root(), name);
        } else {
            DdevRunner.getInstance().deleteSnapshot(project, target.root(), name);
        }
    }
}
