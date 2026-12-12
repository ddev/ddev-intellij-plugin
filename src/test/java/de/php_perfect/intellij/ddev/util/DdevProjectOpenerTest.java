package de.php_perfect.intellij.ddev.util;

import com.intellij.ide.impl.ProjectUtil;
import com.intellij.openapi.project.Project;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.nio.file.Path;

final class DdevProjectOpenerTest {
    @Test
    void opensProjectInCurrentAndNewWindow() {
        final Project current = Mockito.mock(Project.class);
        try (MockedStatic<ProjectUtil> projectUtil = Mockito.mockStatic(ProjectUtil.class)) {
            DdevProjectOpener.openInCurrentWindow("/projects/site", current);
            projectUtil.verify(() -> ProjectUtil.openOrImport(Path.of("/projects/site"), current, false));

            DdevProjectOpener.openInNewWindow("/projects/other");
            projectUtil.verify(() -> ProjectUtil.openOrImport(Path.of("/projects/other"), null, true));
        }
    }
}
