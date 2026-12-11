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
        private final @Nullable Consumer<ProcessHandler> processHandlerConsumer;
        private final boolean onlyAfterSuccessfulCompletion;
        private final @Nullable Runnable afterFailedCompletion;

        private RunOptions(@NotNull Builder builder) {
            this.commandLine = builder.commandLine;
            this.title = builder.title;
            this.standardInput = builder.standardInput;
            this.afterCompletion = builder.afterCompletion;
            this.processHandlerConsumer = builder.processHandlerConsumer;
            this.onlyAfterSuccessfulCompletion = builder.onlyAfterSuccessfulCompletion;
            this.afterFailedCompletion = builder.afterFailedCompletion;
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
            return this.standardInput;
        }

        public @Nullable Runnable afterCompletion() {
            return this.afterCompletion;
        }

        public @Nullable Consumer<ProcessHandler> processHandlerConsumer() {
            return this.processHandlerConsumer;
        }

        public boolean onlyAfterSuccessfulCompletion() {
            return this.onlyAfterSuccessfulCompletion;
        }

        public @Nullable Runnable afterFailedCompletion() {
            return this.afterFailedCompletion;
        }

        public static final class Builder {
            private final @NotNull GeneralCommandLine commandLine;
            private final @NotNull String title;
            private byte @Nullable [] standardInput;
            private @Nullable Runnable afterCompletion;
            private @Nullable Consumer<ProcessHandler> processHandlerConsumer;
            private boolean onlyAfterSuccessfulCompletion;
            private @Nullable Runnable afterFailedCompletion;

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
                this.onlyAfterSuccessfulCompletion = false;
                return this;
            }

            public @NotNull Builder onSuccess(@Nullable Runnable afterSuccessfulCompletion) {
                this.afterCompletion = afterSuccessfulCompletion;
                this.onlyAfterSuccessfulCompletion = true;
                return this;
            }

            public @NotNull Builder onFailure(@Nullable Runnable afterFailedCompletion) {
                this.afterFailedCompletion = afterFailedCompletion;
                this.onlyAfterSuccessfulCompletion = true;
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
