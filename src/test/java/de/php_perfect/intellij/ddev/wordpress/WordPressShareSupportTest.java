package de.php_perfect.intellij.ddev.wordpress;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

final class WordPressShareSupportTest {
    @TempDir
    Path projectRoot;

    @Test
    void configuresAndRestoresShareWithoutDiscardingUnrelatedEdits() throws Exception {
        final Path config = this.projectRoot.resolve("wp-config.php");
        Files.writeString(config, """
                <?php
                define( 'WP_HOME', 'https://custom.example' );
                /* That's all, stop editing! */
                """);

        final WordPressShareSupport.Session session = WordPressShareSupport.start(
                this.projectRoot, "https://public.ngrok.app");

        assertThat(session).isNotNull();
        assertThat(config).content().contains(
                "define( 'WP_SHARED_URL', 'https://public.ngrok.app' );",
                "$_SERVER['HTTP_HOST']",
                "define( 'WP_SITEURL', WP_HOME . '/' );");
        final Path plugin = this.projectRoot.resolve("wp-content/mu-plugins/ddev-intellij-share.php");
        assertThat(plugin).content().contains("DDEV_HOSTNAME", "WP_SHARED_URL");

        Files.writeString(config, Files.readString(config) + "\ndefine( 'UNRELATED', true );\n");
        session.close();

        assertThat(config).content()
                .contains("define( 'WP_HOME', 'https://custom.example' );")
                .contains("define( 'UNRELATED', true );")
                .doesNotContain("WP_SHARED_URL", "WP_SITEURL");
        assertThat(plugin).doesNotExist();
    }

    @Test
    void neutralisesGuardedDdevDefinitionsWhileSharing() throws Exception {
        final Path config = this.projectRoot.resolve("wp-config-ddev.php");
        final String original = """
                <?php
                if (getenv('IS_DDEV_PROJECT') == 'true') {
                    defined('WP_HOME') || define('WP_HOME', 'https://local.ddev.site');
                    defined('WP_SITEURL') || define('WP_SITEURL', WP_HOME . "/");
                }
                """;
        Files.writeString(config, original);

        try (var session = WordPressShareSupport.start(this.projectRoot, "https://public.ngrok.app")) {
            assertThat(session).isNotNull();
            assertThat(config).content()
                    .doesNotContain("define('WP_HOME', 'https://local.ddev.site')")
                    .contains("define( 'WP_SHARED_URL', 'https://public.ngrok.app' );");
        }
        assertThat(config).hasContent(original);
    }

    @Test
    void ignoresProjectsWithoutAWordPressConfig() throws Exception {
        assertThat(WordPressShareSupport.start(this.projectRoot, "https://public.ngrok.app")).isNull();
    }

    @Test
    void restoresAnExistingPluginFile() throws Exception {
        Files.writeString(this.projectRoot.resolve("wp-config.php"), "<?php\n");
        final Path plugin = this.projectRoot.resolve("wp-content/mu-plugins/ddev-intellij-share.php");
        Files.createDirectories(plugin.getParent());
        Files.writeString(plugin, "existing");

        final WordPressShareSupport.Session session = WordPressShareSupport.start(
                this.projectRoot, "https://public.ngrok.app");
        session.close();

        assertThat(plugin).hasContent("existing");
    }

    @Test
    void restoresConditionalDefinitionsInPlaceWithOriginalLineEndings() throws Exception {
        final Path config = this.projectRoot.resolve("wp-config.php");
        final String original = """
                <?php
                /** Site configuration. */
                declare(strict_types=1);
                if (getenv('IS_DDEV_PROJECT') === 'true') {
                    define( 'WP_HOME', 'https://local.ddev.site' );
                } else {
                    define( 'WP_HOME', 'https://production.example' );
                }
                require_once ABSPATH . 'wp-settings.php';
                """.replace("\n", "\r\n");
        Files.writeString(config, original);
        try (var session = WordPressShareSupport.start(this.projectRoot, "https://public.ngrok.app")) {
            assertThat(session).isNotNull();
            final String sharing = Files.readString(config);
            assertThat(sharing.indexOf("define( 'WP_SHARED_URL'"))
                    .isLessThan(sharing.indexOf("require_once"))
                    .isGreaterThan(sharing.indexOf("declare(strict_types=1);"));
            Files.writeString(config, sharing + "// unrelated edit\r\n");
        }
        assertThat(config).content().isEqualTo(original + "// unrelated edit\r\n");
    }

