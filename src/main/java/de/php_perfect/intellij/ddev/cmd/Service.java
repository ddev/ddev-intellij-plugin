package de.php_perfect.intellij.ddev.cmd;

import org.jetbrains.annotations.Nullable;

import java.util.Objects;

public class Service {
    // Older versions of DDEV may omit the container status.
    private final @Nullable String status;

    private final @Nullable String fullName;

    private final @Nullable String httpsUrl;

    private final @Nullable String httpUrl;

    public Service(@Nullable String fullName, @Nullable String httpsUrl, @Nullable String httpUrl) {
        this.status = null;
        this.fullName = fullName;
        this.httpsUrl = httpsUrl;
        this.httpUrl = httpUrl;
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

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof Service service)) return false;
        return Objects.equals(status, service.status) && Objects.equals(getFullName(), service.getFullName()) && Objects.equals(getHttpUrl(), service.getHttpUrl()) && Objects.equals(getHttpsUrl(), service.getHttpsUrl());
    }

    @Override
    public int hashCode() {
        return Objects.hash(status, getFullName(), getHttpUrl(), getHttpsUrl());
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
