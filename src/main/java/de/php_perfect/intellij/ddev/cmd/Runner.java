package de.php_perfect.intellij.ddev.cmd;

import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.execution.process.ProcessHandler;
import com.intellij.openapi.project.Project;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.function.Consumer;

public interface Runner {
    void run(@NotNull RunOptions options);

    default void run(@NotNull GeneralCommandLine commandLine, @NotNull String title) {
        this.run(RunOptions.of(commandLine, title));
    }

    default void run(@NotNull GeneralCommandLine commandLine, @NotNull String title, @Nullable Runnable afterCompletion) {
        this.run(RunOptions.builder(commandLine, title).afterCompletion(afterCompletion).build());
    }

    default void runOnSuccess(@NotNull GeneralCommandLine commandLine, @NotNull String title,
                              @Nullable Runnable afterSuccessfulCompletion) {
        this.run(RunOptions.builder(commandLine, title).onSuccess(afterSuccessfulCompletion).build());
    }

    default void runWithOutcome(@NotNull GeneralCommandLine commandLine, @NotNull String title,
                                @Nullable Runnable afterSuccessfulCompletion,
                                @Nullable Runnable afterFailedCompletion) {
        this.run(RunOptions.builder(commandLine, title)
                .onSuccess(afterSuccessfulCompletion)
                .onFailure(afterFailedCompletion)
                .build());
    }

    default void runWithOutcome(@NotNull GeneralCommandLine commandLine, @NotNull String title,
                                byte @Nullable [] standardInput,
                                @Nullable Runnable afterSuccessfulCompletion,
                                @Nullable Runnable afterFailedCompletion) {
        this.run(RunOptions.builder(commandLine, title)
                .standardInput(standardInput)
                .onSuccess(afterSuccessfulCompletion)
                .onFailure(afterFailedCompletion)
                .build());
    }

    default void run(@NotNull GeneralCommandLine commandLine, @NotNull String title, @Nullable Runnable afterCompletion,
                     @Nullable Consumer<ProcessHandler> processHandlerConsumer) {
        this.run(RunOptions.builder(commandLine, title)
                .afterCompletion(afterCompletion)
                .processHandlerConsumer(processHandlerConsumer)
                .build());
    }

    static Runner getInstance(@NotNull Project project) {
        return project.getService(Runner.class);
    }

    final class RunOptions {
        private final @NotNull GeneralCommandLine commandLine;
        private final @NotNull String title;
        private final byte @Nullable [] standardInput;
        private final @Nullable Runnable afterCompletion;
        private final @Nullable Runnable onSuccess;
        private final @Nullable Runnable onFailure;
        private final @Nullable Consumer<ProcessHandler> processHandlerConsumer;

        private RunOptions(@NotNull Builder builder) {
            this.commandLine = builder.commandLine;
            this.title = builder.title;
            this.standardInput = builder.standardInput == null ? null : builder.standardInput.clone();
            this.afterCompletion = builder.afterCompletion;
            this.onSuccess = builder.onSuccess;
            this.onFailure = builder.onFailure;
            this.processHandlerConsumer = builder.processHandlerConsumer;
        }

        public static @NotNull RunOptions of(@NotNull GeneralCommandLine commandLine, @NotNull String title) {
            return builder(commandLine, title).build();
        }

        public static @NotNull Builder builder(@NotNull GeneralCommandLine commandLine, @NotNull String title) {
            return new Builder(commandLine, title);
        }

        public @NotNull GeneralCommandLine commandLine() {
            return this.commandLine;
        }

        public @NotNull String title() {
            return this.title;
        }

        public byte @Nullable [] standardInput() {
            return this.standardInput == null ? null : this.standardInput.clone();
        }

        public @Nullable Runnable afterCompletion() {
            return this.afterCompletion;
        }

        public @Nullable Runnable onSuccess() {
            return this.onSuccess;
        }

        public @Nullable Runnable onFailure() {
            return this.onFailure;
        }

        public @Nullable Consumer<ProcessHandler> processHandlerConsumer() {
            return this.processHandlerConsumer;
        }

        public static final class Builder {
            private final @NotNull GeneralCommandLine commandLine;
            private final @NotNull String title;
            private byte @Nullable [] standardInput;
            private @Nullable Runnable afterCompletion;
            private @Nullable Runnable onSuccess;
            private @Nullable Runnable onFailure;
            private @Nullable Consumer<ProcessHandler> processHandlerConsumer;

            private Builder(@NotNull GeneralCommandLine commandLine, @NotNull String title) {
                this.commandLine = commandLine;
                this.title = title;
            }

            public @NotNull Builder standardInput(byte @Nullable [] standardInput) {
                this.standardInput = standardInput;
                return this;
            }

            public @NotNull Builder afterCompletion(@Nullable Runnable afterCompletion) {
                this.afterCompletion = afterCompletion;
                return this;
            }

            public @NotNull Builder onSuccess(@Nullable Runnable onSuccess) {
                this.onSuccess = onSuccess;
                return this;
            }

            public @NotNull Builder onFailure(@Nullable Runnable onFailure) {
                this.onFailure = onFailure;
                return this;
            }

            public @NotNull Builder processHandlerConsumer(@Nullable Consumer<ProcessHandler> processHandlerConsumer) {
                this.processHandlerConsumer = processHandlerConsumer;
                return this;
            }

            public @NotNull RunOptions build() {
                return new RunOptions(this);
            }
        }
    }
}
