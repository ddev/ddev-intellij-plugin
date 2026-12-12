package de.php_perfect.intellij.ddev.cmd;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.nio.file.Path;

public final class DdevConfigFiles {
    private static final String PHP_TEMPLATE = """
            ; Custom PHP configuration for this DDEV project.
            ; Settings in this file are applied to the web container.
            ; Run "ddev restart" after changing this file.
            ;
            ; Example:
            ; [PHP]
            ; memory_limit = 512M
            """;

    private DdevConfigFiles() {
    }

    public static @NotNull Path ensureCustomPhpIni(@NotNull Path projectRoot) throws IOException {
        final Path ini = projectRoot.resolve(".ddev/php/custom-php.ini");

        Files.createDirectories(ini.getParent());
        try {
            Files.writeString(ini, PHP_TEMPLATE, StandardOpenOption.CREATE_NEW);
        } catch (FileAlreadyExistsException existing) {
            if (!Files.isRegularFile(ini)) {
                throw existing;
            }
        }

        return ini;
    }

    public static @Nullable Path findWebserverConfig(@NotNull Path projectRoot, @Nullable String webserverType) {
        final Path nginx = projectRoot.resolve(".ddev/nginx_full/nginx-site.conf");

        final Path apache = projectRoot.resolve(".ddev/apache/apache-site.conf");
        // DDEV generates both files regardless of the active server.
        if (webserverType != null && !webserverType.isBlank()) {
            return switch (webserverType) {
                case "apache-fpm", "apache-cgi" -> Files.isRegularFile(apache) ? apache : null;
                case "nginx-fpm" -> Files.isRegularFile(nginx) ? nginx : null;
                default -> null;
            };
        }
        if (Files.isRegularFile(nginx)) {
            return nginx;
        }
        return Files.isRegularFile(apache) ? apache : null;
    }
}
