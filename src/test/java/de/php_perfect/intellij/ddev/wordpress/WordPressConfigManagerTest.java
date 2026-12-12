package de.php_perfect.intellij.ddev.wordpress;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

final class WordPressConfigManagerTest {
    @TempDir
    private Path projectRoot;

    @Test
    void updatesDebugConstantWithTrailingPhpHashComment() throws Exception {
        final Path config = this.projectRoot.resolve("wp-config.php");
        Files.writeString(config, """
                <?php
                define( 'WP_DEBUG', false ); # local setting
                require_once ABSPATH . 'wp-settings.php';
                """);
        WordPressConfigManager.setDebugMode(this.projectRoot, WordPressConfigManager.DebugMode.ENABLED);
        assertThat(Files.readString(config))
                .containsOnlyOnce("WP_DEBUG")
                .contains("true", "# local setting");
    }

    @Test
    void overridesTheDdevDefaultsInWpConfigAndLeavesTheGeneratedFileAlone() throws Exception {
        final Path config = this.projectRoot.resolve("wp-config.php");
        Files.writeString(config, """
                <?php
                /**
                 * #ddev-generated: Automatically generated WordPress settings file.
                 * ddev manages this file and may delete or overwrite the file unless this comment is removed.
                 * It is recommended that you leave this file alone.
                 *
                 * @package ddevapp
                 */

                /* Add any custom values between this line and the "stop editing" line. */

                /* That's all, stop editing! Happy publishing. */

                $ddev_settings = __DIR__ . '/wp-config-ddev.php';
                require_once $ddev_settings;
                """);
        final Path ddevConfig = this.projectRoot.resolve("wp-config-ddev.php");
        final String generated = """
                <?php
                /**
                 * #ddev-generated: Automatically generated WordPress settings file.
                 */
                defined( 'WP_HOME' ) || define( 'WP_HOME', 'https://old.ddev.site' );
                defined( 'WP_DEBUG' ) || define( 'WP_DEBUG', true );
                """;
        Files.writeString(ddevConfig, generated);

        assertThat(WordPressConfigManager.readDebugState(this.projectRoot))
                .isEqualTo(new WordPressConfigManager.DebugState(true, false));

        assertThat(WordPressConfigManager.setDebugMode(this.projectRoot, WordPressConfigManager.DebugMode.SILENT))
                .isEqualTo(config);
        final String content = Files.readString(config);
        assertThat(content)
                .doesNotContain("#ddev-generated", "ddev manages this file", "leave this file alone")
                .contains("define( 'WP_DEBUG', true );", "define( 'WP_DEBUG_LOG', true );",
                        "define( 'WP_DEBUG_DISPLAY', false );");
        assertThat(content.indexOf("WP_DEBUG_DISPLAY")).isLessThan(content.indexOf("That's all"));
        assertThat(Files.readString(ddevConfig)).isEqualTo(generated);
        assertThat(WordPressConfigManager.readDebugState(this.projectRoot))
                .isEqualTo(new WordPressConfigManager.DebugState(true, true));

        WordPressConfigManager.setDebugMode(this.projectRoot, WordPressConfigManager.DebugMode.DISABLED);
        assertThat(Files.readString(ddevConfig)).isEqualTo(generated);
        assertThat(WordPressConfigManager.readDebugState(this.projectRoot))
                .isEqualTo(new WordPressConfigManager.DebugState(false, false));
    }

    @Test
    void regularDebugRemovesManagedSilentDebugOverridesWithoutDeletingUserAuthoredConstants() throws Exception {
        final Path config = this.projectRoot.resolve("wp-config.php");
        Files.writeString(config, """
                <?php
                define( 'WP_DEBUG', false );
                /* That's all, stop editing! */
                """);

        // Plugin adds managed WP_DEBUG_LOG and WP_DEBUG_DISPLAY for silent debug, then removes them for regular debug.
        WordPressConfigManager.setDebugMode(this.projectRoot, WordPressConfigManager.DebugMode.SILENT);
        assertThat(WordPressConfigManager.readDebugState(this.projectRoot))
                .isEqualTo(new WordPressConfigManager.DebugState(true, true));

        WordPressConfigManager.setDebugMode(this.projectRoot, WordPressConfigManager.DebugMode.ENABLED);
        assertThat(Files.readString(config))
                .contains("define( 'WP_DEBUG', true );")
                .doesNotContain("WP_DEBUG_LOG", "WP_DEBUG_DISPLAY");
        assertThat(WordPressConfigManager.readDebugState(this.projectRoot))
                .isEqualTo(new WordPressConfigManager.DebugState(true, false));
    }

