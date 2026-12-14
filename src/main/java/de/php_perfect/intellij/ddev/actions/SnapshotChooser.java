package de.php_perfect.intellij.ddev.actions;

import com.intellij.openapi.diagnostic.Logger;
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
    private static final Logger LOG = Logger.getInstance(SnapshotChooser.class);
    private static final DateTimeFormatter DISPLAY_DATE_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private static final Comparator<Snapshot> NEWEST_FIRST = Comparator.comparing(
            (Snapshot s) -> parseInstant(s.created()),
            Comparator.nullsLast(Comparator.reverseOrder())
    );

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
            LOG.warn("Failed to list DDEV snapshots: " + exception.getMessage());
            if (!project.isDisposed()) {
                DdevNotifier.getInstance(project).notifySnapshotListFailed();
            }
            return null;
        }
        return raw.stream()
                .filter(snapshot -> snapshot.restoreTarget() != null && !snapshot.restoreTarget().isBlank())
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
        if (target == null) {
            return;
        }
        final String display = Objects.requireNonNullElse(snapshot.displayLabel(), target);
        final String title = DdevIntegrationBundle.message("snapshot.restore.confirm.title");
        final String message = DdevIntegrationBundle.message("snapshot.restore.confirm.message", display);
        if (MessageDialogBuilder.yesNo(title, message).asWarning().ask(project)) {
            DdevRunner.getInstance().restoreSnapshot(project, target);
        }
    }

    static @NotNull String formatEntry(@NotNull Snapshot snapshot) {
        final String label = Objects.requireNonNullElse(snapshot.displayLabel(), "");
        final Instant created = parseInstant(snapshot.created());
        if (created == null) {
            return label;
        }
        return label + " · " + DISPLAY_DATE_FORMAT.format(created.atZone(ZoneId.systemDefault()));
    }

    private static @Nullable Instant parseInstant(@Nullable String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return OffsetDateTime.parse(value).toInstant();
        } catch (DateTimeParseException ignored) {
            return null;
        }
    }
}
