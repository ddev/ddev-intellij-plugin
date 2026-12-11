package de.php_perfect.intellij.ddev.cmd;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.progress.ProcessCanceledException;
import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.project.Project;
import com.intellij.util.io.HttpRequests;
import de.php_perfect.intellij.ddev.state.DdevStateManager;
import de.php_perfect.intellij.ddev.version.Version;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongSupplier;

/**
 * Loads and caches the upstream DDEV configuration schema pinned to the installed DDEV release tag,
 * falling back to the bundled choices when offline or when no release version is known.
 */
@Service(Service.Level.APP)
public final class DdevConfigOptionsLoader {
    @FunctionalInterface
    interface SchemaFetcher {
        @NotNull String fetch(@NotNull String url, @NotNull ProgressIndicator indicator) throws IOException;
    }

    private static final @NotNull String SCHEMA_URL_TEMPLATE =
            "https://raw.githubusercontent.com/ddev/ddev/%s/pkg/ddevapp/schema.json";
    private static final @NotNull String FALLBACK_RESOURCE = "/ddev/config-options.json";
    static final long FAILURE_BACKOFF_NANOS = TimeUnit.MINUTES.toNanos(5);
    private static final @NotNull Logger LOG = Logger.getInstance(DdevConfigOptionsLoader.class);

    private final @NotNull Map<String, DdevConfigOptions> cachedByTag = new ConcurrentHashMap<>();
    private final @NotNull Map<String, Long> failedUntilByTag = new ConcurrentHashMap<>();
    private final @NotNull SchemaFetcher fetcher;
    private final @NotNull LongSupplier nanoClock;
    private final @NotNull AtomicReference<DdevConfigOptions> bundledFallback = new AtomicReference<>();

    public DdevConfigOptionsLoader() {
        this((url, indicator) -> HttpRequests.request(url).accept("application/json").readString(indicator), System::nanoTime);
    }

    DdevConfigOptionsLoader(@NotNull SchemaFetcher fetcher) {
        this(fetcher, System::nanoTime);
    }

    DdevConfigOptionsLoader(@NotNull SchemaFetcher fetcher, @NotNull LongSupplier nanoClock) {
        this.fetcher = fetcher;
        this.nanoClock = nanoClock;
    }

    public @NotNull DdevConfigOptions load(@NotNull Project project, @NotNull ProgressIndicator indicator) {
        final Version version = DdevStateManager.getInstance(project).getState().getDdevVersion();
        return this.load(version, indicator);
    }

    public @NotNull DdevConfigOptions load(@NotNull ProgressIndicator indicator) {
        return this.load((Version) null, indicator);
    }

    public @NotNull DdevConfigOptions load(@Nullable Version version, @NotNull ProgressIndicator indicator) {
        indicator.checkCanceled();
        final String tag = releaseTag(version);
        if (tag == null) {
            return getBundledFallback();
        }

        final DdevConfigOptions existing = this.cachedByTag.get(tag);
        if (existing != null) {
            return existing;
        }
        final Long retryAfter = this.failedUntilByTag.get(tag);
        if (retryAfter != null && this.nanoClock.getAsLong() < retryAfter) {
            return getBundledFallback();
        }

        final String url = String.format(SCHEMA_URL_TEMPLATE, tag);
        try {
            final DdevConfigOptions loaded = DdevConfigOptions.parse(this.fetcher.fetch(url, indicator))
                    .withDefaults(getBundledFallback());
            this.failedUntilByTag.remove(tag);
            final DdevConfigOptions previous = this.cachedByTag.putIfAbsent(tag, loaded);
            return previous != null ? previous : loaded;
        } catch (ProcessCanceledException exception) {
            throw exception;
        } catch (IOException | RuntimeException exception) {
            this.failedUntilByTag.put(tag, this.nanoClock.getAsLong() + FAILURE_BACKOFF_NANOS);
            LOG.warn("Unable to load DDEV configuration schema for " + tag + "; using bundled choices", exception);
            return getBundledFallback();
        }
    }

    private @NotNull DdevConfigOptions getBundledFallback() {
        return this.bundledFallback.updateAndGet(existing -> existing != null ? existing : loadBundledFallback());
    }

    static @Nullable String releaseTag(@Nullable Version version) {
        if (version == null || version.isHeadVersion()) {
            return null;
        }
        final String raw = version.toString().trim();
        if (raw.isEmpty()) {
            return null;
        }
        return raw.startsWith("v") ? raw : "v" + raw;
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
