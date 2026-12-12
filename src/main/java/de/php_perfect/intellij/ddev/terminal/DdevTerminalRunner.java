package de.php_perfect.intellij.ddev.terminal;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.NlsContexts;
import de.php_perfect.intellij.ddev.state.DdevStateManager;
import de.php_perfect.intellij.ddev.state.State;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.function.BooleanSupplier;

public final class DdevTerminalRunner extends PlatformTerminalRunner {
    private final @NotNull List<String> ddevArguments;
    private final @NotNull @NlsContexts.TabTitle String tabTitle;
    private final @Nullable String workingDirectory;
    // Set when the tab runs a plain command instead of the DDEV binary.
    private final @Nullable List<String> command;
    private final @NotNull BooleanSupplier available;

    public DdevTerminalRunner(@NotNull Project project) {
        this(project, List.of("ssh"), "DDEV Web Container", null);
    }

    public DdevTerminalRunner(@NotNull Project project, @NotNull List<String> ddevArguments,
                              @NotNull @NlsContexts.TabTitle String tabTitle) {
        this(project, ddevArguments, tabTitle, null);
    }

    public DdevTerminalRunner(@NotNull Project project, @NotNull List<String> ddevArguments,
                              @NotNull @NlsContexts.TabTitle String tabTitle, @Nullable String workingDirectory) {
        this(project, ddevArguments, tabTitle, workingDirectory, null, () -> true);
    }

    private DdevTerminalRunner(@NotNull Project project, @NotNull List<String> ddevArguments,
                               @NotNull @NlsContexts.TabTitle String tabTitle, @Nullable String workingDirectory,
                               @Nullable List<String> command, @NotNull BooleanSupplier available) {
        super(project);
        this.ddevArguments = List.copyOf(ddevArguments);
        this.tabTitle = tabTitle;
        this.workingDirectory = workingDirectory;
        this.command = command;
        this.available = available;
    }

    public static @NotNull DdevTerminalRunner forSession(@NotNull Project project, @NotNull List<String> arguments,
                                                         @NotNull @NlsContexts.TabTitle String title,
                                                         @NotNull BooleanSupplier available) {
        return new DdevTerminalRunner(project, arguments, title, null, null, available);
    }

    public static @NotNull DdevTerminalRunner forCommand(@NotNull Project project, @NotNull List<String> command,
                                                         @NotNull @NlsContexts.TabTitle String tabTitle,
                                                         @Nullable String workingDirectory) {
        return new DdevTerminalRunner(project, List.of(), tabTitle, workingDirectory, List.copyOf(command), () -> true);
    }

    @Override
    protected @NotNull List<String> createSessionCommand() throws ExecutionException {
        if (this.myProject.isDisposed() || !this.available.getAsBoolean()) {
            throw new ExecutionException("The selected DDEV terminal is no longer available", null);
        }
        if (this.command != null) {
            if (this.command.isEmpty() || this.command.getFirst().isBlank()) {
                throw new ExecutionException("Missing terminal command", null);
            }
            return this.command;
        }

        final State ddevState = DdevStateManager.getInstance(this.myProject).getState();

        final String binary = ddevState.getDdevBinary();
        if (!ddevState.isAvailable() || binary == null || binary.isBlank()) {
            throw new ExecutionException("DDEV not installed", null);
        }

        final List<String> fullCommand = new ArrayList<>(1 + this.ddevArguments.size());
        fullCommand.add(binary);
        fullCommand.addAll(this.ddevArguments);
        return List.copyOf(fullCommand);
    }

    @Override
    protected @Nullable String getWorkingDirectory() {
        return this.workingDirectory != null ? this.workingDirectory : super.getWorkingDirectory();
    }

    @Override
    public @NlsContexts.TabTitle String getDefaultTabTitle() {
        return this.tabTitle;
    }

    @Override
    public boolean isTerminalSessionPersistent() {
        return false;
    }
}
