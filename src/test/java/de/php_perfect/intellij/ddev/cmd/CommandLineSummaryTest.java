package de.php_perfect.intellij.ddev.cmd;

import com.intellij.execution.configurations.GeneralCommandLine;
import de.php_perfect.intellij.ddev.database.DataSourceConfig;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

final class CommandLineSummaryTest {
    @Test
    void formatOmitsArgumentsAndPathsAndValidatesExecutable() {
        final GeneralCommandLine opaque = new GeneralCommandLine("/path/PRIVATE/ddev", "exec", "--",
                "app", "opaque-value", "payload=PRIVATE\nsecond line");
        final String before = opaque.getCommandLineString();

        assertThat(CommandLineSummary.format(opaque)).isEqualTo("ddev exec (argCount=5)");
        assertThat(opaque.getCommandLineString()).isEqualTo(before);
        assertThat(CommandLineSummary.format(new GeneralCommandLine("C:\\Program Files\\ddev\\ddev.exe", "poweroff")))
                .isEqualTo("ddev poweroff (argCount=1)");
        assertThat(CommandLineSummary.format(new GeneralCommandLine("C:\\shims\\ddev.cmd", "start")))
                .isEqualTo("ddev start (argCount=1)");
        assertThat(CommandLineSummary.format(new GeneralCommandLine("C:\\shims\\DDEV.BAT", "stop")))
                .isEqualTo("ddev stop (argCount=1)");
        assertThat(CommandLineSummary.format(new GeneralCommandLine("C:\\shims\\ddev.com", "restart")))
                .isEqualTo("ddev restart (argCount=1)");
        assertThat(CommandLineSummary.format(new GeneralCommandLine("ddev", "snapshot", "--list", "--json-output")))
                .isEqualTo("ddev snapshot (argCount=3)");
        assertThat(CommandLineSummary.format(new GeneralCommandLine("ddev", "import-db", "--file=/tmp/PRIVATE.sql")))
                .isEqualTo("ddev import-db (argCount=2)");
        assertThat(CommandLineSummary.format(new GeneralCommandLine("ddev", "export-db", "--file=/tmp/PRIVATE.sql.gz")))
                .isEqualTo("ddev export-db (argCount=2)");
        assertThat(CommandLineSummary.format(new GeneralCommandLine("ddev", "add-on", "get", "ddev/ddev-adminer")))
                .isEqualTo("ddev add-on (argCount=3)");
        assertThat(CommandLineSummary.format(new GeneralCommandLine("ddev", "dbeaver")))
                .isEqualTo("ddev dbeaver (argCount=1)");
        assertThat(CommandLineSummary.format(new GeneralCommandLine("ddev")))
                .isEqualTo("external command (argCount=0)");
        assertThat(CommandLineSummary.format(new GeneralCommandLine("ddev", "custom-PRIVATE", "PRIVATE")))
                .isEqualTo("external command (argCount=2)");
        assertThat(CommandLineSummary.format(new GeneralCommandLine("docker", "exec", "web", "bash")))
                .isEqualTo("external command (argCount=3)");
        assertThat(CommandLineSummary.format(new GeneralCommandLine("git", "--version")))
                .isEqualTo("external command (argCount=1)");
        assertThat(CommandLineSummary.format(new GeneralCommandLine(
                "wsl.exe", "--distribution", "PRIVATE", "sh", "-c", "echo PRIVATE")))
                .isEqualTo("external command (argCount=5)");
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
