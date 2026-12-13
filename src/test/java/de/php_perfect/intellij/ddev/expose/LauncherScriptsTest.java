package de.php_perfect.intellij.ddev.expose;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Runs the generated bash launcher against a stand-in for ddev. The fake ddev reports active
 * projects for {@code ddev list --active-only --json-output} and records {@code ddev exec}
 * arguments, playing the container by resolving /var/www/html against the project root.
 */
@DisabledOnOs(OS.WINDOWS)
final class LauncherScriptsTest {
    @TempDir
    private Path temp;
    private Path projectRoot;
    private Path bin;
    private Path log;
    private Path activeProjects;

    @BeforeEach
    void setUp() throws Exception {
        this.projectRoot = Files.createDirectories(this.temp.resolve("it's & site"));
        Files.createDirectories(this.projectRoot.resolve(".ddev"));
        this.bin = Files.createDirectories(this.temp.resolve("bin"));
        this.log = this.temp.resolve("ddev.log");
        this.activeProjects = this.temp.resolve("active-projects.json");
        this.activeProjects("{\"raw\":[{\"name\":\"site\",\"status\":\"running\",\"approot\":"
                + new com.google.gson.Gson().toJson(this.projectRoot.toString()) + "}]}");
        executable(this.bin.resolve("ddev"), """
                #!/usr/bin/env bash
                if [ "$1" = "list" ]; then
                  cat "$ACTIVE_PROJECTS_FILE"
                  exit 0
                fi
                printf '%s|' "$PWD" "$@" > "$DDEV_LOG"
                for arg in "$@"; do
                  case "$arg" in --config=*) arg=${arg#*=} ;; esac
                  case "$arg" in
                    /var/www/html/.ddev/.exposed-*) printf 'edited' >> "$PROJECT_ROOT${arg#/var/www/html}" ;;
                  esac
                done
                printf '%s\\n' "/var/www/html/src/Foo.php:12 error" '{"file":"\\/var\\/www\\/html\\/a.php"}'
                exit "${FAKE_EXIT:-0}"
                """);
    }

    @Test
    void refusesAnotherRunningCheckoutWithTheSameName() throws Exception {
        this.activeProjects("{\"raw\":[{\"name\":\"site\",\"status\":\"running\",\"approot\":\"/other/checkout\"}]}");
        final Process process = this.start(this.projectRoot, 0, "status");
        assertThat(process.waitFor()).isNotZero();
        assertThat(this.log).doesNotExist();
    }

    @Test
    void stagesAnExistingOutsideFileGivenByRelativePath() throws Exception {
        final Path external = Files.writeString(this.temp.resolve("outside.txt"), "old ");
        this.run(this.projectRoot, 0, "../outside.txt");
        assertThat(external).hasContent("old edited");
    }

    @Test
    void runsInTheContainerDirectoryMatchingTheCurrentOne() throws Exception {
        final Path subfolder = Files.createDirectories(this.projectRoot.resolve("web/app"));

        this.run(subfolder, 0, "plugin", "list --status=active");

        assertThat(this.recorded()).containsExactly(this.projectRoot.toString(), "exec", "--quiet", "--raw",
                "--dir", "/var/www/html/web/app", "--", "wp", "plugin", "list --status=active");
    }

    @Test
    void mapsTheCurrentDirectoryOfAProjectReachedThroughASymlink() throws Exception {
        final Path linkedRoot = Files.createSymbolicLink(this.temp.resolve("linked"), this.projectRoot);
        LauncherWriter.write(this.temp.resolve("launchers"), LauncherWriter.Target.UNIX, "site", linkedRoot.toString(),
                this.bin.resolve("ddev").toString(), List.of(new ExposedCommands.Launcher("wp", "wp")), true);
        final Path subfolder = Files.createDirectories(this.projectRoot.resolve("web/app"));
        final Path physicalSubfolder = subfolder.toRealPath();

        this.run(physicalSubfolder, 0, "plugin", physicalSubfolder.resolve("index.php").toString(),
                linkedRoot.resolve("web/app/wp-config.php").toString());

        assertThat(this.recorded()).containsSubsequence("--dir", "/var/www/html/web/app", "--", "wp", "plugin",
                "/var/www/html/web/app/index.php", "/var/www/html/web/app/wp-config.php");
    }

