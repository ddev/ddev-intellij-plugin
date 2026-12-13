package de.php_perfect.intellij.ddev.cmd;

import com.intellij.execution.configurations.GeneralCommandLine;
import de.php_perfect.intellij.ddev.database.DataSourceConfig;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

final class CommandLineRedactorTest {
    @Test
    void summaryOmitsArgumentsAndPathsAndValidatesExecutable() {
        final GeneralCommandLine opaque = new GeneralCommandLine("/path/PRIVATE/ddev", "exec", "--",
                "app", "opaque-value", "payload=PRIVATE\nsecond line");
        final String before = opaque.getCommandLineString();

        assertThat(CommandLineRedactor.summary(opaque)).isEqualTo("ddev exec (argCount=5)");
        assertThat(opaque.getCommandLineString()).isEqualTo(before);
        assertThat(CommandLineRedactor.summary(new GeneralCommandLine("C:\\Program Files\\ddev\\ddev.exe", "poweroff")))
                .isEqualTo("ddev poweroff (argCount=1)");
        assertThat(CommandLineRedactor.summary(new GeneralCommandLine("ddev", "custom-PRIVATE", "PRIVATE")))
                .isEqualTo("external command (argCount=2)");
        assertThat(CommandLineRedactor.summary(new GeneralCommandLine("docker", "exec", "web", "bash")))
                .isEqualTo("external command (argCount=3)");
        assertThat(CommandLineRedactor.summary(new GeneralCommandLine("git", "--version")))
                .isEqualTo("external command (argCount=1)");
        assertThat(CommandLineRedactor.summary(new GeneralCommandLine(
                "wsl.exe", "--distribution", "PRIVATE", "sh", "-c", "echo PRIVATE")))
                .isEqualTo("external command (argCount=5)");
    }

    @Test
    void redactTextMasksUrlCredentialsHeadersTokensAndAssignments() {
        final String input = "Failed fetching https://user:p@ss@example.test/api?id=123&api_key=key-secret&token=tok-secret "
                + "and https://ghp_onlytoken@github.com/ddev/repo.git "
                + "with Authorization: Bearer bearer-secret, Proxy-Authorization: Basic dXNlcjpwYXNz==, "
                + "X-Api-Key: header-secret, DB_PASSWORD=env-secret, --token flag-secret, "
                + "\"password\":\"json-secret\", --provider-args=\"--basic-auth user:opaque-secret\"";

        final String redacted = CommandLineRedactor.redactText(input);

        assertThat(redacted)
                .contains("https://<redacted>@example.test/api?id=123&api_key=<redacted>&token=<redacted>")
                .contains("https://<redacted>@github.com/ddev/repo.git")
                .contains("Authorization: <redacted>")
                .contains("Proxy-Authorization: <redacted>")
                .contains("X-Api-Key: <redacted>")
                .contains("DB_PASSWORD=<redacted>")
                .contains("--token <redacted>")
                .contains("\"password\":\"<redacted>\"")
                .contains("--provider-args=\"<redacted>\"")
                .doesNotContain("p@ss", "key-secret", "tok-secret", "ghp_onlytoken", "bearer-secret",
                        "dXNlcjpwYXNz", "header-secret", "env-secret", "flag-secret", "json-secret", "opaque-secret");
    }

    @Test
    void redactTextHandlesCookiesStandaloneBearerAndMultilineValues() {
        final String input = "Cookie: sid=cookie-secret; csrf=csrf-secret\n"
                + "Request rejected for Bearer standalone-tok while reading MYSQL_PWD=db-secret";

        final String redacted = CommandLineRedactor.redactText(input);

        assertThat(redacted)
                .contains("Cookie: <redacted>\n")
                .contains("Bearer <redacted> while reading MYSQL_PWD=<redacted>")
                .doesNotContain("cookie-secret", "csrf-secret", "standalone-tok", "db-secret");
    }

    @Test
    void redactTextPreservesTroubleshootingProseAndBenignValues() {
        assertThat(CommandLineRedactor.redactText("")).isEmpty();
        assertThat(CommandLineRedactor.redactText("Docker is not running")).isEqualTo("Docker is not running");
        assertThat(CommandLineRedactor.redactText("Basic authentication failed for user \"db\""))
                .isEqualTo("Basic authentication failed for user \"db\"");
        assertThat(CommandLineRedactor.redactText("Password authentication failed for user \"db\""))
                .isEqualTo("Password authentication failed for user \"db\"");
        assertThat(CommandLineRedactor.redactText("auth: permission denied; key: missing in config"))
                .isEqualTo("auth: permission denied; key: missing in config");
        assertThat(CommandLineRedactor.redactText("PWD=/var/www/html --bypass=true --author=Jane"))
                .isEqualTo("PWD=/var/www/html --bypass=true --author=Jane");
        assertThat(CommandLineRedactor.redactText("123://not-a-scheme@host ://missing@host https://example.com/ok"))
                .isEqualTo("123://not-a-scheme@host ://missing@host https://example.com/ok");
        assertThat(CommandLineRedactor.redactText("'https://user:pass@host','other@bar'"))
                .isEqualTo("'https://<redacted>@host','other@bar'");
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
}