    @Test
    void sharesFromTheDocumentRootAndSupportsAParentConfig() throws Exception {
        final Path documentRoot = Files.createDirectories(this.projectRoot.resolve("public"));
        final Path config = this.projectRoot.resolve("wp-config.php");
        Files.writeString(config, "<?php\n");
        try (var session = WordPressShareSupport.start(this.projectRoot, "public", "https://public.ngrok.app")) {
            assertThat(session).isNotNull();
            assertThat(documentRoot.resolve("wp-content/mu-plugins/ddev-intellij-share.php")).exists();
            assertThat(this.projectRoot.resolve("wp-content")).doesNotExist();
        }
        assertThat(config).hasContent("<?php\n");
        assertThat(documentRoot.resolve("wp-content/mu-plugins/ddev-intellij-share.php")).doesNotExist();
    }

    @Test
    void prefersWpConfigOverDdevConfigAndRecoversStaleSessionAfterCrash() throws Exception {
        final Path wpConfig = this.projectRoot.resolve("wp-config.php");
        final Path ddevConfig = this.projectRoot.resolve("wp-config-ddev.php");
        final String wpOriginal = "<?php\ndefine( 'WP_HOME', 'https://local.ddev.site' );\n";
        final String ddevOriginal = "<?php\ndefined( 'WP_HOME' ) || define( 'WP_HOME', 'https://local.ddev.site' );\n";
        Files.writeString(wpConfig, wpOriginal);
        Files.writeString(ddevConfig, ddevOriginal);

        // Start share without calling close() to simulate an IDE crash mid-share.
        final WordPressShareSupport.Session crashed = WordPressShareSupport.start(
                this.projectRoot, "https://crashed.ngrok.app");
        assertThat(crashed).isNotNull();
        assertThat(ddevConfig).hasContent(ddevOriginal);
        assertThat(wpConfig).content().contains("WP_SHARED_URL");

        // Restoring stale state recovers wp-config.php and removes the mu-plugin.
        WordPressShareSupport.restoreStaleSession(this.projectRoot);
        assertThat(wpConfig).hasContent(wpOriginal);
        assertThat(this.projectRoot.resolve("wp-content/mu-plugins/ddev-intellij-share.php")).doesNotExist();
        assertThat(this.projectRoot.resolve(".ddev/.ddev-intellij-share-state.json")).doesNotExist();
    }

    @Test
    void rollsBackConfigAndStateFileWhenMuPluginWriteFails() throws Exception {
        final Path wpConfig = this.projectRoot.resolve("wp-config.php");
        final String original = "<?php\ndefine( 'WP_HOME', 'https://local.ddev.site' );\n";
        Files.writeString(wpConfig, original);
        // Block wp-content/mu-plugins directory creation with a regular file.
        Files.writeString(this.projectRoot.resolve("wp-content"), "not-a-directory");

        assertThatThrownBy(() -> WordPressShareSupport.start(this.projectRoot, "https://public.ngrok.app"))
                .isInstanceOf(java.io.IOException.class);
        assertThat(wpConfig).hasContent(original);
        assertThat(this.projectRoot.resolve(".ddev/.ddev-intellij-share-state.json")).doesNotExist();
    }