    @Test
    void translatesProjectPathsInArgumentsWithoutManglingSiblings() throws Exception {
        final Path sibling = this.temp.resolve("it's & site-backup/out.sql");
        this.run(this.projectRoot, 0, this.projectRoot.resolve("src/Foo.php").toString(),
                "--config=" + this.projectRoot.resolve("phpstan.neon"),
                sibling.toString(),
                "--out=" + sibling);

        assertThat(this.recorded()).containsSubsequence("--dir", "/var/www/html", "--", "wp",
                "/var/www/html/src/Foo.php", "--config=/var/www/html/phpstan.neon",
                sibling.toString(), "--out=" + sibling);
    }

    @Test
    void refusesToRunOutsideTheProjectRoot() throws Exception {
        final Process process = this.start(this.temp, 0, "status");
        final String error = new String(process.getErrorStream().readAllBytes(), StandardCharsets.UTF_8);

        assertThat(process.waitFor()).isEqualTo(1);
        assertThat(error).contains("outside the DDEV project root");
        assertThat(this.log).doesNotExist();
    }

    @Test
    void copiesFilesOutsideTheProjectInAndBackOut() throws Exception {
        final Path outside = this.temp.resolve("report.txt");
        Files.writeString(outside, "original ");

        this.run(this.projectRoot, 0, outside.toString());

        final String copied = this.recorded().get(this.recorded().size() - 1);
        assertThat(copied).startsWith("/var/www/html/.ddev/.exposed-").endsWith("-report.txt");
        assertThat(Files.readString(outside)).isEqualTo("original edited");
        try (var files = Files.list(this.projectRoot.resolve(".ddev"))) {
            assertThat(files).isEmpty();
        }
    }

    @Test
    void preservesHostEditsAndKeepsConflictingContainerOutput() throws Exception {
        final Path outside = this.temp.resolve("report.txt");
        Files.writeString(outside, "original");
        executable(this.bin.resolve("ddev"), """
                #!/usr/bin/env bash
                if [ "$1" = list ]; then cat "$ACTIVE_PROJECTS_FILE"; exit 0; fi
                printf 'host' > "$PROJECT_ROOT/../report.txt"
                for arg in "$@"; do
                  case "$arg" in
                    /var/www/html/.ddev/.exposed-*) copy="$PROJECT_ROOT${arg#/var/www/html}" ;;
                    edit) printf 'container' > "$copy" ;;
                    delete) rm "$PROJECT_ROOT/../report.txt" ;;
                  esac
                done
                """);
        this.run(this.projectRoot, 0, outside.toString());
        assertThat(outside).hasContent("host");
        this.run(this.projectRoot, 0, outside.toString(), "delete");
        assertThat(outside).doesNotExist();

        Files.writeString(outside, "original");
        final Process conflict = this.start(this.projectRoot, 0, outside.toString(), "edit");
        assertThat(conflict.waitFor()).isEqualTo(1);
        assertThat(outside).hasContent("host");
        try (var files = Files.walk(this.projectRoot.resolve(".ddev"))) {
            final Path retained = files.filter(Files::isRegularFile).findFirst().orElseThrow();
            assertThat(retained).hasContent("container");
            assertThat(new String(conflict.getErrorStream().readAllBytes(), StandardCharsets.UTF_8))
                    .contains(retained.toString());
        }
    }

    @Test
    void requiresPositiveRunningStatusForTheSameProject() throws Exception {
        this.activeProjects("""
                {"raw":[{"name":"site","status":"paused","services":{"web":{"status":"running"}}},{"name":"other","status":"running"}]}
                """);
        this.run(this.projectRoot, 1);
        this.activeProjects("not json");
        this.run(this.projectRoot, 1);
        executable(this.bin.resolve("ddev"), """
                #!/usr/bin/env bash
                if [ "$1" = list ]; then exit 1; fi
                echo exec > "$DDEV_LOG"
                """);
        this.run(this.projectRoot, 1);
        assertThat(this.log).doesNotExist();
    }