    @Test
    void debugTogglePreservesUserAuthoredConstantsAndInlineComments() throws Exception {
        final Path config = this.projectRoot.resolve("wp-config.php");
        Files.writeString(config, """
                <?php
                define('WP_DEBUG', true); // local debug
                define( 'WP_DEBUG_LOG', '/var/log/wp.log' );
                define( 'WP_DEBUG_DISPLAY', false );
                define( 'DB_NAME', 'db' );
                """);

        assertThat(WordPressConfigManager.readDebugState(this.projectRoot))
                .isEqualTo(new WordPressConfigManager.DebugState(true, true));

        // Disabling debug flips WP_DEBUG to false but NEVER deletes user-authored WP_DEBUG_LOG / WP_DEBUG_DISPLAY.
        WordPressConfigManager.setDebugMode(this.projectRoot, WordPressConfigManager.DebugMode.DISABLED);
        assertThat(Files.readString(config))
                .contains("define('WP_DEBUG', false); // local debug")
                .contains("define( 'WP_DEBUG_LOG', '/var/log/wp.log' );")
                .contains("define( 'WP_DEBUG_DISPLAY', false );")
                .contains("define( 'DB_NAME', 'db' );");
        assertThat(WordPressConfigManager.readDebugState(this.projectRoot))
                .isEqualTo(new WordPressConfigManager.DebugState(false, false));

        // Switching to regular debug flips user-authored WP_DEBUG_DISPLAY to true in place rather than deleting it.
        WordPressConfigManager.setDebugMode(this.projectRoot, WordPressConfigManager.DebugMode.ENABLED);
        assertThat(Files.readString(config))
                .contains("define('WP_DEBUG', true); // local debug")
                .contains("define( 'WP_DEBUG_LOG', '/var/log/wp.log' );")
                .contains("define( 'WP_DEBUG_DISPLAY', true );");
        assertThat(WordPressConfigManager.readDebugState(this.projectRoot))
                .isEqualTo(new WordPressConfigManager.DebugState(true, false));

        // Switching back to silent debug preserves the custom log path string.
        WordPressConfigManager.setDebugMode(this.projectRoot, WordPressConfigManager.DebugMode.SILENT);
        assertThat(Files.readString(config))
                .contains("define( 'WP_DEBUG_LOG', '/var/log/wp.log' );")
                .contains("define( 'WP_DEBUG_DISPLAY', false );");
        assertThat(WordPressConfigManager.readDebugState(this.projectRoot))
                .isEqualTo(new WordPressConfigManager.DebugState(true, true));
    }

    @Test
    void doesNotInsertDefinitionsBeforeDeclareStrictTypes() throws Exception {
        final Path config = this.projectRoot.resolve("wp-config.php");
        Files.writeString(config, """
                <?php
                /** Header docblock */
                declare(strict_types=1);
                require_once __DIR__ . '/wp-settings.php';
                """);

        WordPressConfigManager.setDebugMode(this.projectRoot, WordPressConfigManager.DebugMode.ENABLED);

        final String updated = Files.readString(config);
        assertThat(updated.indexOf("declare(strict_types=1);"))
                .isLessThan(updated.indexOf("define( 'WP_DEBUG', true );"));
        assertThat(updated.indexOf("define( 'WP_DEBUG', true );"))
                .isLessThan(updated.indexOf("wp-settings.php"));
    }

    @Test
    void keepsTheGuardOfAGuardedDefinition() throws Exception {
        final Path config = this.projectRoot.resolve("wp-config.php");
        Files.writeString(config, """
                <?php
                if (true) {
                    defined('WP_DEBUG') || define('WP_DEBUG', true);
                    $table_prefix = 'wp_';
                }
                """);

        WordPressConfigManager.setDebugMode(this.projectRoot, WordPressConfigManager.DebugMode.DISABLED);

        assertThat(Files.readString(config))
                .contains("    defined('WP_DEBUG') || define('WP_DEBUG', false);\n    $table_prefix = 'wp_';");
        assertThat(WordPressConfigManager.readDebugState(this.projectRoot))
                .isEqualTo(new WordPressConfigManager.DebugState(false, false));
    }

