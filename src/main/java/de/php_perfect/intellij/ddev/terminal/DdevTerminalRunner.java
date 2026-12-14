package de.php_perfect.intellij.ddev.terminal;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.NlsContexts;
import de.php_perfect.intellij.ddev.state.DdevStateManager;
import de.php_perfect.intellij.ddev.state.State;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;

public final class DdevTerminalRunner extends PlatformTerminalRunner {
    private final @NotNull List<String> ddevArguments;
    private final @NotNull @NlsContexts.TabTitle String tabTitle;

    public DdevTerminalRunner(@NotNull Project project) {
        this(project, List.of("ssh"), "DDEV Web Container");
    }

    public DdevTerminalRunner(@NotNull Project project, @NotNull List<String> ddevArguments,
                              @NotNull @NlsContexts.TabTitle String tabTitle) {
        super(project);
        this.ddevArguments = List.copyOf(ddevArguments);
        this.tabTitle = tabTitle;
    }

    @Override
    protected @NotNull List<String> createSessionCommand() throws ExecutionException {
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
    public @NlsContexts.TabTitle String getDefaultTabTitle() {
        return this.tabTitle;
    }

    @Override
    public boolean isTerminalSessionPersistent() {
        return false;
    }
}