    @Test
    void preservesRedirectedOutputUnmodifiedAndKeepsTheExitCode() throws Exception {
        final String output = this.run(this.projectRoot, 3, "cli", "info");

        assertThat(output).isEqualTo("/var/www/html/src/Foo.php:12 error\n{\"file\":\"\\/var\\/www\\/html\\/a.php\"}\n");
    }

    @Test
    void restoresEditsAndCleansUpTemporaryCopyOnSignal() throws Exception {
        final Path outside = this.temp.resolve("interrupted.txt");
        Files.writeString(outside, "hello ");
        executable(this.bin.resolve("ddev"), """
                #!/usr/bin/env bash
                if [ "$1" = "list" ]; then
                  cat "$ACTIVE_PROJECTS_FILE"
                  exit 0
                fi
                for arg in "$@"; do
                  case "$arg" in
                    /var/www/html/.ddev/.exposed-*) printf 'saved' >> "$PROJECT_ROOT${arg#/var/www/html}" ;;
                  esac
                done
                kill -TERM "$PPID"
                sleep 1
                """);

        final Process process = this.start(this.projectRoot, 0, outside.toString());
        assertThat(process.waitFor()).isEqualTo(143);
        assertThat(Files.readString(outside)).isEqualTo("hello saved");
        try (var files = Files.list(this.projectRoot.resolve(".ddev"))) {
            assertThat(files).isEmpty();
        }
    }

    @Test
    void bashDisablesMsysPathConversionAndPowershellIncludesBomAndSafePathCheck() {
        final String bash = LauncherScripts.bash("site", "/c/Users/me/site", "ddev.exe", "wp", true);
        assertThat(bash)
                .contains("MSYS_NO_PATHCONV=1 MSYS2_ARG_CONV_EXCL='*'")
                .contains("status_line=${status_line%$'\\r'}")
                .contains("[ -z \"$approot_windows\" ] && command -v python3");

        final String ps = LauncherScripts.powershell("site", "C:\\Users\\mü\\site", "ddev.exe", true);
        assertThat(ps)
                .startsWith("\uFEFF")
                .contains("try {\r\n            $isOutsideFile = [IO.Path]::IsPathRooted($value)")
                .contains("$stagedPaths[$value] = ConvertTo-ContainerPath $copy")
                .contains("$value -match '[\\\\/]'", "Test-Path -LiteralPath $argument")
                .contains("Get-Item -LiteralPath $value -Force -ErrorAction Stop")
                .contains("function Sync-Mutagen", "$mutagenEnabled = [bool]$running[0].mutagen_enabled")
                .contains("outside the DDEV project root");
    }

    @Test
    void doesNotReExpandPlaceholdersInProjectName() {
        final String bash = LauncherScripts.bash("evil@APPROOT@", "/tmp/my site", "/usr/bin/ddev", "wp", true);
        assertThat(bash)
                .contains("project='evil@APPROOT@'")
                .contains("approot='/tmp/my site'");

        final String ps = LauncherScripts.powershell("evil@APPROOT@", "C:\\my site", "ddev.exe", true);
        assertThat(ps)
                .contains("$project = 'evil@APPROOT@'")
                .contains("$approot = ('C:\\my site').Replace('/', '\\').TrimEnd('\\')");
    }

    @Test
    void refusesToStartAStoppedProject() throws Exception {
        this.activeProjects("{\"level\":\"info\",\"raw\":[{\"name\":\"other\",\"status\":\"running\"}]}");

        final Process process = this.start(this.projectRoot, 0);
        final String error = new String(process.getErrorStream().readAllBytes(), StandardCharsets.UTF_8);

        assertThat(process.waitFor()).isEqualTo(1);
        assertThat(error).contains("The DDEV project site is not running");
        assertThat(this.log).doesNotExist();
    }

    @Test
    void omitsTheQuietFlagForDdevVersionsWithoutIt() throws Exception {
        this.writeLauncher(false);
        this.run(this.projectRoot, 0);

        assertThat(this.recorded()).containsExactly(this.projectRoot.toString(), "exec", "--raw", "--dir",
                "/var/www/html", "--", "wp");
    }

    private String run(Path workingDirectory, int exitCode, String... arguments) throws Exception {
        final Process process = this.start(workingDirectory, exitCode, arguments);
        final String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertThat(process.waitFor()).isEqualTo(exitCode);
        return output;
    }

