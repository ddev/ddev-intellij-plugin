package de.php_perfect.intellij.ddev.actions;

import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.progress.Task;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.Messages;
import com.intellij.openapi.ui.popup.JBPopupFactory;
import com.intellij.ui.SimpleListCellRenderer;
import de.php_perfect.intellij.ddev.DdevIntegrationBundle;
import de.php_perfect.intellij.ddev.cmd.CommandFailedException;
import de.php_perfect.intellij.ddev.cmd.Ddev;
import de.php_perfect.intellij.ddev.cmd.DatabaseTarget;
import de.php_perfect.intellij.ddev.cmd.DdevRunner;
import de.php_perfect.intellij.ddev.cmd.Snapshot;
import de.php_perfect.intellij.ddev.notification.DdevNotifier;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.*;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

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

    private record Choices(List<Snapshot> items, boolean ambiguous) {
    }

    static @Nullable List<Snapshot> loadSnapshots(@NotNull Project project, @NotNull String binary,
                                                  @Nullable String workingDirectory) {
        final Choices choices = loadChoices(project, binary, workingDirectory);
        return choices == null ? null : choices.items();
    }

    private static @Nullable Choices loadChoices(Project project, String binary, @Nullable String directory) {
        try {
            final Set<String> seen = new HashSet<>();
            final Set<String> duplicates = new HashSet<>();
            final List<Snapshot> snapshots = Ddev.getInstance().listSnapshots(binary, project, directory);
            for (Snapshot item : snapshots) {
                if (item != null && item.getName() != null && !seen.add(item.getName())) {
                    duplicates.add(item.getName());
                }
            }
            final List<Snapshot> unique = snapshots.stream()
                    .filter(item -> item != null && item.getName() != null && !item.getName().isBlank())
                    .filter(item -> !duplicates.contains(item.getName()))
                    .sorted(Comparator.comparing(Snapshot::getCreated, Comparator.nullsLast(Comparator.reverseOrder())))
                    .toList();
            return new Choices(unique, !duplicates.isEmpty());
        } catch (CommandFailedException exception) {
            DdevNotifier.getInstance(project).notifySnapshotListFailed();
            return null;
        }
    }

    private static void choose(@NotNull Project project, @NotNull String binary, @Nullable String workingDirectory,
                               boolean restore) {
        final String title = restore ? DdevIntegrationBundle.message("snapshot.restore.popupTitle")
                : DdevIntegrationBundle.message("snapshot.delete.popupTitle");
        new Task.Backgroundable(project, DdevIntegrationBundle.message("snapshot.loading"), true) {
            private @Nullable Choices choices;
            private DatabaseTarget target;

            @Override
            public void run(@NotNull ProgressIndicator indicator) {
                this.target = DatabaseTarget.capture(project, workingDirectory);
                if (this.target != null && binary.equals(this.target.binary()) && this.target.unchanged(project)) {
                    this.choices = loadChoices(project, binary, this.target.root());
                } else {
                    this.target = null;
                }
            }

            @Override
            public void onSuccess() {
                if (this.target == null) {
                    DatabaseTarget.warn(project, title);
                    return;
                }
                if (project.isDisposed() || this.choices == null) {
                    return;
                }

                if (this.choices.ambiguous()) {
                    Messages.showWarningDialog(project, DdevIntegrationBundle.message("snapshot.ambiguous"), title);
                    if (this.choices.items().isEmpty()) {
                        return;
                    }
                } else if (this.choices.items().isEmpty()) {
                    Messages.showInfoMessage(project, DdevIntegrationBundle.message("snapshot.none.message"), title);
                    return;
                }

                JBPopupFactory.getInstance()
                        .createPopupChooserBuilder(this.choices.items())
                        .setTitle(title)
                        .setRenderer(new SimpleListCellRenderer<Snapshot>() {
                            @Override
                            public void customize(@NotNull JList<? extends Snapshot> list, Snapshot snapshot, int index, boolean selected, boolean hasFocus) {
                                this.setText(snapshot.getName()
                                    + (snapshot.databaseVersion() == null ? "" : " · " + snapshot.databaseVersion())
                                    + (snapshot.getCreated() == null ? "" : " · " + snapshot.getCreated()));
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

    private static void confirm(@NotNull Project project, @NotNull DatabaseTarget target,
                                @NotNull Snapshot snapshot, boolean restore) {
        final String name = snapshot.getName();
        if (name == null || name.isBlank()) {
            return;
        }
        final String title = restore ? DdevIntegrationBundle.message("snapshot.restore.confirm.title")
                : DdevIntegrationBundle.message("snapshot.delete.confirm.title");
        final String message = restore ? DdevIntegrationBundle.message("snapshot.restore.confirm.message", name)
                : DdevIntegrationBundle.message("snapshot.delete.confirm.message", name);
        if (!target.confirm(project, title, message)) {
            return;
        }
        if (restore) {
            DdevRunner.getInstance().restoreSnapshot(project, target, snapshot);
        } else {
            DdevRunner.getInstance().deleteSnapshot(project, target, snapshot);
        }
    }
}
