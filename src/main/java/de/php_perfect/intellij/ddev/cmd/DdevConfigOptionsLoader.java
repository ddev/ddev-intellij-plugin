package de.php_perfect.intellij.ddev.cmd;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.progress.ProcessCanceledException;
import com.intellij.util.io.HttpRequests;
import org.jetbrains.annotations.NotNull;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

/** Loads and caches the same upstream DDEV schema used by the VS Code extension. */
@Service(Service.Level.APP)
public final class DdevConfigOptionsLoader {
    @FunctionalInterface
    interface SchemaFetcher {
        @NotNull String fetch(@NotNull ProgressIndicator indicator) throws IOException;
    }

    private static final @NotNull String SCHEMA_URL =
            "https://raw.githubusercontent.com/ddev/ddev/main/pkg/ddevapp/schema.json";
    private static final @NotNull String FALLBACK_RESOURCE = "/ddev/config-options.json";
    private static final @NotNull Logger LOG = Logger.getInstance(DdevConfigOptionsLoader.class);

    private final @NotNull AtomicReference<DdevConfigOptions> cached = new AtomicReference<>();
    private final @NotNull SchemaFetcher fetcher;

    public DdevConfigOptionsLoader() {
        this(indicator -> HttpRequests.request(SCHEMA_URL).accept("application/json").readString(indicator));
    }

    DdevConfigOptionsLoader(@NotNull SchemaFetcher fetcher) {
        this.fetcher = fetcher;
    }

    public @NotNull DdevConfigOptions load(@NotNull ProgressIndicator indicator) {
        final DdevConfigOptions existing = this.cached.get();

        if (existing != null) {
            return existing;
        }

        indicator.checkCanceled();

        DdevConfigOptions loaded;
        try {
            loaded = DdevConfigOptions.parse(this.fetcher.fetch(indicator));
        } catch (ProcessCanceledException exception) {
            throw exception;
        } catch (IOException | RuntimeException exception) {
            LOG.warn("Unable to load the current DDEV configuration schema; using bundled choices", exception);
            loaded = loadBundledFallback();
        }

        this.cached.compareAndSet(null, loaded);
        return this.cached.get();
    }

    public static @NotNull DdevConfigOptionsLoader getInstance() {
        return ApplicationManager.getApplication().getService(DdevConfigOptionsLoader.class);
    }

    static @NotNull DdevConfigOptions loadBundledFallback() {
        try (InputStream stream = DdevConfigOptionsLoader.class.getResourceAsStream(FALLBACK_RESOURCE)) {
            if (stream == null) {
                throw new IllegalStateException("Missing bundled DDEV configuration options: " + FALLBACK_RESOURCE);
            }
            return DdevConfigOptions.parseSnapshot(new String(stream.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException exception) {
            throw new IllegalStateException("Could not read bundled DDEV configuration options", exception);
        }
    }
}