    @Test
    void skipsBedrockProjectsWithoutModifyingWpConfig() throws Exception {
        Files.createDirectories(this.projectRoot.resolve("config"));
        Files.createDirectories(this.projectRoot.resolve("web"));
        Files.writeString(this.projectRoot.resolve("config/application.php"), "<?php\nConfig::apply();\n");
        final Path webConfig = this.projectRoot.resolve("web/wp-config.php");
        final String original = "<?php\nrequire_once dirname(__DIR__) . '/config/application.php';\n";
        Files.writeString(webConfig, original);

        assertThat(WordPressShareSupport.start(this.projectRoot, "web", "https://public.ngrok.app")).isNull();
        assertThat(webConfig).hasContent(original);
    }

    @Test
    void copiedRecoveryDataCannotRestoreAnotherProject() throws Exception {
        final Path first = Files.createDirectory(this.projectRoot.resolve("first"));
        final Path other = Files.createDirectory(this.projectRoot.resolve("other"));
        final Path config = Files.writeString(first.resolve("wp-config.php"), "<?php\n");
        final Path otherConfig = Files.writeString(other.resolve("wp-config.php"), "<?php\n");
        final String state = ".ddev/.ddev-intellij-share-state.json";
        try (var session = WordPressShareSupport.start(first, "https://demo.example.test")) {
            assertThat(session).isNotNull();
            final String sharing = Files.readString(config);
            Files.createDirectories(other.resolve(".ddev"));
            Files.copy(first.resolve(state), other.resolve(state));
            WordPressShareSupport.restoreStaleSession(other);
            assertThatThrownBy(() -> WordPressShareSupport.start(other, "https://other.example.test"))
                    .isInstanceOf(IOException.class);
            assertThat(config).hasContent(sharing);
            assertThat(first.resolve("wp-content/mu-plugins/ddev-intellij-share.php")).exists();
            assertThat(otherConfig).hasContent("<?php\n");
        }
    }

    @Test
    void recoversParentConfigUsingTheSameDocrootAndIgnoresOldSessionClose() throws Exception {
        final Path config = Files.writeString(this.projectRoot.resolve("wp-config.php"), "<?php\n");
        final Path plugin = this.projectRoot.resolve("public/wp-content/mu-plugins/ddev-intellij-share.php");
        Files.createDirectories(plugin.getParent());
        Files.writeString(plugin, "original");
        final var first = WordPressShareSupport.start(this.projectRoot, "public", "https://one.example.test");
        assertThat(first).isNotNull();
        try (var second = WordPressShareSupport.start(this.projectRoot, "public", "https://two.example.test")) {
            assertThat(second).isNotNull();
            first.close();
            assertThat(config).content().contains("https://two.example.test").doesNotContain("https://one.example.test");
            assertThat(plugin).content().contains("WP_SHARED_URL");
            assertThat(this.projectRoot.resolve(".ddev/.ddev-intellij-share-state.json")).exists();
        }
        assertThat(config).hasContent("<?php\n");
        assertThat(plugin).hasContent("original");
    }

    @Test
    void preservesAnEditedPluginWhenTheShareEnds() throws Exception {
        final Path config = Files.writeString(this.projectRoot.resolve("wp-config.php"), "<?php\n");
        final Path plugin = this.projectRoot.resolve("wp-content/mu-plugins/ddev-intellij-share.php");
        try (var session = WordPressShareSupport.start(this.projectRoot, "https://demo.example.test")) {
            assertThat(session).isNotNull();
            Files.writeString(plugin, "edited locally");
        }
        assertThat(config).hasContent("<?php\n");
        assertThat(plugin).hasContent("edited locally");
    }

