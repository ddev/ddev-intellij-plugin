package de.php_perfect.intellij.ddev.actions;

import com.intellij.openapi.Disposable;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Disposer;
import com.intellij.testFramework.ServiceContainerUtil;
import de.php_perfect.intellij.ddev.cmd.Description;
import de.php_perfect.intellij.ddev.state.DdevStateManager;
import de.php_perfect.intellij.ddev.state.State;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.mockito.Mockito;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

public final class DdevStateStub {
    private DdevStateStub() {
    }

    public static Path configure(Project project, Disposable disposable) throws IOException {
        install(project, disposable, true, true, Description.Status.RUNNING);
        return writeConfig(project, disposable);
    }

    public static Path writeConfig(Project project, Disposable disposable) throws IOException {
        final Path directory = Files.createDirectories(Path.of(project.getBasePath(), ".ddev"));
        final Path config = directory.resolve("config.yaml");
        Disposer.register(disposable, () -> {
            try {
                Files.deleteIfExists(config);
                Files.deleteIfExists(directory.resolve("config.local.yaml"));
            } catch (IOException error) {
                throw new UncheckedIOException(error);
            }
        });
        return Files.writeString(config, "name: example\n");
    }

    // A null status means DDEV reported no description.
    public static @NotNull DdevStateManager install(@NotNull Project project, @NotNull Disposable disposable,
                                                    boolean available, boolean configured,
                                                    @Nullable Description.Status status) {
        final State state = Mockito.mock(State.class);
        Mockito.when(state.isAvailable()).thenReturn(available);
        Mockito.when(state.isConfigured()).thenReturn(configured);
        Mockito.when(state.getDdevBinary()).thenReturn("ddev");
        Mockito.when(state.getDescription()).thenReturn(status == null ? null : Description.builder().status(status).build());

        final DdevStateManager manager = Mockito.mock(DdevStateManager.class);
        Mockito.when(manager.getState()).thenReturn(state);

        return install(project, disposable, manager);
    }

    public static @NotNull DdevStateManager install(@NotNull Project project, @NotNull Disposable disposable,
                                                    @NotNull DdevStateManager manager) {
        ServiceContainerUtil.replaceService(project, DdevStateManager.class, manager, disposable);

        return manager;
    }
}
