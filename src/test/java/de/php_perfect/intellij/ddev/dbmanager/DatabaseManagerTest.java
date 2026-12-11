package de.php_perfect.intellij.ddev.dbmanager;

import com.intellij.execution.wsl.WslPath;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import static org.assertj.core.api.Assertions.assertThat;

final class DatabaseManagerTest {
    @Test
    void exposesMetadataAndLookupByLabel() {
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

        assertThat(DatabaseManager.fromValue("phpMyAdmin")).isEqualTo(DatabaseManager.PHPMYADMIN);
        assertThat(DatabaseManager.fromValue("Unknown")).isNull();
        assertThat(DatabaseManager.fromValue(null)).isNull();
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
        assertThat(DatabaseManager.supportsTablePlus(false, "/home/shop", true)).isTrue();
        assertThat(DatabaseManager.supportsTablePlus(false, "/home/shop", false)).isFalse();
        assertThat(DatabaseManager.supportsTablePlus(true, "/Users/site", false)).isTrue();
    }

    @Test
    void availableAlwaysIncludesCrossPlatformManagers() {
        assertThat(DatabaseManager.available(null))
                .contains(DatabaseManager.IDE, DatabaseManager.PHPMYADMIN, DatabaseManager.ADMINER, DatabaseManager.DBEAVER);
    }
}