    @Test
    void findsConfigAndDebugLogInTheConfiguredDocumentRoot() throws Exception {
        final Path documentRoot = Files.createDirectories(this.projectRoot.resolve("web"));
        final Path config = documentRoot.resolve("wp-config.php");
        Files.writeString(config, "<?php\ndefine('WP_DEBUG', false);\n");
        final Path log = documentRoot.resolve("wp-content/debug.log");
        Files.createDirectories(log.getParent());
        Files.writeString(log, "debug output");

        assertThat(WordPressConfigManager.setDebugMode(this.projectRoot, "web", WordPressConfigManager.DebugMode.SILENT))
                .isEqualTo(config);
        assertThat(WordPressConfigManager.readDebugState(this.projectRoot, "web"))
                .isEqualTo(new WordPressConfigManager.DebugState(true, true));
        assertThat(WordPressConfigManager.findFile(this.projectRoot, "web", "wp-content/debug.log")).isEqualTo(log);
        assertThat(this.projectRoot.resolve("wp-config.php")).doesNotExist();
    }

    @Test
    void readsDdevStockWpDebugExpressionAsEnabled() throws Exception {
        Files.writeString(this.projectRoot.resolve("wp-config-ddev.php"), """
                <?php
                defined( 'WP_DEBUG' ) || define( 'WP_DEBUG', getenv( 'WP_DEBUG' ) === false || getenv( 'WP_DEBUG' ) === 'true' );
                """);

        assertThat(WordPressConfigManager.readDebugState(this.projectRoot))
                .isEqualTo(new WordPressConfigManager.DebugState(true, false));
    }

    @Test
    void updatesOneLineIfNotDefinedGuardsWithoutInsertingDuplicates() throws Exception {
        final Path config = this.projectRoot.resolve("wp-config.php");
        Files.writeString(config, """
                <?php
                if (!defined('WP_DEBUG')) define('WP_DEBUG', false);
                if ( ! defined( 'WP_DEBUG_DISPLAY' ) ) { define( 'WP_DEBUG_DISPLAY', false ); }
                """);

        assertThat(WordPressConfigManager.readDebugState(this.projectRoot))
                .isEqualTo(new WordPressConfigManager.DebugState(false, false));

        WordPressConfigManager.setDebugMode(this.projectRoot, WordPressConfigManager.DebugMode.ENABLED);
        final String updated = Files.readString(config);
        assertThat(updated)
                .contains("if (!defined('WP_DEBUG')) define('WP_DEBUG', true);")
                .contains("if ( ! defined( 'WP_DEBUG_DISPLAY' ) ) { define( 'WP_DEBUG_DISPLAY', true ); }");
        assertThat(updated.split("WP_DEBUG'", -1)).hasSize(3);
    }

