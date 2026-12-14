package de.php_perfect.intellij.ddev.util;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.io.FileUtil;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mockito;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

final class DdevProjectRootTest {
    @TempDir
    private Path temp;

    @Test
    void findsTheDdevProjectEnclosingASubfolder() throws Exception {
        final Path projectRoot = this.temp.resolve("site");
        Files.createDirectories(projectRoot.resolve(".ddev"));
        Files.writeString(projectRoot.resolve(".ddev/config.yaml"), "name: site\n");
        final Path theme = Files.createDirectories(projectRoot.resolve("web/wp-content/themes/custom"));

        final String expectedRoot = FileUtil.toSystemIndependentName(projectRoot.toString());
        assertThat(DdevProjectRoot.find(theme.toString())).isEqualTo(expectedRoot);
        assertThat(DdevProjectRoot.find(projectRoot.toString())).isEqualTo(expectedRoot);
    }

    @Test
    void keepsTheBasePathOutsideOfADdevProject() throws Exception {
        final Path folder = Files.createDirectories(this.temp.resolve("plain/folder"));
        // A .ddev directory without config.yaml is not a project.
        Files.createDirectories(this.temp.resolve("plain/.ddev"));

        assertThat(DdevProjectRoot.find(folder.toString()))
                .isEqualTo(FileUtil.toSystemIndependentName(folder.toString()));
    }

    @Test
    void handlesNullBlankAndInvalidPaths() {
        final Project project = Mockito.mock(Project.class);
        Mockito.when(project.getBasePath()).thenReturn(null);
        assertThat(DdevProjectRoot.of(project)).isNull();

        assertThat(DdevProjectRoot.find("")).isEmpty();
        assertThat(DdevProjectRoot.find("   ")).isEqualTo("   ");
        assertThat(DdevProjectRoot.find("bad\0path")).isEqualTo("bad\0path");
    }
}
