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
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Lets the user pick one of the project's database snapshots to restore or delete.
 */
public final class SnapshotChooser {
    private static final DateTimeFormatter DISPLAY_DATE_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private SnapshotChooser() {
    }

    public static void restore(@NotNull Project project, @NotNull String binary) {
        choose(project, binary, true);
    }

    public static void delete(@NotNull Project project, @NotNull String binary) {
        choose(project, binary, false);
    }

    static @Nullable List<Snapshot> loadSnapshots(@NotNull Project project, @NotNull String binary) {
        return loadSnapshots(project, binary, true);
    }

    static @Nullable List<Snapshot> loadSnapshots(@NotNull Project project, @NotNull String binary, boolean restore) {
        try {
            return Ddev.getInstance().listSnapshots(binary, project).stream()
                    .filter(snapshot -> snapshot != null && (restore
                            ? snapshot.hasUsableRestoreTarget()
                            : snapshot.isLocal() && snapshot.hasUsableName()))
                    .sorted(SnapshotChooser::compareCreatedDescending)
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
                this.snapshots = loadSnapshots(project, binary, restore);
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

        final Set<String> ambiguousTargets = findAmbiguousTargets(snapshots, restore);

        JBPopupFactory.getInstance()
                .createPopupChooserBuilder(snapshots)
                .setTitle(title)
                .setRenderer(new SimpleListCellRenderer<>() {
                    @Override
                    public void customize(@NotNull JList<? extends Snapshot> list, Snapshot snapshot, int index,
                                          boolean selected, boolean hasFocus) {
                        this.setText(formatEntry(snapshot));
                    }
                })
                .setNamerForFiltering(snapshot -> Objects.requireNonNullElse(snapshot.displayLabel(), ""))
                .setFilterAlwaysVisible(true)
                .setItemChosenCallback(snapshot -> confirm(project, snapshot, restore, ambiguousTargets))
                .createPopup()
                .showCenteredInCurrentWindow(project);
    }

    static @NotNull Set<String> findAmbiguousTargets(@NotNull List<Snapshot> snapshots, boolean restore) {
        final Set<String> seen = new HashSet<>();
        final Set<String> ambiguous = new HashSet<>();
        for (final Snapshot snapshot : snapshots) {
            final String target = targetFor(snapshot, restore);
            if (target != null && !seen.add(target)) {
                ambiguous.add(target);
            }
        }
        return ambiguous;
    }

    private static @Nullable String targetFor(@NotNull Snapshot snapshot, boolean restore) {
        return restore ? snapshot.restoreTarget() : snapshot.name();
    }

    private static void confirm(@NotNull Project project, @NotNull Snapshot snapshot, boolean restore,
                                @NotNull Set<String> ambiguousTargets) {
        final String target = targetFor(snapshot, restore);
        final boolean valid = restore
                ? snapshot.hasUsableRestoreTarget()
                : snapshot.isLocal() && snapshot.hasUsableName();
        if (!valid || target == null) {
            return;
        }
        final String display = Objects.requireNonNullElse(snapshot.displayLabel(), target);
        final String title = DdevIntegrationBundle.message(
                restore ? "snapshot.restore.confirm.title" : "snapshot.delete.confirm.title");
        if (ambiguousTargets.contains(target)) {
            Messages.showErrorDialog(
                    project,
                    DdevIntegrationBundle.message("snapshot.ambiguous.message", display),
                    title
            );
            return;
        }
        final String message = DdevIntegrationBundle.message(
                restore ? "snapshot.restore.confirm.message" : "snapshot.delete.confirm.message", display);
        if (!MessageDialogBuilder.yesNo(title, message).ask(project)) {
            return;
        }
        if (restore) {
            DdevRunner.getInstance().restoreSnapshot(project, target);
        } else {
            DdevRunner.getInstance().deleteSnapshot(project, target);
        }
    }

    static @NotNull String formatEntry(@NotNull Snapshot snapshot) {
        final String label = Objects.requireNonNullElse(snapshot.displayLabel(), "");
        final String created = formatCreated(snapshot.created());
        return created == null ? label : label + " · " + created;
    }

    private static @Nullable String formatCreated(@Nullable String created) {
        if (created == null || created.isBlank()) {
            return null;
        }
        final Instant instant = parseInstant(created);
        if (instant == null) {
            return created;
        }
        return DISPLAY_DATE_FORMAT.format(instant.atZone(ZoneId.systemDefault()));
    }

    private static int compareCreatedDescending(@NotNull Snapshot first, @NotNull Snapshot second) {
        final String a = normalizeCreated(first.created());
        final String b = normalizeCreated(second.created());
        if (a == null && b == null) {
            return 0;
        }
        if (a == null) {
            return 1;
        }
        if (b == null) {
            return -1;
        }
        final Instant instantA = parseInstant(a);
        final Instant instantB = parseInstant(b);
        if (instantA != null && instantB != null) {
            return instantB.compareTo(instantA);
        }
        if (instantA != null) {
            return -1;
        }
        if (instantB != null) {
            return 1;
        }
        return b.compareTo(a);
    }

    private static @Nullable String normalizeCreated(@Nullable String created) {
        return created == null || created.isBlank() ? null : created;
    }

    private static @Nullable Instant parseInstant(@NotNull String value) {
        try {
            return OffsetDateTime.parse(value).toInstant();
        } catch (DateTimeParseException ignored) {
            return null;
        }
    }
}
