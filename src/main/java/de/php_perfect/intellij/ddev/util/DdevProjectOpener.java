package de.php_perfect.intellij.ddev.util;

import com.intellij.ide.impl.ProjectUtil;
import com.intellij.openapi.project.Project;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;

/**
 * Opens a directory as an IDE project.
 */
public final class DdevProjectOpener {
    private DdevProjectOpener() {
    }

    public static void openInCurrentWindow(@NotNull String path, @Nullable Project projectToClose) {
        ProjectUtil.openOrImport(Path.of(path), projectToClose, false);
    }

    public static void openInNewWindow(@NotNull String path) {
        ProjectUtil.openOrImport(Path.of(path), null, true);
    }
}
