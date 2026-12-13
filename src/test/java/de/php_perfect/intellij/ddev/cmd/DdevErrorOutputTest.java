package de.php_perfect.intellij.ddev.cmd;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

final class DdevErrorOutputTest {
    @Test
    void extractsFatalMessageFromJsonOutput() {
        final String stderr = """
                {"level":"warning","msg":"Docker is slow","time":"2026-09-26T19:45:49+02:00"}
                {"level":"fatal","msg":"a project (web container) in running state already exists","time":"2026-09-26T19:45:50+02:00"}
                """;

        Assertions.assertEquals("a project (web container) in running state already exists", DdevErrorOutput.extractMessage(stderr));
    }

    @Test
    void usesPlainTextOutput() {
        Assertions.assertEquals("zsh:1: no such file or directory: /usr/local/bin/ddev",
                DdevErrorOutput.extractMessage("zsh:1: no such file or directory: /usr/local/bin/ddev\n"));
    }

    @Test
    void ignoresNonErrorJsonLines() {
        Assertions.assertNull(DdevErrorOutput.extractMessage("{\"level\":\"info\",\"msg\":\"Starting\"}\n"));
    }

    @Test
    void emptyOutput() {
        Assertions.assertNull(DdevErrorOutput.extractMessage(""));
    }

    @Test
    void keepsBrokenJsonAsPlainText() {
        Assertions.assertEquals("{\"level\":\"fatal\"", DdevErrorOutput.extractMessage("{\"level\":\"fatal\"\n"));
    }

    @Test
    void ignoresErrorLinesWithoutMessage() {
        Assertions.assertNull(DdevErrorOutput.extractMessage("{\"level\":\"error\",\"msg\":{\"text\":\"x\"}}\n{\"msg\":\"no level\"}\n"));
    }

    @Test
    void redactsCredentialsInJsonErrorMessages() {
        final String stderr = """
                {"level":"fatal","msg":"failed to pull https://user:pull-secret@registry.example.test/app?token=tok-123 with Authorization: Bearer bearer-secret"}
                """;

        final String message = DdevErrorOutput.extractMessage(stderr);

        Assertions.assertNotNull(message);
        Assertions.assertTrue(message.contains("failed to pull https://<redacted>@registry.example.test/app?token=<redacted>"), message);
        Assertions.assertTrue(message.contains("Authorization: <redacted>"), message);
        Assertions.assertFalse(message.contains("pull-secret"), message);
        Assertions.assertFalse(message.contains("tok-123"), message);
        Assertions.assertFalse(message.contains("bearer-secret"), message);
    }

    @Test
    void redactsCredentialsInPlainTextErrors() {
        final String stderr = "proxy error: https://alice:proxy-secret@proxy.internal:8080\n"
                + "DB_PASSWORD=plain-secret --token cli-secret\n";

        final String message = DdevErrorOutput.extractMessage(stderr);

        Assertions.assertNotNull(message);
        Assertions.assertTrue(message.contains("https://<redacted>@proxy.internal:8080"), message);
        Assertions.assertTrue(message.contains("DB_PASSWORD=<redacted>"), message);
        Assertions.assertTrue(message.contains("--token <redacted>"), message);
        Assertions.assertFalse(message.contains("proxy-secret"), message);
        Assertions.assertFalse(message.contains("plain-secret"), message);
        Assertions.assertFalse(message.contains("cli-secret"), message);
    }
}
