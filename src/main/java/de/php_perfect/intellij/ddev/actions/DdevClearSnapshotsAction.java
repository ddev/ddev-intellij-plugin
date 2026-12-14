package de.php_perfect.intellij.ddev.actions;

import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.progress.Task;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.MessageDialogBuilder;
import com.intellij.openapi.ui.Messages;
import de.php_perfect.intellij.ddev.DdevIntegrationBundle;
import de.php_perfect.intellij.ddev.cmd.DdevRunner;
import de.php_perfect.intellij.ddev.cmd.Snapshot;
import de.php_perfect.intellij.ddev.state.DdevStateManager;
import de.php_perfect.intellij.ddev.state.State;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;

public final class DdevClearSnapshotsAction extends DdevRunAction {
    @Override
    protected void run(@NotNull Project project) {
        final String binary = DdevStateManager.getInstance(project).getState().getDdevBinary();
        if (binary == null || binary.isBlank()) {
            return;
        }
        final String title = DdevIntegrationBundle.message("dialog.clearSnapshots.title");
        new Task.Backgroundable(project, DdevIntegrationBundle.message("snapshot.loading"), true) {
            private @Nullable List<Snapshot> localSnapshots;

            @Override
            public void run(@NotNull ProgressIndicator indicator) {
                final List<Snapshot> all = SnapshotChooser.listRawSnapshots(project, binary);
                if (all != null) {
                    this.localSnapshots = all.stream()
                            .filter(snapshot -> snapshot != null && snapshot.isLocal())
                            .toList();
                }
            }

            @Override
            public void onSuccess() {
                if (project.isDisposed() || this.localSnapshots == null) {
                    return;
                }
                confirmAndClear(project, this.localSnapshots, title);
            }
        }.queue();
    }

    private static void confirmAndClear(@NotNull Project project, @NotNull List<Snapshot> localSnapshots,
                                        @NotNull String title) {
        if (localSnapshots.isEmpty()) {
            Messages.showInfoMessage(project, DdevIntegrationBundle.message("snapshot.none.message"), title);
            return;
        }
        if (localSnapshots.stream().anyMatch(snapshot -> !snapshot.hasUsableName())) {
            Messages.showErrorDialog(project, DdevIntegrationBundle.message("dialog.clearSnapshots.unsafe.message"), title);
            return;
        }
        final String message = DdevIntegrationBundle.message("dialog.clearSnapshots.message");
        if (MessageDialogBuilder.yesNo(title, message).ask(project)) {
            DdevRunner.getInstance().clearSnapshots(project);
        }
    }

    @Override
    protected boolean isActive(@NotNull Project project) {
        final State state = DdevStateManager.getInstance(project).getState();

        return state.isAvailable() && state.isConfigured();
    }
}
