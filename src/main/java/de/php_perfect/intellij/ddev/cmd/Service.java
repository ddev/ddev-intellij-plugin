package de.php_perfect.intellij.ddev.cmd;

import org.jetbrains.annotations.Nullable;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Objects;

public class Service {
    // Older versions of DDEV may omit the container status.
    private final @Nullable String status;

    private final @Nullable String fullName;

    private final @Nullable String httpsUrl;

    private final @Nullable String httpUrl;

    // Routerless DDEV installations expose mapped host ports instead of router URLs.
    private final @Nullable String hostHttpsUrl;
    private final @Nullable String hostHttpUrl;

    public Service(@Nullable String fullName, @Nullable String httpsUrl, @Nullable String httpUrl) {
        this.status = null;
        this.fullName = fullName;
        this.httpsUrl = httpsUrl;
        this.httpUrl = httpUrl;
        this.hostHttpsUrl = null;
        this.hostHttpUrl = null;
    }

    public boolean isTerminalAvailable() {
        return status == null || status.isBlank() || "running".equals(status);
    }

    public @Nullable String getFullName() {
        return fullName;
    }

    public @Nullable String getHttpUrl() {
        return httpUrl;
    }

    public @Nullable String getHttpsUrl() {
        return httpsUrl;
    }

    public @Nullable String getPreferredUrl() {
        // Prefer router URLs (HTTPS first). Without a router, DDEV uses host_http_url because host_https_url has a self-signed cert.
        for (String candidate : new String[]{this.httpsUrl, this.httpUrl, this.hostHttpUrl, this.hostHttpsUrl}) {
            if (candidate == null || candidate.isBlank()) {
                continue;
            }
            final String address = candidate.strip();
            if (isWebAddress(address)) {
                return address;
            }
        }
        return null;
    }

    private static boolean isWebAddress(String address) {
        try {
            final URI uri = new URI(address);
            return ("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))
                    && uri.getHost() != null;
        } catch (URISyntaxException ignored) {
            return false;
        }
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof Service service)) return false;
        return Objects.equals(this.status, service.status)
                && Objects.equals(getFullName(), service.getFullName())
                && Objects.equals(getHttpUrl(), service.getHttpUrl()) && Objects.equals(getHttpsUrl(), service.getHttpsUrl())
                && Objects.equals(this.hostHttpUrl, service.hostHttpUrl) && Objects.equals(this.hostHttpsUrl, service.hostHttpsUrl);
    }

    @Override
    public int hashCode() {
        return Objects.hash(this.status, getFullName(), getHttpUrl(), getHttpsUrl(), this.hostHttpUrl, this.hostHttpsUrl);
    }

    @Override
    public String toString() {
        return "Service{" +
                "fullName='" + fullName + '\'' +
                ", httpUrl='" + httpUrl + '\'' +
                ", httpsUrl='" + httpsUrl + '\'' +
                '}';
    }
}
