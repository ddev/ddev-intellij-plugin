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
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * Lets the user pick one of the project's database snapshots to restore.
 */
public final class SnapshotChooser {
    private static final DateTimeFormatter DISPLAY_DATE_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private static final Comparator<Snapshot> NEWEST_FIRST = Comparator
            .comparing((Snapshot s) -> parseInstant(s.created()), Comparator.nullsLast(Comparator.reverseOrder()))
            .thenComparing(s -> normalizeCreated(s.created()), Comparator.nullsLast(Comparator.reverseOrder()));

    private SnapshotChooser() {
    }

    public static void restore(@NotNull Project project, @NotNull String binary) {
        final String title = DdevIntegrationBundle.message("snapshot.restore.popupTitle");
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
                showChoices(project, this.snapshots, title);
            }
        }.queue();
    }

    static @Nullable List<Snapshot> loadSnapshots(@NotNull Project project, @NotNull String binary) {
        final List<Snapshot> raw;
        try {
            raw = Ddev.getInstance().listSnapshots(binary, project);
        } catch (CommandFailedException exception) {
            if (!project.isDisposed()) {
                DdevNotifier.getInstance(project).notifySnapshotListFailed();
            }
            return null;
        }
        return raw.stream()
                .filter(snapshot -> snapshot != null && snapshot.hasUsableRestoreTarget())
                .sorted(NEWEST_FIRST)
                .toList();
    }

    private static void showChoices(@NotNull Project project, @NotNull List<Snapshot> snapshots, @NotNull String title) {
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
                        this.setText(snapshot == null ? "" : formatEntry(snapshot));
                    }
                })
                .setNamerForFiltering(snapshot -> Objects.requireNonNullElse(snapshot.displayLabel(), ""))
                .setFilterAlwaysVisible(true)
                .setItemChosenCallback(snapshot -> confirmRestore(project, snapshot))
                .createPopup()
                .showCenteredInCurrentWindow(project);
    }

    private static void confirmRestore(@NotNull Project project, @NotNull Snapshot snapshot) {
        final String target = snapshot.restoreTarget();
        if (!snapshot.hasUsableRestoreTarget() || target == null) {
            return;
        }
        final String display = Objects.requireNonNullElse(snapshot.displayLabel(), target);
        final String title = DdevIntegrationBundle.message("snapshot.restore.confirm.title");
        final String message = DdevIntegrationBundle.message("snapshot.restore.confirm.message", display);
        if (MessageDialogBuilder.yesNo(title, message).ask(project)) {
            DdevRunner.getInstance().restoreSnapshot(project, target);
        }
    }

    static @NotNull String formatEntry(@NotNull Snapshot snapshot) {
        final String label = Objects.requireNonNullElse(snapshot.displayLabel(), "");
        final String created = formatCreated(snapshot.created());
        return created == null ? label : label + " · " + created;
    }

    private static @Nullable String formatCreated(@Nullable String created) {
        final String normalized = normalizeCreated(created);
        if (normalized == null) {
            return null;
        }
        final Instant instant = parseInstant(normalized);
        return instant == null ? normalized : DISPLAY_DATE_FORMAT.format(instant.atZone(ZoneId.systemDefault()));
    }

    private static @Nullable String normalizeCreated(@Nullable String created) {
        return created == null || created.isBlank() ? null : created;
    }

    private static @Nullable Instant parseInstant(@Nullable String value) {
        final String normalized = normalizeCreated(value);
        if (normalized == null) {
            return null;
        }
        try {
            return OffsetDateTime.parse(normalized).toInstant();
        } catch (DateTimeParseException ignored) {
            return null;
        }
    }
}
