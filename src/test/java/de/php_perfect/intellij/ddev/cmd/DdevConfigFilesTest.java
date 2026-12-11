package de.php_perfect.intellij.ddev.cmd;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

final class DdevConfigFilesTest {
    @TempDir
    private Path projectRoot;

    @Test
    void createsAReusableCustomPhpConfiguration() throws Exception {
        final Path ini = DdevConfigFiles.ensureCustomPhpIni(this.projectRoot);

        assertThat(ini).exists();
        assertThat(Files.readString(ini)).contains("memory_limit = 512M");
        Files.writeString(ini, "memory_limit = 1G\n");
        assertThat(DdevConfigFiles.ensureCustomPhpIni(this.projectRoot)).hasContent("memory_limit = 1G\n");
    }

    @Test
    void selectsTheEffectiveWebserverWhenBothGeneratedConfigsExist() throws Exception {
        final Path nginx = Files.createDirectories(this.projectRoot.resolve(".ddev/nginx_full"))
                .resolve("nginx-site.conf");
        Files.createFile(nginx);
        final Path apache = Files.createDirectories(this.projectRoot.resolve(".ddev/apache"))
                .resolve("apache-site.conf");
        Files.createFile(apache);

        assertThat(DdevConfigFiles.findWebserverConfig(this.projectRoot, "apache-fpm")).isEqualTo(apache);
        assertThat(DdevConfigFiles.findWebserverConfig(this.projectRoot, "nginx-fpm")).isEqualTo(nginx);
        assertThat(DdevConfigFiles.findWebserverConfig(this.projectRoot, "generic")).isNull();
        assertThat(DdevConfigFiles.findWebserverConfig(this.projectRoot, null)).isEqualTo(nginx);
        Files.delete(nginx);
        assertThat(DdevConfigFiles.findWebserverConfig(this.projectRoot, "nginx-fpm")).isNull();
        assertThat(DdevConfigFiles.findWebserverConfig(this.projectRoot, null)).isEqualTo(apache);
    }

    @Test
    void doesNotReturnADirectoryAsAnIniFile() throws Exception {
        Files.createDirectories(this.projectRoot.resolve(".ddev/php/custom-php.ini"));
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> DdevConfigFiles.ensureCustomPhpIni(this.projectRoot))
                .isInstanceOf(java.io.IOException.class);
    }
}