    private Process start(Path workingDirectory, int exitCode, String... arguments) throws Exception {
        if (!Files.exists(this.temp.resolve("launchers/wp"))) {
            this.writeLauncher(true);
        }
        final List<String> command = new ArrayList<>(List.of(this.temp.resolve("launchers/wp").toString()));
        command.addAll(List.of(arguments));
        final ProcessBuilder builder = new ProcessBuilder(command).directory(workingDirectory.toFile());
        builder.environment().put("PATH", this.bin + ":" + System.getenv("PATH"));
        builder.environment().put("DDEV_LOG", this.log.toString());
        builder.environment().put("ACTIVE_PROJECTS_FILE", this.activeProjects.toString());
        builder.environment().put("PROJECT_ROOT", this.projectRoot.toString());
        builder.environment().put("FAKE_EXIT", String.valueOf(exitCode));
        return builder.start();
    }

    private void writeLauncher(boolean quietFlag) throws Exception {
        LauncherWriter.write(this.temp.resolve("launchers"), LauncherWriter.Target.UNIX, "site", this.projectRoot.toString(),
                this.bin.resolve("ddev").toString(), List.of(new ExposedCommands.Launcher("wp", "wp")), quietFlag);
    }

    private List<String> recorded() throws Exception {
        return List.of(Files.readString(this.log).split("\\|"));
    }

    private void activeProjects(String json) throws Exception {
        Files.writeString(this.activeProjects, json);
    }

    private static void executable(Path file, String content) throws Exception {
        Files.writeString(file, content);
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rwx------"));
    }

    @Test
    void stagesAndCopiesBackExternalOptionValues() throws Exception {
        Path config = Files.writeString(this.temp.resolve("outside = file.ini"), "example");
        this.run(this.projectRoot, 0, "--config=" + config);
        assertThat(Files.readString(config)).isEqualTo("exampleedited");
        assertThat(this.recorded().getLast()).startsWith("--config=/var/www/html/.ddev/.exposed-");
        this.run(this.projectRoot, 0, config.toString());
        assertThat(this.recorded().getLast()).startsWith("/var/www/html/.ddev/.exposed-");
        assertThat(Files.readString(config)).isEqualTo("exampleeditededited");
        assertThat(this.projectRoot.resolve(".ddev")).isEmptyDirectory();
    }

    @Test
    void resolvesDotSegmentsBeforeDecidingWhichFilesNeedStaging() throws Exception {
        final Path external = Files.writeString(this.temp.resolve("outside.ini"), "a");
        this.run(this.projectRoot, 0, "--config=../outside.ini");
        this.run(this.projectRoot, 0, this.projectRoot.resolve("../outside.ini").toString());
        assertThat(external).hasContent("aeditededited");
        final Path inner = Files.createDirectory(this.projectRoot.resolve("inner"));
        Files.writeString(this.projectRoot.resolve("inside.ini"), "b");
        this.run(inner, 0, "--config=../inside.ini");
        assertThat(this.recorded().getLast()).isEqualTo("--config=../inside.ini");
    }

    @Test
    void refusesToGuessTheRootOfARunningProject() throws Exception {
        this.activeProjects("{\"raw\":[{\"name\":\"site\",\"status\":\"running\"}]}");
        this.run(this.projectRoot, 1);
        assertThat(this.log).doesNotExist();
    }

    @Test
    void relativeFilenameWithEqualsIsStillAnExternalFile() throws Exception {
        final Path external = Files.writeString(this.temp.resolve("outside=name.ini"), "original ");
        this.run(this.projectRoot, 0, "../outside=name.ini");
        assertThat(external).hasContent("original edited");
    }

    @Test
    void repeatedArgumentsShareStagedEditsWithRelativeOptionValues() throws Exception {
        final Path external = Files.writeString(this.temp.resolve("outside=name.ini"), "original ");
        this.run(this.projectRoot, 0, "../outside=name.ini", "--config=../outside=name.ini");
        final List<String> recorded = this.recorded();
        assertThat(recorded.getLast()).isEqualTo("--config=" + recorded.get(recorded.size() - 2));
        assertThat(external).hasContent("original editededited");
        assertThat(this.projectRoot.resolve(".ddev")).isEmptyDirectory();
    }

