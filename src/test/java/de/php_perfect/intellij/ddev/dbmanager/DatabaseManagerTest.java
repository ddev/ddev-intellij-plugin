package de.php_perfect.intellij.ddev.dbmanager;

import com.intellij.execution.wsl.WslPath;
import de.php_perfect.intellij.ddev.cmd.DatabaseInfo;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import static org.assertj.core.api.Assertions.assertThat;

final class DatabaseManagerTest {
    @Test
    void exposesMetadataAndLookupByNameOrLabel() {
        assertThat(DatabaseManager.IDE.kind()).isEqualTo(DatabaseManager.Kind.IDE);
        assertThat(DatabaseManager.IDE.command()).isNull();
        assertThat(DatabaseManager.IDE.addOn()).isNull();
        assertThat(DatabaseManager.IDE).hasToString("IDE Database Tool Window");

        assertThat(DatabaseManager.PHPMYADMIN.kind()).isEqualTo(DatabaseManager.Kind.ADD_ON);
        assertThat(DatabaseManager.PHPMYADMIN.command()).isEqualTo("phpmyadmin");
        assertThat(DatabaseManager.PHPMYADMIN.addOn()).isEqualTo("ddev/ddev-phpmyadmin");

        assertThat(DatabaseManager.DBEAVER.kind()).isEqualTo(DatabaseManager.Kind.HOST_COMMAND);
        assertThat(DatabaseManager.DBEAVER.command()).isEqualTo("dbeaver");
        assertThat(DatabaseManager.DBEAVER.addOn()).isNull();

        assertThat(DatabaseManager.fromValue("PHPMYADMIN")).isEqualTo(DatabaseManager.PHPMYADMIN);
        assertThat(DatabaseManager.fromValue("phpMyAdmin")).isEqualTo(DatabaseManager.PHPMYADMIN);
        assertThat(DatabaseManager.fromValue("Unknown")).isNull();
        assertThat(DatabaseManager.fromValue("")).isNull();
        assertThat(DatabaseManager.fromValue(null)).isNull();
    }

    @Test
    void excludesMysqlOnlyManagersForPostgreSql() {
        assertThat(DatabaseManager.PHPMYADMIN.supportsDatabase(DatabaseInfo.Type.POSTGRESQL)).isFalse();
        assertThat(DatabaseManager.SEQUEL_ACE.supportsDatabase(DatabaseInfo.Type.POSTGRESQL)).isFalse();
        assertThat(DatabaseManager.QUERIOUS.supportsDatabase(DatabaseInfo.Type.POSTGRESQL)).isFalse();

        assertThat(DatabaseManager.IDE.supportsDatabase(DatabaseInfo.Type.POSTGRESQL)).isTrue();
        assertThat(DatabaseManager.ADMINER.supportsDatabase(DatabaseInfo.Type.POSTGRESQL)).isTrue();
        assertThat(DatabaseManager.DBEAVER.supportsDatabase(DatabaseInfo.Type.POSTGRESQL)).isTrue();
        assertThat(DatabaseManager.TABLEPLUS.supportsDatabase(DatabaseInfo.Type.POSTGRESQL)).isTrue();
        assertThat(DatabaseManager.TABLEPRO.supportsDatabase(DatabaseInfo.Type.POSTGRESQL)).isTrue();
        assertThat(DatabaseManager.HEIDISQL.supportsDatabase(DatabaseInfo.Type.POSTGRESQL)).isTrue();

        assertThat(DatabaseManager.PHPMYADMIN.supportsDatabase(DatabaseInfo.Type.MYSQL)).isTrue();
        assertThat(DatabaseManager.PHPMYADMIN.supportsDatabase(DatabaseInfo.Type.MARIADB)).isTrue();
        assertThat(DatabaseManager.PHPMYADMIN.supportsDatabase(null)).isTrue();

        assertThat(DatabaseManager.available(null, DatabaseInfo.Type.POSTGRESQL))
                .contains(DatabaseManager.IDE, DatabaseManager.ADMINER, DatabaseManager.DBEAVER)
                .doesNotContain(DatabaseManager.PHPMYADMIN, DatabaseManager.SEQUEL_ACE, DatabaseManager.QUERIOUS);
    }

    @Test
    void tablePlusFollowsTheDdevHost() {
        try (var wsl = Mockito.mockStatic(WslPath.class)) {
            final String root = "//wsl.localhost/Ubuntu/home/shop";
            wsl.when(() -> WslPath.parseWindowsUncPath(root))
                    .thenReturn(new WslPath("\\\\wsl.localhost\\", "Ubuntu", "/home/shop"));
            assertThat(DatabaseManager.supportsTablePlus(false, "C:/sites/shop", false)).isFalse();
            assertThat(DatabaseManager.supportsTablePlus(false, root, false)).isTrue();
        }
        assertThat(DatabaseManager.supportsTablePlus(false, null, false)).isFalse();
        assertThat(DatabaseManager.supportsTablePlus(false, "/home/shop", true)).isTrue();
        assertThat(DatabaseManager.supportsTablePlus(false, "/home/shop", false)).isFalse();
        assertThat(DatabaseManager.supportsTablePlus(true, "/Users/site", false)).isTrue();
    }

    @Test
    void availableAlwaysIncludesCrossPlatformManagers() {
        assertThat(DatabaseManager.available(null))
                .contains(DatabaseManager.IDE, DatabaseManager.PHPMYADMIN, DatabaseManager.ADMINER, DatabaseManager.DBEAVER);
        for (DatabaseManager manager : DatabaseManager.values()) {
            assertThat(manager.isSupported(null)).isEqualTo(manager.isSupported(null, null));
        }
    }
}
