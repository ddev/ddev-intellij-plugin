package de.php_perfect.intellij.ddev.dbmanager;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

final class DatabaseManagerTest {
    @Test
    void exposesMetadataAndLookupByLabel() {
        assertThat(DatabaseManager.IDE.kind()).isEqualTo(DatabaseManager.Kind.IDE);
        assertThat(DatabaseManager.IDE.command()).isNull();
        assertThat(DatabaseManager.IDE.addOn()).isNull();
        assertThat(DatabaseManager.IDE.toString()).isEqualTo("IDE Database Tool Window");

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
    void availableAlwaysIncludesCrossPlatformManagers() {
        assertThat(DatabaseManager.available())
                .contains(DatabaseManager.IDE, DatabaseManager.PHPMYADMIN, DatabaseManager.ADMINER, DatabaseManager.DBEAVER);
    }
}
