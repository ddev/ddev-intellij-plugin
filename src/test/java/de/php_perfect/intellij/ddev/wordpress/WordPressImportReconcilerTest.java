package de.php_perfect.intellij.ddev.wordpress;

import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.execution.process.ProcessOutput;
import com.intellij.openapi.project.Project;
import de.php_perfect.intellij.ddev.cmd.CommandFailedException;
import de.php_perfect.intellij.ddev.cmd.ProcessExecutor;
import de.php_perfect.intellij.ddev.cmd.Runner;
import de.php_perfect.intellij.ddev.settings.DdevSettingsState;
import org.mockito.ArgumentCaptor;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

final class WordPressImportReconcilerTest {
    @Test
    void leavesOtherPortsOnTheSameHostAlone() {
        assertThat(apply("https://example.com", "https://local.ddev.site:8443",
                "https://example.com/foo https://example.com:9000/api //example.com:9000/api"))
                .isEqualTo("https://local.ddev.site:8443/foo https://example.com:9000/api //example.com:9000/api");
    }

    @Test
    void detectsPrefixOnlyForAWordPressTableSetAndPrefersRootOnMultisite() {
        assertThat(WordPressImportReconciler.detectPrefix(List.of(
                "client_options", "client_posts", "client_users"))).isEqualTo("client_");
        assertThat(WordPressImportReconciler.detectPrefix(List.of(
                "wp_2_options", "wp_2_posts", "wp_options", "wp_posts"))).isEqualTo("wp_");
        assertThat(WordPressImportReconciler.detectPrefix(List.of("application_options"))).isNull();
    }

    @Test
    void buildsAtomicPrefixMigrationTouchingOnlyPrefixScopedKeys() {
        final String sql = WordPressImportReconciler.buildPrefixRenameSql(
                List.of("client_posts", "client_options", "client_usermeta", "unrelated"), "client_", "wp_");
        assertThat(sql)
                .contains("RENAME TABLE `client_options` TO `wp_options`, `client_posts` TO `wp_posts`, `client_usermeta` TO `wp_usermeta`;")
                .doesNotContain("unrelated")
                .contains("START TRANSACTION;")
                .contains("UPDATE `wp_options` SET option_name='wp_user_roles' WHERE option_name='client_user_roles';")
                .doesNotContain("LEFT(option_name")
                .contains("WHERE meta_key IN ('client_capabilities'")
                .contains("COMMIT;");

        final String withoutUsermeta = WordPressImportReconciler.buildPrefixRenameSql(
                List.of("client_posts", "client_options"), "client_", "wp_");
        assertThat(withoutUsermeta).doesNotContain("usermeta");
    }

    @Test
    void buildsPrefixMigrationIncludingMultisiteSubSiteRoleAndUsermetaKeys() {
        final String sql = WordPressImportReconciler.buildPrefixRenameSql(
                List.of("old_options", "old_posts", "old_usermeta", "old_2_options", "old_2_posts", "old_10_options"),
                "old_", "wp_");
        assertThat(sql)
                .contains("UPDATE `wp_options` SET option_name='wp_user_roles' WHERE option_name='old_user_roles';")
                .contains("UPDATE `wp_2_options` SET option_name='wp_2_user_roles' WHERE option_name='old_2_user_roles';")
                .contains("UPDATE `wp_10_options` SET option_name='wp_10_user_roles' WHERE option_name='old_10_user_roles';")
                .contains("'old_2_capabilities'", "'old_2_user_level'", "'old_10_capabilities'");
    }

