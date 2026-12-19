package de.php_perfect.intellij.ddev.cmd;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

final class ShareProvidersTest {
    @Test
    void returnsBuiltInProvidersWhenDirectoryIsMissingOrInvalid(@TempDir Path projectRoot) {
        Assertions.assertEquals(List.of("ngrok", "cloudflared"), ShareProviders.list(null));
        Assertions.assertEquals(List.of("ngrok", "cloudflared"), ShareProviders.list("   "));
        Assertions.assertEquals(List.of("ngrok", "cloudflared"), ShareProviders.list(projectRoot.toString()));
        Assertions.assertEquals(List.of("ngrok", "cloudflared"), ShareProviders.list("invalid\0path"));
    }

    @Test
    void appendsSortedCustomShareProviderScripts(@TempDir Path projectRoot) throws IOException {
        final Path providersDir = projectRoot.resolve(".ddev").resolve("share-providers");
        Files.createDirectories(providersDir);
        Files.writeString(providersDir.resolve("zrok.sh"), "#!/bin/sh\n");
        Files.writeString(providersDir.resolve("bore.sh"), "#!/bin/sh\n");
        Files.writeString(providersDir.resolve("ngrok.sh"), "#!/bin/sh\n");
        Files.writeString(providersDir.resolve("README.md"), "docs");
        Files.createDirectories(providersDir.resolve("nested.sh"));

        Assertions.assertEquals(
                List.of("ngrok", "cloudflared", "bore", "zrok"),
                ShareProviders.list(projectRoot.toString())
        );
    }
}
