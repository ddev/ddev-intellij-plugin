package de.php_perfect.intellij.ddev.cmd;

import com.intellij.execution.configurations.GeneralCommandLine;
import de.php_perfect.intellij.ddev.database.DataSourceConfig;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

final class CommandLineRedactorTest {
    @Test
    void masksNestedShareProviderArguments() {
        for (String[] args : new String[][]{
                {"ddev", "share", "--provider-args", "--basic-auth user:EXAMPLE_ONLY"},
                {"ddev", "share", "--provider-args=--basic-auth user:EXAMPLE_ONLY"}}) {
            assertThat(CommandLineRedactor.describe(new GeneralCommandLine(args)))
                    .doesNotContain("EXAMPLE_ONLY");
        }
    }

    @Test
    void redactsInlineAndFollowingCredentials() {
        final GeneralCommandLine commandLine = new GeneralCommandLine("ddev", "wp", "core", "install",
                "--admin_password=correct horse battery staple", "--token", "secret-token",
                "--url=https://user:repository-secret@example.com/packages");

        final String description = CommandLineRedactor.describe(commandLine);

        assertThat(description).contains("--admin_password=<redacted>", "--token <redacted>")
                .contains("https://<redacted>@example.com/packages")
                .doesNotContain("correct horse", "secret-token", "repository-secret");
    }

    @Test
    void redactsShortOptionsEnvAssignmentsAndComplexUrls() {
        final GeneralCommandLine commandLine = new GeneralCommandLine("ddev", "exec", "--",
                "MYSQL_PWD=env-secret",
                "API_TOKEN=tok-123",
                "API_KEY=key-456",
                "APP_ENV=local",
                "PWD=/var/www/html",
                "mysql", "-uroot", "-pSECRET",
                "mysql://admin:p@ss@word@127.0.0.1:3306/app",
                "https://ghp_onlytoken@github.com/ddev/repo.git",
                "https://example.com/no-creds");

        final String description = CommandLineRedactor.describe(commandLine);

        assertThat(description)
                .contains("-p<redacted>")
                .contains("MYSQL_PWD=<redacted>")
                .contains("API_TOKEN=<redacted>")
                .contains("API_KEY=<redacted>")
                .contains("APP_ENV=local")
                .contains("PWD=/var/www/html")
                .contains("mysql://<redacted>@127.0.0.1:3306/app")
                .contains("https://<redacted>@github.com/ddev/repo.git")
                .contains("https://example.com/no-creds")
                .doesNotContain("SECRET", "env-secret", "tok-123", "key-456", "p@ss@word", "ghp_onlytoken");
    }

    @Test
    void doesNotOverRedactBenignFlagsOrVariables() {
        final GeneralCommandLine docker = new GeneralCommandLine("docker", "run", "-p", "8080:80", "nginx");
        assertThat(CommandLineRedactor.describe(docker)).isEqualTo("docker run -p 8080:80 nginx");

        final GeneralCommandLine git = new GeneralCommandLine("git", "commit", "--author=Jane Doe", "--author", "Bob");
        assertThat(CommandLineRedactor.describe(git)).contains("--author=Jane Doe", "--author Bob");

        final GeneralCommandLine shell = new GeneralCommandLine("ddev", "exec", "--",
                "mkdir -p \"$1\"; PWD=/var/www/html mysql -uroot -pSECRET app && sshpass -p ssh-secret ssh host");
        final String shellDescription = CommandLineRedactor.describe(shell);
        assertThat(shellDescription)
                .contains("mkdir -p $1")
                .contains("PWD=/var/www/html")
                .contains("mysql -uroot -p<redacted> app")
                .contains("sshpass -p <redacted> ssh host")
                .doesNotContain("SECRET", "ssh-secret");
    }

    @Test
    void leavesNonSchemeAndInvalidUrlStringsIntact() {
        final GeneralCommandLine commandLine = new GeneralCommandLine("ddev", "exec",
                "123://not-a-scheme@host", "://missing-scheme@host", "--=ignored", "-");

        final String description = CommandLineRedactor.describe(commandLine);

        assertThat(description).contains("123://not-a-scheme@host", "://missing-scheme@host");
    }

    @Test
    void databaseDiagnosticsNeverContainThePassword() {
        final DatabaseInfo info = new DatabaseInfo(DatabaseInfo.Type.MARIADB, "10.11", 3306,
                "db", "db", "db", "super-secret", 32770);

        assertThat(info.toString()).contains("password='<redacted>'").doesNotContain("super-secret");

        final DataSourceConfig dataSource = new DataSourceConfig("project", "DDEV", DataSourceConfig.Type.MARIADB,
                "10.11", "127.0.0.1", 32770, "db", "db", "super-secret");
        assertThat(dataSource.toString()).contains("password='<redacted>'").doesNotContain("super-secret");
    }

