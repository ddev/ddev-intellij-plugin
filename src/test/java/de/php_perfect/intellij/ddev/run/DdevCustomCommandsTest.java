package de.php_perfect.intellij.ddev.run;

import de.php_perfect.intellij.ddev.cmd.CommandHelp;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

final class DdevCustomCommandsTest {
    private static final CommandHelp HELP = new CommandHelp(List.of(
            new CommandHelp.Entry("deploy", "Deploy the site (shell host container command)"),
            new CommandHelp.Entry("lint", "Run linter (shell web container command)"),
            new CommandHelp.Entry("pretty-name", "file-name (shell host container command)"),
            new CommandHelp.Entry("fallback", "fallback (shell web container command)"),
            new CommandHelp.Entry("drush", "Run Drush (shell web container command)"),
            new CommandHelp.Entry("artisan", "Run Laravel Artisan (shell web container command)"),
            new CommandHelp.Entry("sync", "sync (shell host container command)"),
            new CommandHelp.Entry("stop", "Stop and remove the containers of a project"),
            new CommandHelp.Entry("hello", "hello (shell host container command)"),
            new CommandHelp.Entry("global", "global (global shell host container command)")));

    @TempDir
    private Path projectRoot;

    @Test
    void returnsEmptyWhenCommandsDirectoryMissing() throws Exception {
        assertThat(DdevCustomCommands.discover(this.projectRoot, "php", HELP)).isEmpty();
    }

    @Test
    void discoversCommandsParsesMetadataAndIgnoresNonCommandFiles() throws Exception {
        final Path hostDir = Files.createDirectories(this.projectRoot.resolve(".ddev/commands/host"));
        final Path webDir = Files.createDirectories(this.projectRoot.resolve(".ddev/commands/web"));
        Files.createDirectories(this.projectRoot.resolve(".ddev/commands/.hidden"));
        Files.createDirectories(webDir.resolve("subdir"));

        Files.writeString(hostDir.resolve("deploy"), """
                #!/usr/bin/env bash
                ## Description: Deploy the site
                ## Usage: deploy [env]
                echo deploying
                """);
        Files.writeString(webDir.resolve("lint"), """
                #!/usr/bin/env bash
                ## Description: Run linter
                echo linting
                """);
        // Should be ignored: examples, markdown, text, README, hidden files
        Files.writeString(hostDir.resolve("sample.example"), "#!/bin/bash\n");
        Files.writeString(hostDir.resolve("README.md"), "# docs\n");
        Files.writeString(hostDir.resolve("notes.txt"), "notes\n");
        Files.writeString(hostDir.resolve(".secret"), "#!/bin/bash\n");

        final List<DdevCustomCommand> commands = DdevCustomCommands.discover(this.projectRoot, "php", HELP);

        assertThat(commands).extracting(DdevCustomCommand::name).containsExactly("deploy", "lint");
        assertThat(commands.get(0).container()).isEqualTo("host");
        assertThat(commands.get(0).description()).isEqualTo("Deploy the site");
        assertThat(commands.get(0).usage()).isEqualTo("deploy [env]");
        assertThat(commands.get(1).container()).isEqualTo("web");
        assertThat(commands.get(1).description()).isEqualTo("Run linter");
        assertThat(commands.get(1).usage()).isNull();
    }

    @Test
    void discoversAndDeduplicatesByRegisteredUsageName() throws Exception {
        final Path hostDir = Files.createDirectories(this.projectRoot.resolve(".ddev/commands/host"));
        final Path webDir = Files.createDirectories(this.projectRoot.resolve(".ddev/commands/web"));
        Files.writeString(hostDir.resolve("file-name"), "## Usage: pretty-name [args]\n");
        Files.writeString(webDir.resolve("duplicate"), "## Usage: pretty-name [flags]\n");
        Files.writeString(webDir.resolve("fallback"), "## Usage:  \n");

        final List<DdevCustomCommand> commands = DdevCustomCommands.discover(this.projectRoot, "php", HELP);
        assertThat(commands).extracting(DdevCustomCommand::name).containsExactly("fallback", "pretty-name");
        assertThat(commands.getLast().scriptPath()).isEqualTo(hostDir.resolve("file-name"));
    }