    @Test
    void equalsInParentDirectoryDoesNotTurnAPathIntoAnOption() throws Exception {
        final Path folder = Files.createDirectory(this.temp.resolve("with=equals"));
        final Path external = Files.writeString(folder.resolve("file"), "original ");
        this.run(this.projectRoot, 0, "../with=equals/file");
        assertThat(external).hasContent("original edited");
    }

    @Test
    void stripsAdjacentDuplicateLauncherDirsFromPathBeforeStatusCheck() throws Exception {
        final Path launchersDir = this.temp.resolve("launchers");
        LauncherWriter.write(launchersDir, LauncherWriter.Target.UNIX, "site", this.projectRoot.toString(),
                this.bin.resolve("ddev").toString(),
                List.of(new ExposedCommands.Launcher("jq", "jq"), new ExposedCommands.Launcher("python3", "python3")),
                true);

        final ProcessBuilder builder = new ProcessBuilder(launchersDir.resolve("jq").toString(), "--version")
                .directory(this.projectRoot.toFile());
        // Simulate 251 shell integration prepending the launcher directory twice adjacently.
        builder.environment().put("PATH", launchersDir + ":" + launchersDir + ":" + this.bin + ":" + System.getenv("PATH"));
        builder.environment().put("DDEV_LOG", this.log.toString());
        builder.environment().put("ACTIVE_PROJECTS_FILE", this.activeProjects.toString());
        builder.environment().put("PROJECT_ROOT", this.projectRoot.toString());

        final Process process = builder.start();
        assertThat(process.waitFor()).isZero();
        assertThat(this.recorded()).containsSubsequence("--dir", "/var/www/html", "--", "jq", "--version");
    }

    @Test
    void ignoresNonArrayRawObjectsInStatusOutput() throws Exception {
        this.activeProjects("{\"level\":\"info\",\"raw\":{\"notice\":\"ok\"}}\n"
                + "{\"raw\":[{\"name\":\"site\",\"status\":\"running\",\"approot\":"
                + new com.google.gson.Gson().toJson(this.projectRoot.toString()) + "}]}");

        this.run(this.projectRoot, 0, "status");
        assertThat(this.recorded()).containsSubsequence("--", "wp", "status");
    }

