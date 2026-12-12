package de.php_perfect.intellij.ddev.cmd;

import com.intellij.openapi.project.Project;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

public final class MockBinaryLocator implements BinaryLocator {
    @Override
    public @Nullable String findInPath(@NotNull Project project) {
        return null;
    }
}
