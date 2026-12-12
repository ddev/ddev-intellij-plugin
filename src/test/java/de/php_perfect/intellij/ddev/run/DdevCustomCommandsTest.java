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
    void honorsTheEffectiveProjectTypeFromDdevHelp() throws Exception {
        final Path host = Files.createDirectories(this.projectRoot.resolve(".ddev/commands/host"));
        Files.writeString(this.projectRoot.resolve(".ddev/config.yaml"), "name: demo\ntype: php\n");
        Files.writeString(this.projectRoot.resolve(".ddev/config.local.yaml"), "type: wordpress\n");
        Files.writeString(host.resolve("review-wp"),
                "#!/bin/bash\n## Usage: review-wp\n## ProjectTypes: wordpress\necho test\n");
        final CommandHelp help = new CommandHelp(List.of(
                new CommandHelp.Entry("review-wp", "my test (shell host container command)")));
        assertThat(DdevCustomCommands.discover(this.projectRoot, help))
                .extracting(DdevCustomCommand::name).containsExactly("review-wp");
    }

    @Test
    void returnsEmptyWhenCommandsDirectoryMissing() throws Exception {
        assertThat(DdevCustomCommands.discover(this.projectRoot, HELP)).isEmpty();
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

        final List<DdevCustomCommand> commands = DdevCustomCommands.discover(this.projectRoot, HELP);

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

        final List<DdevCustomCommand> commands = DdevCustomCommands.discover(this.projectRoot, HELP);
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

        final CommandHelp laravel = new CommandHelp(List.of(
                new CommandHelp.Entry("artisan", "Laravel (shell web container command)")));
        assertThat(DdevCustomCommands.discover(this.projectRoot, laravel))
                .extracting(DdevCustomCommand::name).containsExactly("artisan");
        final CommandHelp drupal = new CommandHelp(List.of(
                new CommandHelp.Entry("drush", "Drupal (shell web container command)")));
        assertThat(DdevCustomCommands.discover(this.projectRoot, drupal))
                .extracting(DdevCustomCommand::name).containsExactly("drush");
        assertThat(DdevCustomCommands.discover(this.projectRoot, HELP))
                .extracting(DdevCustomCommand::name).containsExactly("artisan", "drush");
    }

    @Test
    void deduplicatesCommandsAcrossContainersDeterministically() throws Exception {
        final Path hostDir = Files.createDirectories(this.projectRoot.resolve(".ddev/commands/host"));
        final Path webDir = Files.createDirectories(this.projectRoot.resolve(".ddev/commands/web"));
        Files.writeString(hostDir.resolve("sync"), "#!/bin/bash\n");
        Files.writeString(webDir.resolve("sync"), "#!/bin/bash\n");

        final List<DdevCustomCommand> commands = DdevCustomCommands.discover(this.projectRoot, HELP);
        assertThat(commands).hasSize(1);
        assertThat(commands.getFirst().container()).isEqualTo("host");
    }

    @Test
    void watchesConfigurationOverridesAndReadsUsageBeyondLineForty() throws Exception {
        final String directory = "/work/.ddev";
        assertThat(DdevRunConfigurationManagerImpl.isCommandPath(directory, directory + "/config.local.yaml")).isTrue();
        assertThat(DdevRunConfigurationManagerImpl.isCommandPath(directory, directory + "/config.yaml")).isTrue();
        assertThat(DdevRunConfigurationManagerImpl.isCommandPath(directory, directory + "/other/config.yaml")).isFalse();
        final Path host = Files.createDirectories(this.projectRoot.resolve(".ddev/commands/host"));
        Files.writeString(host.resolve("helper"), "# header\n".repeat(55) + "## Usage: pretty-name [args]\n");
        assertThat(DdevCustomCommands.discover(this.projectRoot, HELP))
                .extracting(DdevCustomCommand::name).containsExactly("pretty-name");
    }

    @Test
    @DisabledOnOs(OS.WINDOWS)
    void throwsIoExceptionWhenCommandsDirectoryCannotBeRead() throws Exception {
        final Path commandsDir = Files.createDirectories(this.projectRoot.resolve(".ddev/commands"));
        Files.setPosixFilePermissions(commandsDir, PosixFilePermissions.fromString("---------"));
        try {
            Assumptions.assumeFalse(Files.isReadable(commandsDir), "Running with elevated privileges that bypass chmod 000");
            assertThatThrownBy(() -> DdevCustomCommands.discover(this.projectRoot, HELP))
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
        assertThat(DdevCustomCommands.discover(this.projectRoot, HELP)).isEmpty();
    }

    @Test
    void rejectsScriptsWithCrLfEvenAfterTheHeader() throws Exception {
        Path host = Files.createDirectories(this.projectRoot.resolve(".ddev/commands/host"));
        Files.writeString(host.resolve("hello"), "#!/bin/bash\n## Usage: hello\n" + "#\n".repeat(50) + "echo hello\r\n");
        assertThat(DdevCustomCommands.discover(this.projectRoot, HELP)).isEmpty();
    }

    @Test
    void discoversAdvertisedCommandsWithDocumentationLikeNames() throws Exception {
        final List<String> names = List.of("readme-check", "report.txt", "tools.md");
        final Path host = Files.createDirectories(this.projectRoot.resolve(".ddev/commands/host"));
        for (String name : names) {
            Files.writeString(host.resolve(name), "#!/bin/bash\n## Description: Run host/" + name + "\n## Usage: " + name + "\ntrue\n");
        }
        final CommandHelp help = new CommandHelp(names.stream().map(
                n -> new CommandHelp.Entry(n, "Run host/" + n + " (shell host container command)")).toList());
        assertThat(DdevCustomCommands.discover(this.projectRoot, help)).extracting(DdevCustomCommand::name)
                .containsExactlyElementsOf(names);
    }

    @Test
    void usageCanRenameADocumentationLikeFile() throws Exception {
        final Path host = Files.createDirectories(this.projectRoot.resolve(".ddev/commands/host"));
        Files.writeString(host.resolve("README.md"), "# Project documentation\n");
        Files.writeString(host.resolve("helper.txt"), "#!/bin/bash\n## Usage: pretty-name [args]\ntrue\n");
        assertThat(DdevCustomCommands.discover(this.projectRoot, HELP)).extracting(DdevCustomCommand::name)
                .containsExactly("pretty-name");
    }

    @Test
    void matchesDdevCaseAndSpacingWhenReadingHeadersAndSuffixes() throws Exception {
        final Path host = Files.createDirectories(this.projectRoot.resolve(".ddev/commands/host"));
        Files.writeString(host.resolve("usage-indent"), "#!/bin/bash\n  ## Usage: ignored\n");
        Files.writeString(host.resolve("ends.EXAMPLE"), "#!/bin/bash\n");
        Files.writeString(host.resolve("helper"), "#!/bin/bash\n## Usage:\ttab-test [args]\n");
        final var names = List.of("\ttab-test", "ends.EXAMPLE", "usage-indent");
        final var help = new CommandHelp(names.stream().map(
                n -> new CommandHelp.Entry(n, n + " (shell host container command)")).toList());
        assertThat(DdevCustomCommands.discover(this.projectRoot, help)).extracting(DdevCustomCommand::name)
                .containsExactlyElementsOf(names);
    }
}