    @Test
    void rejectsUnsafePrefixes() {
        final List<String> tables = List.of("wp_options");
        assertThatThrownBy(() -> WordPressImportReconciler.buildPrefixRenameSql(
                tables, "wp_; DROP TABLE users", "wp_"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void replacesCompleteOriginsButNeverTheBareHostname() {
        assertThat(apply("https://example.com/", "https://example.ddev.site/", """
                https://example.com/a http://example.com //example.com/b
                https:\\/\\/example.com\\/c \\/\\/example.com
                mail@example.com https://example.com.au https://example.community https://www.example.com
                see https://example.com.
                """)).isEqualTo("""
                https://example.ddev.site/a https://example.ddev.site //example.ddev.site/b
                https:\\/\\/example.ddev.site\\/c \\/\\/example.ddev.site
                mail@example.com https://example.com.au https://example.community https://www.example.com
                see https://example.ddev.site.
                """);
    }

    @Test
    void neverRewritesATargetOriginThatStartsWithTheSourceHost() {
        assertThat(apply("http://acme", "https://acme.ddev.site", "http://acme/x //acme https:\\/\\/acme"))
                .isEqualTo("https://acme.ddev.site/x //acme.ddev.site https:\\/\\/acme.ddev.site");
    }

    @Test
    void matchesTheSiteUrlPathOnlyAsACompleteSegment() {
        assertThat(apply("https://example.com/blog", "https://example.ddev.site",
                "https://example.com/blog/post https://example.com/blogger https:\\/\\/example.com\\/blog"))
                .isEqualTo("https://example.ddev.site/post https://example.com/blogger https:\\/\\/example.ddev.site");
    }

    @Test
    void preservesSubdirectorySegmentAndRewritesHomeUrlOnSubdirectoryInstall() {
        final String base = WordPressImportReconciler.resolveSourceUrlFromRows(
                "siteurl\thttps://prod.example.com/wp\nhome\thttps://prod.example.com\n");
        assertThat(base).isEqualTo("https://prod.example.com");
        assertThat(apply(base, "https://local.ddev.site",
                "home=https://prod.example.com siteurl=https://prod.example.com/wp link=https://prod.example.com/about"))
                .isEqualTo("home=https://local.ddev.site siteurl=https://local.ddev.site/wp link=https://local.ddev.site/about");
    }

    /**
     * Applies the generated WP-CLI passes in order with Java's regex engine, which shares PCRE's
     * syntax for every construct the patterns use.
     */
    private static String apply(String siteUrl, String targetUrl, String content) {
        String result = content;
        for (List<String> command : WordPressImportReconciler.buildSearchReplaceCommands(siteUrl, targetUrl)) {
            assertThat(command).startsWith("wp", "search-replace").contains("--regex", "--skip-columns=guid");
            result = result.replaceAll(command.get(2), command.get(3).replace("${1}", "$1"));
        }
        return result;
    }

    @Test
    void readsEvaluatedPrefixAndRejectsUnusableOutput() throws Exception {
        final ProcessExecutor executor = mock(ProcessExecutor.class);
        when(executor.executeCommandLine(any(), anyInt(), eq(false)))
                .thenReturn(new ProcessOutput("client_\n", "", 0, false, false))
                .thenReturn(new ProcessOutput("unexpected output\nclient_", "", 0, false, false))
                .thenReturn(new ProcessOutput("partial_", "", 0, false, true))
                .thenReturn(new ProcessOutput("", "config error", 1, false, false));
        try (var service = mockStatic(ProcessExecutor.class)) {
            service.when(ProcessExecutor::getInstance).thenReturn(executor);
            final Project project = mock(Project.class);
            assertThat(WordPressImportReconciler.configuredPrefix(project, "/custom/ddev", "/project"))
                    .isEqualTo("client_");
            for (int attempt = 0; attempt < 3; attempt++) {
                assertThatThrownBy(() -> WordPressImportReconciler.configuredPrefix(project, "/custom/ddev", "/project"))
                        .isInstanceOf(CommandFailedException.class);
            }
            final var command = ArgumentCaptor.forClass(GeneralCommandLine.class);
            verify(executor, times(4)).executeCommandLine(command.capture(), anyInt(), eq(false));
            assertThat(command.getValue().getExePath()).isEqualTo("/custom/ddev");
            assertThat(command.getValue().getParametersList().getList().get(1))
                    .contains("after_wp_config_load", "$GLOBALS['table_prefix']");
        }
    }

    @Test
    void preservesMatchingCustomPrefixAndMigratesOnlyToTheConfiguredPrefix() {
        final Project project = mock(Project.class);
        final DdevSettingsState settings = new DdevSettingsState();
        settings.wordpressTablePrefixImportPolicy = "Always";
        final Runner runner = mock(Runner.class);
        when(project.getService(DdevSettingsState.class)).thenReturn(settings);
        when(project.getService(Runner.class)).thenReturn(runner);
        final List<String> tables = List.of("client_options", "client_posts", "client_users", "client_usermeta");
        final String url = "https://local.ddev.site";
        final WordPressImportReconciler.Target target = new WordPressImportReconciler.Target(project, "ddev", "/project");
        WordPressImportReconciler.reconcileOnEdt(target, tables, "client_", "client_", url, url);
        final var command = ArgumentCaptor.forClass(GeneralCommandLine.class);
        verify(runner).runOnSuccess(command.capture(), anyString(), isNull());
        assertThat(command.getValue().getParametersList().getList()).containsExactly("wp", "rewrite", "flush");

        clearInvocations(runner);
        WordPressImportReconciler.reconcileOnEdt(target, tables, "client_", "site_", url, url);
        verify(runner).runOnSuccess(command.capture(), anyString(), any(Runnable.class));
        assertThat(command.getValue().getParametersList().getList().getLast())
                .contains("RENAME TABLE `client_options` TO `site_options`").doesNotContain("`wp_");

        clearInvocations(runner);
        settings.wordpressTablePrefixImportPolicy = "Never";
        WordPressImportReconciler.reconcileOnEdt(target, tables, "client_", "site_", url, url);
        verifyNoInteractions(runner);
    }

    @Test
    void reconcilesUrlsAccordingToPolicyAndPersistsChoices() {
        final Project project = mock(Project.class);
        final DdevSettingsState settings = new DdevSettingsState();
        final Runner runner = mock(Runner.class);
        when(project.getService(DdevSettingsState.class)).thenReturn(settings);
        when(project.getService(Runner.class)).thenReturn(runner);

        final List<String> executed = new java.util.ArrayList<>();
        doAnswer(inv -> {
            final GeneralCommandLine cmd = inv.getArgument(0);
            executed.add(cmd.getCommandLineString());
            final Runnable next = inv.getArgument(2);
            if (next != null) {
                next.run();
            }
            return null;
        }).when(runner).runOnSuccess(any(), anyString(), any());

        final WordPressImportReconciler.Target target = new WordPressImportReconciler.Target(project, "ddev", "/project");
        settings.wordpressUrlImportPolicy = "Always";
        WordPressImportReconciler.reconcileOnEdt(target, List.of("wp_options", "wp_posts"),
                "wp_", "wp_", "https://prod.example.com", "https://local.ddev.site");
        assertThat(executed).hasSize(3);
        assertThat(executed.get(0)).contains("wp search-replace");
        assertThat(executed.get(1)).contains("wp search-replace");
        assertThat(executed.get(2)).isEqualTo("ddev wp rewrite flush");

        executed.clear();
        settings.wordpressUrlImportPolicy = "Never";
        WordPressImportReconciler.reconcileOnEdt(target, List.of("wp_options", "wp_posts"),
                "wp_", "wp_", "https://prod.example.com", "https://local.ddev.site");
        assertThat(executed).containsExactly("ddev wp rewrite flush");

        WordPressImportReconciler.persistPolicyChoice(settings, 2, true);
        assertThat(settings.wordpressTablePrefixImportPolicy).isEqualTo("Always");
        WordPressImportReconciler.persistPolicyChoice(settings, 3, true);
        assertThat(settings.wordpressTablePrefixImportPolicy).isEqualTo("Never");
        WordPressImportReconciler.persistPolicyChoice(settings, 2, false);
        assertThat(settings.wordpressUrlImportPolicy).isEqualTo("Always");
        WordPressImportReconciler.persistPolicyChoice(settings, 3, false);
        assertThat(settings.wordpressUrlImportPolicy).isEqualTo("Never");
        WordPressImportReconciler.persistPolicyChoice(settings, 1, false);
        assertThat(settings.wordpressUrlImportPolicy).isEqualTo("Never");
    }

    @Test
    void skipsUnrelatedInstallationsWhenChoosingATablePrefix() {
        assertThat(WordPressImportReconciler.detectPrefix(List.of(
                "wp_options", "wp_posts", "client_options", "client_posts"))).isNull();
    }

    @Test
    void preservesOriginsInUserInfo() {
        assertThat(apply("https://example.com", "https://local.ddev.site", "https://example.com@other.test"))
                .isEqualTo("https://example.com@other.test");
    }

    @Test
    void confinesBothUrlReplacementPassesToTheWordPressInstallation() {
        final var commands = WordPressImportReconciler.buildSearchReplaceCommands(
                "https://source.example.test", "https://target.example.test");
        assertThat(commands).hasSize(2).allSatisfy(command ->
                assertThat(command).contains("--all-tables-with-prefix").doesNotContain("--all-tables"));
    }

    @Test
    void skipsBroadRewriteForTwoOverlappingWordPressInstallations() {
        final Project project = mock(Project.class);
        final DdevSettingsState settings = new DdevSettingsState();
        settings.wordpressUrlImportPolicy = "Always";
        final Runner runner = mock(Runner.class);
        when(project.getService(DdevSettingsState.class)).thenReturn(settings);
        when(project.getService(Runner.class)).thenReturn(runner);
        final List<String> tables = List.of("wp_options", "wp_posts", "wp_stage_options", "wp_stage_posts");
        assertThat(WordPressImportReconciler.detectPrefix(tables)).isNull();
        final var target = new WordPressImportReconciler.Target(project, "ddev", "/project");
        WordPressImportReconciler.reconcileOnEdt(target, tables, "wp_", "wp_",
                "https://prod.example.com", "https://local.ddev.site");
        verifyNoInteractions(runner);
        assertThat(WordPressImportReconciler.selectPrefix(tables, "wp_stage_")).isEqualTo("wp_stage_");
        assertThat(WordPressImportReconciler.selectPrefix(List.of(
                "wp_options", "wp_posts", "wp_2_options", "wp_2_posts"), "wp_")).isEqualTo("wp_");
        assertThat(WordPressImportReconciler.selectPrefix(List.of(
                "client_options", "client_posts", "wp_other"), "wp_")).isNull();
    }
}