    @Test
    void redactsCredentialsInsideDdevExecPosixCommand() {
        final GeneralCommandLine exec = new GeneralCommandLine("ddev", "exec", "-s", "web", "-d", "/var/www/html",
                "--json-output=false", "-q", "--",
                "PATH='/custom/bin':\"$PATH\" exec env 'APP_ENV=local' 'DB_PASSWORD=db-super-secret' 'API_TOKEN=tok-999' "
                        + "'php' 'script.php' '--password=flag-secret' '--token' 'next-secret' '--dbpassword=suffix-secret' "
                        + "'https://user:url-secret@example.com/repo'");

        final String description = CommandLineRedactor.describe(exec);

        assertThat(description)
                .contains("APP_ENV=local")
                .contains("DB_PASSWORD=<redacted>")
                .contains("API_TOKEN=<redacted>")
                .contains("--password=<redacted>")
                .contains("--token <redacted>")
                .contains("--dbpassword=<redacted>")
                .contains("https://<redacted>@example.com/repo")
                .doesNotContain("db-super-secret", "tok-999", "flag-secret", "next-secret", "suffix-secret", "url-secret");
    }

    @Test
    void redactsCredentialsInsideWslWrappedBashCommand() {
        final GeneralCommandLine wslWrapped = new GeneralCommandLine("wsl.exe", "-d", "Ubuntu", "--", "/bin/bash", "-c",
                "cd /home/user/site && ddev exec -s web -q -- 'exec env '\"'\"'DB_PASSWORD=wsl-secret'\"'\"' '\"'\"'php'\"'\"' '\"'\"'--token'\"'\"' '\"'\"'wsl-tok'\"'\"''");

        final String description = CommandLineRedactor.describe(wslWrapped);

        assertThat(description)
                .contains("DB_PASSWORD=<redacted>")
                .contains("--token <redacted>")
                .doesNotContain("wsl-secret", "wsl-tok");
    }

    @Test
    void stopsUrlAuthorityAtQuotesAndDelimiters() {
        final GeneralCommandLine commandLine = new GeneralCommandLine("ddev", "exec",
                "'https://user:pass@host','other@bar'");

        final String description = CommandLineRedactor.describe(commandLine);

        assertThat(description)
                .contains("https://<redacted>@host")
                .contains("other@bar")
                .doesNotContain("pass");
    }

    @Test
    void redactsWrappedDbCommandsZipKeysSubstitutionsAndDeepNesting() {
        final GeneralCommandLine ddevWithoutDoubleDash = new GeneralCommandLine(
                "ddev", "exec", "-s", "db", "mysql", "-uroot", "-pSECRET");
        assertThat(CommandLineRedactor.describe(ddevWithoutDoubleDash))
                .contains("mysql -uroot -p<redacted>")
                .doesNotContain("SECRET");

        final GeneralCommandLine sudoMysql = new GeneralCommandLine(
                "sudo", "-u", "root", "mariadb-admin", "-pSECRET", "status");
        assertThat(CommandLineRedactor.describe(sudoMysql))
                .contains("mariadb-admin -p<redacted> status")
                .doesNotContain("SECRET");

        final GeneralCommandLine unzip = new GeneralCommandLine(
                "unzip", "-P", "zip-secret", "archive.zip");
        assertThat(CommandLineRedactor.describe(unzip))
                .contains("unzip -P <redacted> archive.zip")
                .doesNotContain("zip-secret");

        final GeneralCommandLine unzipPipe = new GeneralCommandLine("unzip", "-p", "archive.zip");
        assertThat(CommandLineRedactor.describe(unzipPipe)).isEqualTo("unzip -p archive.zip");

        final GeneralCommandLine zipAttached = new GeneralCommandLine("zip", "-Pzip-secret", "out.zip", "file");
        assertThat(CommandLineRedactor.describe(zipAttached))
                .contains("zip -P<redacted> out.zip file")
                .doesNotContain("zip-secret");

        final GeneralCommandLine keys = new GeneralCommandLine(
                "env", "APP_KEY=base64:secret-key", "php", "artisan", "--key", "flag-key");
        assertThat(CommandLineRedactor.describe(keys))
                .contains("APP_KEY=<redacted>", "--key <redacted>")
                .doesNotContain("secret-key", "flag-key");

        final GeneralCommandLine substitution = new GeneralCommandLine(
                "bash", "-c", "OUT=$(mysql -uroot -pSECRET -e \"select 1\") 2>&1 | mysql -uroot -pPIPE");
        assertThat(CommandLineRedactor.describe(substitution))
                .contains("2>&1 | mysql -uroot -p<redacted>")
                .contains("$(mysql -uroot -p<redacted>")
                .doesNotContain("SECRET", "PIPE", "2> & 1", "\"|\"");

        final GeneralCommandLine deeplyNested = new GeneralCommandLine(
                "bash", "-c", "bash -c 'bash -c \"bash -c '\''bash -c --password=deep-secret'\''\"'");
        assertThat(CommandLineRedactor.describe(deeplyNested))
                .contains("<redacted>")
                .doesNotContain("deep-secret");

        final GeneralCommandLine moreCredentials = new GeneralCommandLine(
                "env", "DBPASS=s1", "GITHUB_PAT=s2", "DB_PW=s3",
                "ddev", "drush", "--dbpass=s4", "--db-su-pw=s5", "--bypass=true");
        assertThat(CommandLineRedactor.describe(moreCredentials))
                .contains("DBPASS=<redacted>", "GITHUB_PAT=<redacted>", "DB_PW=<redacted>",
                        "--dbpass=<redacted>", "--db-su-pw=<redacted>", "--bypass=true")
                .doesNotContain("s1", "s2", "s3", "s4", "s5");

        final GeneralCommandLine curlAndPsql = new GeneralCommandLine(
                "bash", "-c",
                "curl -H 'Authorization: Bearer tok-xyz' -u alice:curl-pass 'https://u:p,a;s)s@host/api' && "
                        + "psql 'host=db user=pg password=pg-secret'");
        assertThat(CommandLineRedactor.describe(curlAndPsql))
                .contains("Authorization: <redacted>", "-u <redacted>", "https://<redacted>@host/api",
                        "host=db user=pg password=<redacted>")
                .doesNotContain("tok-xyz", "curl-pass", "p,a;s)s", "pg-secret");
    }

