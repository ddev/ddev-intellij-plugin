package de.php_perfect.intellij.ddev.util;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Key;
import com.intellij.openapi.util.io.FileUtil;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mockito;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

final class DdevProjectRootTest {
    @TempDir
    private Path temp;

    @Test
    void findsTheDdevProjectEnclosingASubfolderWithSystemIndependentSlashes() throws Exception {
        final Path projectRoot = this.temp.resolve("site");
        Files.createDirectories(projectRoot.resolve(".ddev"));
        Files.writeString(projectRoot.resolve(".ddev/config.yaml"), "name: site\n");
        final Path theme = Files.createDirectories(projectRoot.resolve("web/wp-content/themes/custom"));
        final String expectedRoot = FileUtil.toSystemIndependentName(projectRoot.toString());

        assertThat(DdevProjectRoot.find(theme.toString())).isEqualTo(expectedRoot).doesNotContain("\\");
        assertThat(DdevProjectRoot.find(projectRoot.toString())).isEqualTo(expectedRoot).doesNotContain("\\");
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
    @SuppressWarnings("unchecked")
    void cachesResolvedRootPerProjectUntilInvalidated() throws Exception {
        final Path projectRoot = this.temp.resolve("cached-site");
        final Path sub = Files.createDirectories(projectRoot.resolve("sub"));
        final Project project = Mockito.mock(Project.class);
        final Map<Key<?>, Object> userData = new HashMap<>();
        Mockito.when(project.getBasePath()).thenReturn(FileUtil.toSystemIndependentName(sub.toString()));
        Mockito.when(project.getUserData(Mockito.any(Key.class)))
                .thenAnswer(inv -> userData.get(inv.getArgument(0)));
        Mockito.doAnswer(inv -> {
            userData.put(inv.getArgument(0), inv.getArgument(1));
            return null;
        }).when(project).putUserData(Mockito.any(Key.class), Mockito.any());

        final String expectedSub = FileUtil.toSystemIndependentName(sub.toString());
        assertThat(DdevProjectRoot.of(project)).isEqualTo(expectedSub);

        // Creating .ddev/config.yaml is served from cache until invalidated
        Files.createDirectories(projectRoot.resolve(".ddev"));
        Files.writeString(projectRoot.resolve(".ddev/config.yaml"), "name: cached\n");
        assertThat(DdevProjectRoot.of(project)).isEqualTo(expectedSub);

        DdevProjectRoot.invalidate(project);
        assertThat(DdevProjectRoot.of(project))
                .isEqualTo(FileUtil.toSystemIndependentName(projectRoot.toString()));
    }

    @Test
    @SuppressWarnings("unchecked")
    void refreshUpdatesCachedRootAtomically() throws Exception {
        final Path projectRoot = this.temp.resolve("refreshed-site");
        final Path sub = Files.createDirectories(projectRoot.resolve("sub"));
        final Project project = Mockito.mock(Project.class);
        final Map<Key<?>, Object> userData = new HashMap<>();
        Mockito.when(project.getBasePath()).thenReturn(FileUtil.toSystemIndependentName(sub.toString()));
        Mockito.when(project.getUserData(Mockito.any(Key.class)))
                .thenAnswer(inv -> userData.get(inv.getArgument(0)));
        Mockito.doAnswer(inv -> {
            userData.put(inv.getArgument(0), inv.getArgument(1));
            return null;
        }).when(project).putUserData(Mockito.any(Key.class), Mockito.any());

        final String expectedSub = FileUtil.toSystemIndependentName(sub.toString());
        assertThat(DdevProjectRoot.of(project)).isEqualTo(expectedSub);

        Files.createDirectories(projectRoot.resolve(".ddev"));
        Files.writeString(projectRoot.resolve(".ddev/config.yaml"), "name: refreshed\n");
        assertThat(DdevProjectRoot.of(project)).isEqualTo(expectedSub);

        final String expectedRoot = FileUtil.toSystemIndependentName(projectRoot.toString());
        assertThat(DdevProjectRoot.refresh(project)).isEqualTo(expectedRoot);
        assertThat(DdevProjectRoot.of(project)).isEqualTo(expectedRoot);

        // Creating a nested .ddev/config.yaml inside sub overrides the cached ancestor root on refresh.
        Files.createDirectories(sub.resolve(".ddev"));
        Files.writeString(sub.resolve(".ddev/config.yaml"), "name: sub-site\n");
        assertThat(DdevProjectRoot.refresh(project)).isEqualTo(expectedSub);
        assertThat(DdevProjectRoot.of(project)).isEqualTo(expectedSub);
    }

    @Test
    @SuppressWarnings("unchecked")
    void handlesNullBlankInvalidAndChangedProjectBasePaths() {
        final Project project = Mockito.mock(Project.class);
        final Map<Key<?>, Object> userData = new HashMap<>();
        Mockito.when(project.getUserData(Mockito.any(Key.class)))
                .thenAnswer(inv -> userData.get(inv.getArgument(0)));
        Mockito.doAnswer(inv -> {
            userData.put(inv.getArgument(0), inv.getArgument(1));
            return null;
        }).when(project).putUserData(Mockito.any(Key.class), Mockito.any());

        Mockito.when(project.getBasePath()).thenReturn(null);
        assertThat(DdevProjectRoot.of(project)).isNull();
        assertThat(DdevProjectRoot.refresh(project)).isNull();

        Mockito.when(project.getBasePath()).thenReturn("");
        assertThat(DdevProjectRoot.refresh(project)).isEmpty();
        assertThat(DdevProjectRoot.refresh(project)).isEmpty();

        Mockito.when(project.getBasePath()).thenReturn("bad\0path");
        assertThat(DdevProjectRoot.of(project)).isEqualTo("bad\0path");
        assertThat(DdevProjectRoot.refresh(project)).isEqualTo("bad\0path");
    }

    @Test
    void handlesBlankAndInvalidPathsWithoutWalkingCwd() {
        assertThat(DdevProjectRoot.find("")).isEmpty();
        assertThat(DdevProjectRoot.find("   ")).isEqualTo("   ");
        assertThat(DdevProjectRoot.find("bad\0path")).isEqualTo("bad\0path");
    }
}
