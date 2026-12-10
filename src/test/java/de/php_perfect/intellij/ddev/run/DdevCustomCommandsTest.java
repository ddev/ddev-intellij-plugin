package de.php_perfect.intellij.ddev.run;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

final class DdevCustomCommandsTest {
    @TempDir
    private Path projectRoot;

    @Test
    void returnsEmptyWhenCommandsDirectoryMissing() {
        assertThat(DdevCustomCommands.discover(this.projectRoot, "php")).isEmpty();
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

        final List<DdevCustomCommand> commands = DdevCustomCommands.discover(this.projectRoot, "php");

        assertThat(commands).extracting(DdevCustomCommand::name).containsExactly("deploy", "lint");
        assertThat(commands.get(0).container()).isEqualTo("host");
        assertThat(commands.get(0).description()).isEqualTo("Deploy the site");
        assertThat(commands.get(0).usage()).isEqualTo("deploy [env]");
        assertThat(commands.get(1).container()).isEqualTo("web");
        assertThat(commands.get(1).description()).isEqualTo("Run linter");
        assertThat(commands.get(1).usage()).isNull();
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

        assertThat(DdevCustomCommands.discover(this.projectRoot, "laravel"))
                .extracting(DdevCustomCommand::name).containsExactly("artisan");
        assertThat(DdevCustomCommands.discover(this.projectRoot, "drupal11"))
                .extracting(DdevCustomCommand::name).containsExactly("drush");
        // Unknown project type includes all commands
        assertThat(DdevCustomCommands.discover(this.projectRoot, null))
                .extracting(DdevCustomCommand::name).containsExactly("artisan", "drush");
    }

    @Test
    void deduplicatesCommandsAcrossContainersDeterministically() throws Exception {
        final Path hostDir = Files.createDirectories(this.projectRoot.resolve(".ddev/commands/host"));
        final Path webDir = Files.createDirectories(this.projectRoot.resolve(".ddev/commands/web"));
        Files.writeString(hostDir.resolve("sync"), "#!/bin/bash\n");
        Files.writeString(webDir.resolve("sync"), "#!/bin/bash\n");

        final List<DdevCustomCommand> commands = DdevCustomCommands.discover(this.projectRoot, null);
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
    }
}