    @Test
    void syncsMutagenAroundStagedExternalFilesOnlyWhenNeeded() throws Exception {
        final Path syncLog = this.temp.resolve("mutagen.log");
        this.activeProjects("{\"raw\":[{\"name\":\"site\",\"status\":\"running\",\"mutagen_enabled\":true,\"approot\":"
                + new com.google.gson.Gson().toJson(this.projectRoot.toString()) + "}]}");
        executable(this.bin.resolve("ddev"), """
                #!/usr/bin/env bash
                if [ "$1" = "list" ]; then cat "$ACTIVE_PROJECTS_FILE"; exit 0; fi
                if [ "$1" = "mutagen" ] && [ "$2" = "sync" ]; then
                  echo "sync" >> "$MUTAGEN_LOG"
                  if [ -f "$PROJECT_ROOT/../pending_target" ]; then
                    target=$(cat "$PROJECT_ROOT/../pending_target")
                    printf 'edited' >> "$target"
                    rm -f "$PROJECT_ROOT/../pending_target"
                  fi
                  exit "${MUTAGEN_EXIT:-0}"
                fi
                echo "exec" >> "$MUTAGEN_LOG"
                for arg in "$@"; do
                  case "$arg" in
                    /var/www/html/.ddev/.exposed-*)
                      printf '%s' "$PROJECT_ROOT${arg#/var/www/html}" > "$PROJECT_ROOT/../pending_target"
                      ;;
                  esac
                done
                """);
        this.writeLauncher(true);

        // No external files -> no mutagen sync.
        final ProcessBuilder noExternal = new ProcessBuilder(this.temp.resolve("launchers/wp").toString(), "status")
                .directory(this.projectRoot.toFile());
        noExternal.environment().put("PATH", this.bin + ":" + System.getenv("PATH"));
        noExternal.environment().put("ACTIVE_PROJECTS_FILE", this.activeProjects.toString());
        noExternal.environment().put("PROJECT_ROOT", this.projectRoot.toString());
        noExternal.environment().put("MUTAGEN_LOG", syncLog.toString());
        assertThat(noExternal.start().waitFor()).isZero();
        assertThat(Files.readAllLines(syncLog)).containsExactly("exec");

        // With an external file -> sync before exec and after exec, applying deferred container edits.
        Files.deleteIfExists(syncLog);
        final Path external = Files.writeString(this.temp.resolve("mutagen.txt"), "initial ");
        final ProcessBuilder withExternal = new ProcessBuilder(this.temp.resolve("launchers/wp").toString(), external.toString())
                .directory(this.projectRoot.toFile());
        withExternal.environment().put("PATH", this.bin + ":" + System.getenv("PATH"));
        withExternal.environment().put("ACTIVE_PROJECTS_FILE", this.activeProjects.toString());
        withExternal.environment().put("PROJECT_ROOT", this.projectRoot.toString());
        withExternal.environment().put("MUTAGEN_LOG", syncLog.toString());
        assertThat(withExternal.start().waitFor()).isZero();
        assertThat(Files.readAllLines(syncLog)).containsExactly("sync", "exec", "sync");
        assertThat(external).hasContent("initial edited");
        assertThat(this.projectRoot.resolve(".ddev")).isEmptyDirectory();

        // Pre-exec sync failure -> does not execute container command and cleans up staged files.
        Files.deleteIfExists(syncLog);
        final ProcessBuilder preSyncFail = new ProcessBuilder(this.temp.resolve("launchers/wp").toString(), external.toString())
                .directory(this.projectRoot.toFile());
        preSyncFail.environment().put("PATH", this.bin + ":" + System.getenv("PATH"));
        preSyncFail.environment().put("ACTIVE_PROJECTS_FILE", this.activeProjects.toString());
        preSyncFail.environment().put("PROJECT_ROOT", this.projectRoot.toString());
        preSyncFail.environment().put("MUTAGEN_LOG", syncLog.toString());
        preSyncFail.environment().put("MUTAGEN_EXIT", "1");
        assertThat(preSyncFail.start().waitFor()).isEqualTo(1);
        assertThat(Files.readAllLines(syncLog)).containsExactly("sync");
        assertThat(this.projectRoot.resolve(".ddev")).isEmptyDirectory();
    }

    @Test
    void preservesStagedFilesWhenPostExecMutagenSyncFails() throws Exception {
        this.activeProjects("{\"raw\":[{\"name\":\"site\",\"status\":\"running\",\"mutagen_enabled\":true,\"approot\":"
                + new com.google.gson.Gson().toJson(this.projectRoot.toString()) + "}]}");
        final Path syncCount = this.temp.resolve("sync.count");
        executable(this.bin.resolve("ddev"), """
                #!/usr/bin/env bash
                if [ "$1" = "list" ]; then cat "$ACTIVE_PROJECTS_FILE"; exit 0; fi
                if [ "$1" = "mutagen" ] && [ "$2" = "sync" ]; then
                  if [ -f "$SYNC_COUNT" ]; then exit 1; fi
                  echo 1 > "$SYNC_COUNT"
                  exit 0
                fi
                exit 0
                """);
        this.writeLauncher(true);
        final Path external = Files.writeString(this.temp.resolve("mutagen-fail.txt"), "keep");
        final ProcessBuilder builder = new ProcessBuilder(this.temp.resolve("launchers/wp").toString(), external.toString())
                .directory(this.projectRoot.toFile());
        builder.environment().put("PATH", this.bin + ":" + System.getenv("PATH"));
        builder.environment().put("ACTIVE_PROJECTS_FILE", this.activeProjects.toString());
        builder.environment().put("PROJECT_ROOT", this.projectRoot.toString());
        builder.environment().put("SYNC_COUNT", syncCount.toString());

        final Process process = builder.start();
        final String stderr = new String(process.getErrorStream().readAllBytes(), StandardCharsets.UTF_8);
        assertThat(process.waitFor()).isEqualTo(1);
        assertThat(stderr).contains("Could not sync staged files with Mutagen after running wp");
        assertThat(external).hasContent("keep");
        try (var files = Files.walk(this.projectRoot.resolve(".ddev"))) {
            assertThat(files.filter(Files::isRegularFile)).hasSize(1);
        }
    }
}