    @Test
    void filtersCommandsByProjectTypesAnnotation() throws Exception {
        final Path webDir = Files.createDirectories(this.projectRoot.resolve(".ddev/commands/web"));
        Files.writeString(webDir.resolve("artisan"), """
                #!/usr/bin/env bash
                ## Description: Run Laravel Artisan
                ## ProjectTypes: laravel
                php artisan "$@"
                """);
        Files.writeString(webDir.resolve("drush"), """
                #!/usr/bin/env bash
                ## Description: Run Drush
                ## ProjectTypes: drupal, drupal10, drupal11
                drush "$@"
                """);

        assertThat(DdevCustomCommands.discover(this.projectRoot, "laravel", HELP))
                .extracting(DdevCustomCommand::name).containsExactly("artisan");
        assertThat(DdevCustomCommands.discover(this.projectRoot, "drupal11", HELP))
                .extracting(DdevCustomCommand::name).containsExactly("drush");
        // Unknown project type includes all commands
        assertThat(DdevCustomCommands.discover(this.projectRoot, null, HELP))
                .extracting(DdevCustomCommand::name).containsExactly("artisan", "drush");
    }

    @Test
    void deduplicatesCommandsAcrossContainersDeterministically() throws Exception {
        final Path hostDir = Files.createDirectories(this.projectRoot.resolve(".ddev/commands/host"));
        final Path webDir = Files.createDirectories(this.projectRoot.resolve(".ddev/commands/web"));
        Files.writeString(hostDir.resolve("sync"), "#!/bin/bash\n");
        Files.writeString(webDir.resolve("sync"), "#!/bin/bash\n");

        final List<DdevCustomCommand> commands = DdevCustomCommands.discover(this.projectRoot, null, HELP);
        assertThat(commands).hasSize(1);
        assertThat(commands.getFirst().container()).isEqualTo("host");
    }

    @Test
    void readsProjectTypeFromConfigYaml() throws Exception {
        assertThat(DdevCustomCommands.readProjectType(this.projectRoot)).isNull();

        final Path configPath = Files.createDirectories(this.projectRoot.resolve(".ddev")).resolve("config.yaml");
        Files.writeString(configPath, "name: demo\ntype: \"drupal11\" # inline comment\n");
        assertThat(DdevCustomCommands.readProjectType(this.projectRoot)).isEqualTo("drupal11");

        Files.writeString(configPath, "name: demo\ntype: 'laravel'\n");
        assertThat(DdevCustomCommands.readProjectType(this.projectRoot)).isEqualTo("laravel");

        Files.writeString(configPath, "name: demo\ntype: php\n");
        assertThat(DdevCustomCommands.readProjectType(this.projectRoot)).isEqualTo("php");

        // Nested database.type must not be mistaken for the top-level project type.
        Files.writeString(configPath, "name: demo\ndatabase:\n  type: mariadb\n  version: \"10.11\"\ntype: drupal11\n");
        assertThat(DdevCustomCommands.readProjectType(this.projectRoot)).isEqualTo("drupal11");

        Files.writeString(configPath, "name: demo\ndatabase:\n  type: mariadb\n");
        assertThat(DdevCustomCommands.readProjectType(this.projectRoot)).isNull();
    }

    @Test
    @DisabledOnOs(OS.WINDOWS)
    void throwsIoExceptionWhenCommandsDirectoryCannotBeRead() throws Exception {
        final Path commandsDir = Files.createDirectories(this.projectRoot.resolve(".ddev/commands"));
        Files.setPosixFilePermissions(commandsDir, PosixFilePermissions.fromString("---------"));
        try {
            Assumptions.assumeFalse(Files.isReadable(commandsDir), "Running with elevated privileges that bypass chmod 000");
            assertThatThrownBy(() -> DdevCustomCommands.discover(this.projectRoot, "php", HELP))
                    .isInstanceOf(IOException.class);
        } finally {
            Files.setPosixFilePermissions(commandsDir, PosixFilePermissions.fromString("rwx------"));
        }
    }

    @Test
    void rejectsBuiltInsAliasesGlobalCommandsAndWrongContainers() throws Exception {
        Path host = Files.createDirectories(this.projectRoot.resolve(".ddev/commands/host"));
        Files.writeString(host.resolve("global"), "#!/bin/bash\n");
        Files.writeString(host.resolve("lint"), "#!/bin/bash\n");
        Files.writeString(host.resolve("ls"), "## Usage: ls\n");
        Files.writeString(host.resolve("stop-helper"), "#!/bin/bash\n## Usage: stop\n## Description: My local helper\necho hello\n");
        assertThat(DdevCustomCommands.discover(this.projectRoot, "php", HELP)).isEmpty();
    }

    @Test
    void rejectsScriptsWithCrLfEvenAfterTheHeader() throws Exception {
        Path host = Files.createDirectories(this.projectRoot.resolve(".ddev/commands/host"));
        Files.writeString(host.resolve("hello"), "#!/bin/bash\n## Usage: hello\n" + "#\n".repeat(50) + "echo hello\r\n");
        assertThat(DdevCustomCommands.discover(this.projectRoot, "php", HELP)).isEmpty();
    }
}