    @Test
    void detectsBedrockAndRefusesToRewriteItsWpConfig() throws Exception {
        Files.createDirectories(this.projectRoot.resolve("config"));
        Files.createDirectories(this.projectRoot.resolve("web"));
        Files.writeString(this.projectRoot.resolve("config/application.php"), "<?php\nConfig::apply();\n");
        final Path webConfig = this.projectRoot.resolve("web/wp-config.php");
        Files.writeString(webConfig, "<?php\nrequire_once dirname(__DIR__) . '/config/application.php';\n");

        assertThat(WordPressConfigManager.isBedrock(this.projectRoot, "web")).isTrue();
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> WordPressConfigManager.setDebugMode(this.projectRoot, "web", WordPressConfigManager.DebugMode.ENABLED))
                .isInstanceOf(java.io.IOException.class)
                .hasMessageContaining("Bedrock");
    }

    @Test
    void debugOverridePrecedesTheEarliestIncludeAndFollowsDeclare() throws Exception {
        final Path config = this.projectRoot.resolve("wp-config.php");
        Files.writeString(this.projectRoot.resolve("wp-config-ddev.php"),
                "<?php\ndefined( 'WP_DEBUG' ) || define('WP_DEBUG', true);\n");
        for (String keyword : new String[]{"include_once", "include", "require", "require_once"}) {
            Files.writeString(config, "<?php\ndeclare(strict_types=1);\n"
                    + keyword + " __DIR__ . '/wp-config-ddev.php';\n"
                    + "/* That's all, stop editing! */\nrequire_once ABSPATH . 'wp-settings.php';\n");
            WordPressConfigManager.setDebugMode(this.projectRoot, WordPressConfigManager.DebugMode.DISABLED);
            assertThat(Files.readString(config)).containsSubsequence(
                    "declare(strict_types=1);", "define( 'WP_DEBUG', false );", keyword, "That's all");
        }
    }

    @Test
    void doesNotEditACommentedDebugDefinition() throws Exception {
        Path config = this.projectRoot.resolve("wp-config.php");
        String example = "/*\ndefine('WP_DEBUG', false);\nrequire 'wp-settings.php';\n*/";
        Files.writeString(config, "<?php\n" + example + "\nrequire_once ABSPATH . 'wp-settings.php';\n");
        WordPressConfigManager.setDebugMode(this.projectRoot, WordPressConfigManager.DebugMode.ENABLED);
        assertThat(Files.readString(config)).containsSubsequence(example, "define( 'WP_DEBUG', true );", "require_once");
        assertThat(WordPressConfigManager.readDebugState(this.projectRoot))
                .isEqualTo(new WordPressConfigManager.DebugState(true, false));
    }

    @Test
    void ignoresDefinitionsInsideMultilineStringsAndNowdocs() throws Exception {
        final Path config = this.projectRoot.resolve("wp-config.php");
        final String examples = """
                <?php
                $message = "example:
                define('WP_DEBUG', true);
                ";
                $example = <<<'TEXT'
                define('WP_DEBUG', false);
                TEXT;
                """;
        Files.writeString(config, examples + "define('WP_DEBUG', false);\n");
        assertThat(WordPressConfigManager.readDebugState(this.projectRoot))
                .isEqualTo(new WordPressConfigManager.DebugState(false, false));
        WordPressConfigManager.setDebugMode(this.projectRoot, WordPressConfigManager.DebugMode.ENABLED);
        assertThat(Files.readString(config)).startsWith(examples + "define('WP_DEBUG', true);");
    }

    @Test
    void readsNumericDebugSettings() throws Exception {
        Files.writeString(this.projectRoot.resolve("wp-config.php"),
                "<?php\ndefine('WP_DEBUG', 1);\ndefine('WP_DEBUG_LOG', 1);\ndefine('WP_DEBUG_DISPLAY', 0);\n");
        assertThat(WordPressConfigManager.readDebugState(this.projectRoot))
                .isEqualTo(new WordPressConfigManager.DebugState(true, true));
    }

    @Test
    void refusesToWriteToAConfigOutsideTheProject() throws Exception {
        Path site = Files.createDirectory(this.projectRoot.resolve("site"));
        Path config = Files.writeString(this.projectRoot.resolve("wp-config.php"), "<?php\n");
        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                WordPressConfigManager.setDebugMode(site, "..", WordPressConfigManager.DebugMode.ENABLED))
                .isInstanceOf(java.io.IOException.class);
        assertThat(config).hasContent("<?php\n");
    }

    @Test
    void updatesMultipleStatementsPerLine() throws Exception {
        final Path config = this.projectRoot.resolve("wp-config.php");
        Files.writeString(config, "<?php define('WP_DEBUG', false); define('WP_DEBUG_LOG', true);\n");
        WordPressConfigManager.setDebugMode(this.projectRoot, WordPressConfigManager.DebugMode.ENABLED);
        assertThat(Files.readString(config)).doesNotContain("define('WP_DEBUG', false)")
                .containsOnlyOnce("WP_DEBUG_LOG");
    }

    @Test
    void insertsBeforeInlineBootstrapWithAValidPhpOpeningTag() throws Exception {
        final Path config = this.projectRoot.resolve("wp-config.php");
        Files.writeString(config, "<?php require_once 'wp-settings.php';\n");
        WordPressConfigManager.setDebugMode(this.projectRoot, WordPressConfigManager.DebugMode.ENABLED);
        assertThat(Files.readString(config)).startsWith("<?php\n").containsSubsequence("WP_DEBUG", "require_once");
    }

    @Test
    void leavesPhpCloseTagsInsideStringsAndBlockCommentsAlone() throws Exception {
        final Path config = this.projectRoot.resolve("wp-config.php");
        final String example = """
                <?php
                $text = "a ?> b";
                /* example ?> tag */
                """;
        Files.writeString(config, example);
        WordPressConfigManager.setDebugMode(this.projectRoot, WordPressConfigManager.DebugMode.ENABLED);
        assertThat(Files.readString(config)).startsWith(example).contains("WP_DEBUG");
    }
}
