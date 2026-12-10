package de.php_perfect.intellij.ddev.cmd;

import com.google.gson.annotations.SerializedName;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;

/**
 * A DDEV project as returned by {@code ddev list}.
 */
public final class DdevProject {
    private final @Nullable String name;

    @SerializedName("approot")
    private final @Nullable String appRoot;

    @SerializedName("shortroot")
    private final @Nullable String shortRoot;

    private final @Nullable Description.Status status;

    private final @Nullable String statusDesc;

    private final @Nullable String type;

    private final @Nullable String primaryUrl;

    private final @Nullable String docroot;

    private DdevProject(@NotNull Builder builder) {
        this.name = builder.name;
        this.appRoot = builder.appRoot;
        this.shortRoot = builder.shortRoot;
        this.status = builder.status;
        this.statusDesc = builder.statusDesc;
        this.type = builder.type;
        this.primaryUrl = builder.primaryUrl;
        this.docroot = builder.docroot;
    }

    public static @NotNull Builder builder() {
        return new Builder();
    }

    public @Nullable String getName() {
        return this.name;
    }

    public @Nullable String getAppRoot() {
        return this.appRoot;
    }

    public @NotNull DdevProject withAppRoot(@Nullable String appRoot) {
        return builder()
                .name(this.name)
                .appRoot(appRoot)
                .shortRoot(this.shortRoot)
                .status(this.status)
                .statusDesc(this.statusDesc)
                .type(this.type)
                .primaryUrl(this.primaryUrl)
                .docroot(this.docroot)
                .build();
    }

    public @Nullable String getDocroot() {
        return this.docroot;
    }

    public @Nullable String getShortRoot() {
        return this.shortRoot;
    }

    public @Nullable Description.Status getStatus() {
        return this.status;
    }

    public @Nullable String getStatusDesc() {
        return this.statusDesc;
    }

    public @Nullable String getType() {
        return this.type;
    }

    public @Nullable String getPrimaryUrl() {
        return this.primaryUrl;
    }

    public boolean isRunning() {
        return this.status == Description.Status.RUNNING;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        DdevProject that = (DdevProject) o;
        return Objects.equals(this.name, that.name) && Objects.equals(this.appRoot, that.appRoot)
                && Objects.equals(this.shortRoot, that.shortRoot) && this.status == that.status
                && Objects.equals(this.statusDesc, that.statusDesc) && Objects.equals(this.type, that.type)
                && Objects.equals(this.primaryUrl, that.primaryUrl) && Objects.equals(this.docroot, that.docroot);
    }

    @Override
    public int hashCode() {
        return Objects.hash(this.name, this.appRoot, this.shortRoot, this.status, this.statusDesc, this.type, this.primaryUrl, this.docroot);
    }

    @Override
    public String toString() {
        return "DdevProject{" +
                "name='" + this.name + '\'' +
                ", appRoot='" + this.appRoot + '\'' +
                ", docroot='" + this.docroot + '\'' +
                ", shortRoot='" + this.shortRoot + '\'' +
                ", status=" + this.status +
                ", statusDesc='" + this.statusDesc + '\'' +
                ", type='" + this.type + '\'' +
                ", primaryUrl='" + this.primaryUrl + '\'' +
                '}';
    }

    public static final class Builder {
        private @Nullable String name;
        private @Nullable String appRoot;
        private @Nullable String shortRoot;
        private @Nullable Description.Status status;
        private @Nullable String statusDesc;
        private @Nullable String type;
        private @Nullable String primaryUrl;
        private @Nullable String docroot;

        private Builder() {
        }

        public @NotNull Builder name(@Nullable String name) {
            this.name = name;
            return this;
        }

        public @NotNull Builder appRoot(@Nullable String appRoot) {
            this.appRoot = appRoot;
            return this;
        }

        public @NotNull Builder shortRoot(@Nullable String shortRoot) {
            this.shortRoot = shortRoot;
            return this;
        }

        public @NotNull Builder status(@Nullable Description.Status status) {
            this.status = status;
            return this;
        }

        public @NotNull Builder statusDesc(@Nullable String statusDesc) {
            this.statusDesc = statusDesc;
            return this;
        }

        public @NotNull Builder type(@Nullable String type) {
            this.type = type;
            return this;
        }

        public @NotNull Builder primaryUrl(@Nullable String primaryUrl) {
            this.primaryUrl = primaryUrl;
            return this;
        }

        public @NotNull Builder docroot(@Nullable String docroot) {
            this.docroot = docroot;
            return this;
        }

        public @NotNull DdevProject build() {
            return new DdevProject(this);
        }
    }
}
