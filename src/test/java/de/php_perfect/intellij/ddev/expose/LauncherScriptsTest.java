package de.php_perfect.intellij.ddev.expose;

import com.google.gson.Gson;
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
 * arguments.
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
                + new Gson().toJson(this.projectRoot.toString()) + "}]}");
        executable(this.bin.resolve("ddev"), """
                #!/usr/bin/env bash
                if [ "$1" = "list" ]; then
                  cat "$ACTIVE_PROJECTS_FILE"
                  exit 0
                fi
                printf '%s|' "$PWD" "$@" > "$DDEV_LOG"
                printf '%s\\n' "/var/www/html/src/Foo.php:12 error" '{"file":"\\/var\\/www\\/html\\/a.php"}'
                exit "${FAKE_EXIT:-0}"
                """);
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
        LauncherWriter.write(this.temp.resolve("launchers"), LauncherWriter.Target.UNIX, linkedRoot.toString(),
                this.bin.resolve("ddev").toString(), List.of(new ExposedCommands.Launcher("wp", "wp")), true);
        final Path subfolder = Files.createDirectories(this.projectRoot.resolve("web/app"));
        final Path physicalSubfolder = subfolder.toRealPath();

        this.run(physicalSubfolder, 0, "plugin", physicalSubfolder.resolve("index.php").toString(),
                linkedRoot.resolve("web/app/wp-config.php").toString());

        assertThat(this.recorded()).containsSubsequence("--dir", "/var/www/html/web/app", "--", "wp", "plugin",
                "/var/www/html/web/app/index.php", "/var/www/html/web/app/wp-config.php");
    }

    @Test
    void mapsASymlinkedWorkingDirectoryAndAbsoluteArgumentsWhenApprootIsPhysical() throws Exception {
        final Path linkedRoot = Files.createSymbolicLink(this.temp.resolve("linked"), this.projectRoot);
        Files.createDirectories(this.projectRoot.resolve("web/app"));
        this.writeLauncher(true);

        final ProcessBuilder builder = new ProcessBuilder("bash", "-c",
                "cd \"$LINKED_SUBDIR\" && \"$LAUNCHER\" --path=\"$PWD\" \"$PWD/index.php\"");
        builder.environment().put("PATH", this.bin + ":" + System.getenv("PATH"));
        builder.environment().put("LINKED_SUBDIR", linkedRoot.resolve("web/app").toString());
        builder.environment().put("LAUNCHER", this.temp.resolve("launchers/wp").toString());
        builder.environment().put("DDEV_LOG", this.log.toString());
        builder.environment().put("ACTIVE_PROJECTS_FILE", this.activeProjects.toString());

        final Process process = builder.start();
        assertThat(process.waitFor()).isZero();
        assertThat(this.recorded()).containsSubsequence("--dir", "/var/www/html/web/app", "--", "wp",
                "--path=/var/www/html/web/app", "/var/www/html/web/app/index.php");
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
    void refusesAnotherRunningCheckoutWithDifferentApproot() throws Exception {
        this.activeProjects("{\"raw\":[{\"name\":\"site\",\"status\":\"running\",\"approot\":\"/other/checkout\"}]}");
        final Process process = this.start(this.projectRoot, 0, "status");
        assertThat(process.waitFor()).isNotZero();
        assertThat(this.log).doesNotExist();
    }

    @Test
    void requiresPositiveRunningStatusWithApproot() throws Exception {
        this.activeProjects("""
                {"raw":[{"name":"site","status":"paused","approot":%s,"services":{"web":{"status":"running"}}},{"name":"other","status":"running","approot":"/other"}]}
                """.formatted(new Gson().toJson(this.projectRoot.toString())));
        this.run(this.projectRoot, 1);

        this.activeProjects("{\"raw\":[{\"name\":\"site\",\"status\":\"running\"}]}");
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
    void refusesToStartAStoppedProject() throws Exception {
        this.activeProjects("{\"level\":\"info\",\"raw\":[{\"name\":\"other\",\"status\":\"running\",\"approot\":\"/other\"}]}");

        final Process process = this.start(this.projectRoot, 0);
        final String error = new String(process.getErrorStream().readAllBytes(), StandardCharsets.UTF_8);

        assertThat(process.waitFor()).isEqualTo(1);
        assertThat(error).contains("The DDEV project at " + this.projectRoot + " is not running");
        assertThat(this.log).doesNotExist();
    }

    @Test
    void omitsTheQuietFlagForDdevVersionsWithoutIt() throws Exception {
        this.writeLauncher(false);
        this.run(this.projectRoot, 0);

        assertThat(this.recorded()).containsExactly(this.projectRoot.toString(), "exec", "--raw", "--dir",
                "/var/www/html", "--", "wp");
    }

    @Test
    void stripsAdjacentDuplicateLauncherDirsFromPathBeforeStatusCheck() throws Exception {
        final Path launchersDir = this.temp.resolve("launchers");
        LauncherWriter.write(launchersDir, LauncherWriter.Target.UNIX, this.projectRoot.toString(),
                this.bin.resolve("ddev").toString(),
                List.of(new ExposedCommands.Launcher("jq", "jq"), new ExposedCommands.Launcher("python3", "python3")),
                true);

        final ProcessBuilder builder = new ProcessBuilder(launchersDir.resolve("jq").toString(), "--version")
                .directory(this.projectRoot.toFile());
        // Simulate 251 shell integration prepending the launcher directory twice adjacently.
        builder.environment().put("PATH", launchersDir + ":" + launchersDir + ":" + this.bin + ":" + System.getenv("PATH"));
        builder.environment().put("DDEV_LOG", this.log.toString());
        builder.environment().put("ACTIVE_PROJECTS_FILE", this.activeProjects.toString());

        final Process process = builder.start();
        assertThat(process.waitFor()).isZero();
        assertThat(this.recorded()).containsSubsequence("--dir", "/var/www/html", "--", "jq", "--version");
    }

    @Test
    void ignoresNonArrayRawObjectsInStatusOutput() throws Exception {
        this.activeProjects("{\"level\":\"info\",\"raw\":{\"notice\":\"ok\"}}\n"
                + "{\"raw\":[{\"name\":\"site\",\"status\":\"running\",\"approot\":"
                + new Gson().toJson(this.projectRoot.toString()) + "}]}");

        this.run(this.projectRoot, 0, "status");
        assertThat(this.recorded()).containsSubsequence("--", "wp", "status");
    }

    @Test
    void doesNotRecurseWhenDdevInvokesAnExposedHostCommand() throws Exception {
        final Path hostLog = this.temp.resolve("mkcert.log");
        executable(this.bin.resolve("mkcert"), """
                #!/usr/bin/env bash
                printf '%s\\n' "$*" >> "$HOST_MKCERT_LOG"
                """);
        executable(this.bin.resolve("ddev"), """
                #!/usr/bin/env bash
                mkcert -CAROOT >/dev/null
                if [ "$1" = "list" ]; then
                  cat "$ACTIVE_PROJECTS_FILE"
                  exit 0
                fi
                printf '%s|' "$PWD" "$@" > "$DDEV_LOG"
                """);

        final Path launchersDir = this.temp.resolve("launchers");
        LauncherWriter.write(launchersDir, LauncherWriter.Target.UNIX, this.projectRoot.toString(),
                this.bin.resolve("ddev").toString(), List.of(new ExposedCommands.Launcher("mkcert", "mkcert")), true);

        final ProcessBuilder builder = new ProcessBuilder(launchersDir.resolve("mkcert").toString(), "-version")
                .directory(this.projectRoot.toFile());
        builder.environment().put("PATH", launchersDir + ":" + launchersDir + ":" + this.bin + ":" + System.getenv("PATH"));
        builder.environment().put("DDEV_LOG", this.log.toString());
        builder.environment().put("ACTIVE_PROJECTS_FILE", this.activeProjects.toString());
        builder.environment().put("HOST_MKCERT_LOG", hostLog.toString());

        final Process process = builder.start();
        assertThat(process.waitFor()).isZero();
        assertThat(Files.readAllLines(hostLog)).containsExactly("-CAROOT", "-CAROOT");
        assertThat(this.recorded()).containsSubsequence("--dir", "/var/www/html", "--", "mkcert", "-version");
    }

    @Test
    void bashDisablesMsysPathConversionAndPowershellIncludesBomAndArrayCheck() {
        final String bash = LauncherScripts.bash("C:/Users/me/site", "ddev.exe", "wp", true);
        assertThat(bash)
                .contains("MSYS_NO_PATHCONV=1 MSYS2_ARG_CONV_EXCL='*'")
                .contains("active_root=${active_root%$'\\r'}")
                .contains("[ -z \"$approot_windows\" ] && command -v python3")
                .contains("approot_win=$(cd \"$approot\" 2>/dev/null && pwd -W)");

        final String ps = LauncherScripts.powershell("C:\\Users\\mü\\site", "ddev.exe", true);
        assertThat(ps)
                .startsWith("\uFEFF")
                .contains("$launcherDir = $PSScriptRoot.TrimEnd('\\', '/')")
                .contains("$raw -is [object[]]")
                .contains("$status = 1")
                .contains("outside the DDEV project root")
                .contains("'exec', '--quiet', '--raw'");

        final String psNoQuiet = LauncherScripts.powershell("C:\\Users\\me\\site", "ddev.exe", false);
        assertThat(psNoQuiet)
                .contains("'exec', '--raw'")
                .doesNotContain("'--quiet'");
    }

    @Test
    void doesNotReExpandPlaceholdersInApprootOrDdevBinary() {
        final String bash = LauncherScripts.bash("/tmp/@DDEV@/site", "/usr/bin/ddev", "wp", true);
        assertThat(bash)
                .contains("approot='/tmp/@DDEV@/site'")
                .contains("ddev='/usr/bin/ddev'");

        final String ps = LauncherScripts.powershell("C:\\@DDEV@\\site", "ddev.exe", true);
        assertThat(ps)
                .contains("$approot = ('C:\\@DDEV@\\site').Replace('/', '\\').TrimEnd('\\')")
                .contains("$ddev = 'ddev.exe'");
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
        builder.environment().put("FAKE_EXIT", String.valueOf(exitCode));
        return builder.start();
    }

    private void writeLauncher(boolean quietFlag) throws Exception {
        LauncherWriter.write(this.temp.resolve("launchers"), LauncherWriter.Target.UNIX, this.projectRoot.toString(),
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
}