    @Test
    void redactsHeadersBeforeInterpretingEqualsSignsOrTrailingShellCommands() {
        final GeneralCommandLine command = new GeneralCommandLine("ddev", "exec", "--", "curl",
                "-H", "Authorization: Basic dXNlcjpwYXNzMQ==",
                "--header=Cookie: sid=opaque", "-HX-Api-Key: secret==",
                "-H", "Proxy-Authorization: Basic Zm9vOg==");

        assertThat(CommandLineRedactor.describe(command))
                .contains("Authorization: <redacted>", "Cookie: <redacted>", "X-Api-Key: <redacted>")
                .doesNotContain("dXNlcjpwYXNzMQ", "opaque", "secret", "Zm9vOg");
    }

    @Test
    void redactsUrlCredentialsAndAllSensitiveQueryValuesTogether() {
        final GeneralCommandLine command = new GeneralCommandLine("ddev", "exec", "--", "curl",
                "https://user:dummy123@example.test/?token=sample",
                "--url=https://alice:p=ss@example.test/?id=123&api_key=another&token=last");

        assertThat(CommandLineRedactor.describe(command))
                .contains("<redacted>@example.test/?token=<redacted>",
                        "<redacted>@example.test/?id=123&api_key=<redacted>&token=<redacted>")
                .doesNotContain("dummy123", "sample", "p=ss", "another", "last");
    }

    @Test
    void hidesTokensInTheUsernamePosition() {
        var command = new GeneralCommandLine("ddev", "exec", "--", "git", "clone",
                "https://SAMPLE_TOKEN:x-oauth-basic@example.invalid/org/repo.git");
        assertThat(CommandLineRedactor.describe(command)).contains("https://<redacted>@example.invalid/org/repo.git")
                .doesNotContain("SAMPLE_TOKEN", "x-oauth-basic");
    }

    @Test
    void redactsCurlEqualsForm() {
        final var command = new GeneralCommandLine("ddev", "exec", "--", "curl",
                "--user=demo:SAMPLE_ONE", "--proxy-user=demo:SAMPLE_TWO", "https://example.test");
        assertThat(CommandLineRedactor.describe(command)).doesNotContain("SAMPLE_ONE", "SAMPLE_TWO");
    }

    @Test
    void redactsSingleArgumentExec() {
        final var command = new GeneralCommandLine("ddev", "exec", "mysql -u root -pSAMPLE_ONLY app");
        assertThat(CommandLineRedactor.describe(command)).doesNotContain("SAMPLE_ONLY");
    }

    @Test
    void diagnosticsOmitUnknownArgumentsAndExecutablePathsWithoutChangingExecution() {
        final GeneralCommandLine opaque = new GeneralCommandLine("/path/PRIVATE/ddev", "exec", "--",
                "app", "opaque-value", "payload=PRIVATE\nsecond line");
        final String before = opaque.getCommandLineString();
        assertThat(CommandLineRedactor.summary(opaque)).isEqualTo("ddev exec (argCount=5)");
        assertThat(opaque.getCommandLineString()).isEqualTo(before);
        assertThat(CommandLineRedactor.summary(new GeneralCommandLine(
                "wsl.exe", "--distribution", "PRIVATE", "sh", "-c", "echo PRIVATE")))
                .isEqualTo("external command (argCount=5)");
        assertThat(CommandLineRedactor.summary(new GeneralCommandLine("ddev", "custom-PRIVATE", "PRIVATE")))
                .isEqualTo("external command (argCount=2)");
    }

    @Test
    void keepsTrackingWrappedCommandsAfterAnEmptyAssignmentKey() {
        final var command = new GeneralCommandLine("ddev", "exec", "--", "=value", "mysql", "-pSAMPLE_PW");
        assertThat(CommandLineRedactor.describe(command)).contains("-p<redacted>").doesNotContain("SAMPLE_PW");
    }
}
