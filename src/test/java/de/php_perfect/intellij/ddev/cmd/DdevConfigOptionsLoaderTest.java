package de.php_perfect.intellij.ddev.cmd;

import com.intellij.openapi.progress.EmptyProgressIndicator;
import com.intellij.openapi.progress.ProcessCanceledException;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

final class DdevConfigOptionsLoaderTest extends BasePlatformTestCase {
    private static final String MINIMAL_SCHEMA = """
            {
              "properties": {
                "type": { "enum": ["php", "wordpress"] },
                "php_version": { "enum": ["8.2", "8.3"] },
                "webserver_type": { "enum": ["nginx-fpm"] },
                "nodejs_version": { "anyOf": [{ "enum": ["20", "22", "auto"] }] },
                "database": {
                  "if": { "properties": { "type": { "const": "mariadb" } } },
                  "then": { "properties": { "version": { "enum": ["10.11", "11.4"] } } }
                }
              }
            }
            """;

    @Override
    @BeforeEach
    protected void setUp() throws Exception {
        super.setUp();
    }

    @Override
    @AfterEach
    protected void tearDown() throws Exception {
        super.tearDown();
    }

    @Test
    void loadsFromFetcherAndCachesResult() {
        final AtomicInteger calls = new AtomicInteger();
        final DdevConfigOptionsLoader loader = new DdevConfigOptionsLoader(indicator -> {
            calls.incrementAndGet();
            return MINIMAL_SCHEMA;
        });

        final DdevConfigOptions first = loader.load(new EmptyProgressIndicator());
        final DdevConfigOptions second = loader.load(new EmptyProgressIndicator());

        assertThat(calls).hasValue(1);
        assertThat(second).isSameAs(first);
        assertThat(first.projectTypes()).containsExactly("php", "wordpress");
        assertThat(first.phpVersions()).containsExactly("8.3", "8.2");
        assertThat(first.databases()).containsExactly("mariadb:11.4", "mariadb:10.11");
    }

    @Test
    void fallsBackToBundledOptionsWhenFetchFails() {
        final DdevConfigOptionsLoader loader = new DdevConfigOptionsLoader(indicator -> {
            throw new IOException("offline");
        });

        final DdevConfigOptions options = loader.load(new EmptyProgressIndicator());

        assertThat(options.projectTypes()).contains("wordpress", "drupal11");
        assertThat(options.phpVersions()).isNotEmpty();
    }

    @Test
    void rethrowsCancellation() {
        final DdevConfigOptionsLoader loader = new DdevConfigOptionsLoader(indicator -> {
            throw new ProcessCanceledException();
        });

        final EmptyProgressIndicator indicator = new EmptyProgressIndicator();
        assertThatThrownBy(() -> loader.load(indicator))
                .isInstanceOf(ProcessCanceledException.class);
    }

    @Test
    void providesApplicationServiceInstance() {
        assertThat(DdevConfigOptionsLoader.getInstance()).isNotNull();
    }
}