    @Test
    @DisabledOnOs(OS.WINDOWS)
    void refusesExternalDocrootsAndSymlinkedPluginDirectories() throws Exception {
        final Path site = Files.createDirectory(this.projectRoot.resolve("site"));
        final Path other = Files.createDirectory(this.projectRoot.resolve("other"));
        final Path config = Files.writeString(site.resolve("wp-config.php"), "<?php\n");
        Files.writeString(other.resolve("wp-config.php"), "<?php\n");
        assertThatThrownBy(() -> WordPressShareSupport.start(site, "../other", "https://demo.example.test"))
                .isInstanceOf(IOException.class);
        Files.createSymbolicLink(site.resolve("wp-content"), other);
        assertThatThrownBy(() -> WordPressShareSupport.start(site, "https://demo.example.test"))
                .isInstanceOf(IOException.class);
        assertThat(config).hasContent("<?php\n");
        assertThat(other.resolve("mu-plugins")).doesNotExist();
    }

    @Test
    void preservesEnclosingConditionalDuringShare() throws Exception {
        Path config = this.projectRoot.resolve("wp-config.php");
        final String example = "/*\ndefine('WP_HOME', 'example');\n*/";
        String original = "<?php\n" + example + "\nif (!defined('WP_SITEURL')) { define('WP_SITEURL', 'local'); }\n"
                + "if (getenv('IS_DDEV_PROJECT')) {\n"
                + "    define('WP_HOME', 'https://local.test');\n}\nrequire_once ABSPATH . 'wp-settings.php';\n";
        Files.writeString(config, original);
        try (var session = WordPressShareSupport.start(this.projectRoot, "https://demo.example.invalid")) {
            assertThat(session).isNotNull();
            assertThat(Files.readString(config)).contains(example, "\n}\nrequire_once", "if (!defined('WP_SITEURL')) {")
                    .doesNotContain("https://local.test", "define('WP_SITEURL', 'local')");
        }
        assertThat(Files.readString(config)).isEqualTo(original);
    }

    @Test
    void retainsRecoveryDataWhenAPlaceholderIsMissingOrDuplicated() throws Exception {
        final String original = "<?php\ndefine('WP_HOME', 'https://local.test');\n";
        final Path config = Files.writeString(this.projectRoot.resolve("wp-config.php"), original);
        final Path state = this.projectRoot.resolve(".ddev/.ddev-intellij-share-state.json");
        final var session = WordPressShareSupport.start(this.projectRoot, "https://demo.example.test");
        assertThat(session).isNotNull();
        final String active = Files.readString(config);
        final String placeholder = active.lines().filter(line -> line.contains(":0 */;")).findFirst().orElseThrow();
        Files.writeString(config, active.replace(placeholder, ""));
        session.close();
        assertThat(state).exists();
        Files.writeString(config, active + placeholder);
        WordPressShareSupport.restoreStaleSession(this.projectRoot);
        assertThat(state).exists();
        Files.writeString(config, active);
        WordPressShareSupport.restoreStaleSession(this.projectRoot);
        assertThat(state).doesNotExist();
        assertThat(config).hasContent(original);
    }

    @Test
    void canShareAfterResolvingPluginConflict() throws Exception {
        final Path config = Files.writeString(this.projectRoot.resolve("wp-config.php"), "<?php\n");
        final Path plugin = this.projectRoot.resolve("wp-content/mu-plugins/ddev-intellij-share.php");
        Files.createDirectories(plugin.getParent());
        Files.writeString(plugin, "original");
        try (var first = WordPressShareSupport.start(this.projectRoot, "https://first.example.test")) {
            assertThat(first).isNotNull();
            Files.writeString(plugin, "user edits");
            Files.writeString(config, Files.readString(config) + "// independent change\n");
        }
        assertThat(plugin).hasContent("user edits");
        assertThat(config).hasContent("<?php\n// independent change\n");
        assertThatThrownBy(() -> WordPressShareSupport.start(this.projectRoot, "https://second.example.test"))
                .isInstanceOf(IOException.class);
        assertThat(plugin).hasContent("user edits");
        Files.writeString(plugin, "original");
        try (var second = WordPressShareSupport.start(this.projectRoot, "https://second.example.test")) {
            assertThat(second).isNotNull();
        }
        assertThat(plugin).hasContent("original");
    }
}
