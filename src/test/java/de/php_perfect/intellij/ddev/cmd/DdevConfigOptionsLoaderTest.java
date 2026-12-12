package de.php_perfect.intellij.ddev.cmd;

import com.intellij.openapi.progress.EmptyProgressIndicator;
import com.intellij.openapi.progress.ProcessCanceledException;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import de.php_perfect.intellij.ddev.actions.DdevStateStub;
import de.php_perfect.intellij.ddev.state.State;
import de.php_perfect.intellij.ddev.version.Version;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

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
    void loadsPinnedReleaseTagFromFetcherAndCachesPerTag() {
        final AtomicInteger calls = new AtomicInteger();
        final List<String> urls = new ArrayList<>();
        final DdevConfigOptionsLoader loader = new DdevConfigOptionsLoader((url, indicator) -> {
            calls.incrementAndGet();
            urls.add(url);
            return MINIMAL_SCHEMA;
        });
        final State state = DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, null).getState();
        Mockito.when(state.getDdevVersion()).thenReturn(new Version("1.24.7"));

        final DdevConfigOptions first = loader.load(getProject(), new EmptyProgressIndicator());
        final DdevConfigOptions second = loader.load(new Version("v1.24.7"), new EmptyProgressIndicator());

        assertThat(calls).hasValue(1);
        assertThat(urls).containsExactly("https://raw.githubusercontent.com/ddev/ddev/v1.24.7/pkg/ddevapp/schema.json");
        assertThat(second).isSameAs(first);
        assertThat(first.projectTypes()).containsExactly("php", "wordpress");
        assertThat(first.phpVersions()).containsExactly("8.3", "8.2");
        assertThat(first.databases()).containsExactly("mariadb:11.4", "mariadb:10.11");
    }

    @Test
    void usesBundledFallbackWhenVersionIsUnknownOrHead() {
        final AtomicInteger calls = new AtomicInteger();
        final DdevConfigOptionsLoader loader = new DdevConfigOptionsLoader((url, indicator) -> {
            calls.incrementAndGet();
            return MINIMAL_SCHEMA;
        });

        final DdevConfigOptions withoutVersion = loader.load(new EmptyProgressIndicator());
        final DdevConfigOptions headVersion = loader.load(new Version("v1.24.4-36-ge74e3a95f"), new EmptyProgressIndicator());

        assertThat(calls).hasValue(0);
        assertThat(withoutVersion.projectTypes()).contains("wordpress", "drupal11");
        assertThat(headVersion.phpVersions()).isNotEmpty();
    }

    @Test
    void fallsBackToBundledOptionsWhenFetchFailsAndRetriesAfterBackoff() {
        final AtomicInteger calls = new AtomicInteger();
        final AtomicLong now = new AtomicLong(1_000L);
        final DdevConfigOptionsLoader loader = new DdevConfigOptionsLoader((url, indicator) -> {
            if (calls.incrementAndGet() == 1) {
                throw new IOException("offline");
            }
            return MINIMAL_SCHEMA;
        }, now::get);

        final DdevConfigOptions fallback = loader.load(new Version("v1.24.7"), new EmptyProgressIndicator());
        assertThat(fallback.projectTypes()).contains("wordpress", "drupal11");
        assertThat(fallback.phpVersions()).isNotEmpty();

        // Immediate retry is suppressed during the failure backoff window.
        final DdevConfigOptions duringBackoff = loader.load(new Version("v1.24.7"), new EmptyProgressIndicator());
        assertThat(calls).hasValue(1);
        assertThat(duringBackoff.projectTypes()).contains("wordpress", "drupal11");

        now.addAndGet(DdevConfigOptionsLoader.FAILURE_BACKOFF_NANOS);
        final DdevConfigOptions recovered = loader.load(new Version("v1.24.7"), new EmptyProgressIndicator());
        assertThat(calls).hasValue(2);
        assertThat(recovered.projectTypes()).containsExactly("php", "wordpress");
    }

    @Test
    void rethrowsCancellation() {
        final DdevConfigOptionsLoader loader = new DdevConfigOptionsLoader((url, indicator) -> {
            throw new ProcessCanceledException();
        });

        final EmptyProgressIndicator indicator = new EmptyProgressIndicator();
        final Version version = new Version("v1.24.7");
        assertThatThrownBy(() -> loader.load(version, indicator))
                .isInstanceOf(ProcessCanceledException.class);
    }

    @Test
    void fallsBackPerCategoryWhenOlderSchemaOmitsEnums() {
        final String legacySchema = """
                {
                  "properties": {
                    "type": { "enum": ["php", "drupal11"] },
                    "php_version": { "enum": ["8.2", "8.4"] },
                    "webserver_type": { "enum": ["nginx-fpm"] },
                    "nodejs_version": { "type": "string" },
                    "database": { "type": "object" }
                  }
                }
                """;
        final DdevConfigOptionsLoader loader = new DdevConfigOptionsLoader((url, indicator) -> legacySchema);

        final DdevConfigOptions loaded = loader.load(new Version("1.25.0"), new EmptyProgressIndicator());

        assertThat(loaded.projectTypes()).containsExactly("php", "drupal11");
        assertThat(loaded.phpVersions()).containsExactly("8.4", "8.2");
        assertThat(loaded.nodejsVersions()).isNotEmpty();
        assertThat(loaded.databases()).isNotEmpty();
    }

    @Test
    void providesApplicationServiceInstance() {
        assertThat(DdevConfigOptionsLoader.getInstance()).isNotNull();
    }
}
