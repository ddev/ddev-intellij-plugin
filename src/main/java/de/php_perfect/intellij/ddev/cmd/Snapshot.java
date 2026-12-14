package de.php_perfect.intellij.ddev.cmd;

import com.google.gson.annotations.SerializedName;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * A database snapshot as returned by {@code ddev snapshot --list}.
 * DDEV serializes these with capitalized JSON keys. Since DDEV 1.25.6, sibling Git worktree
 * snapshots are included with {@code Label}, {@code Path}, and {@code SourceRoot}; older
 * versions omit those fields.
 */
public record Snapshot(
        @SerializedName("Name") @Nullable String name,
        @SerializedName("Created") @Nullable String created,
        @SerializedName("Label") @Nullable String label,
        @SerializedName("Path") @Nullable String path,
        @SerializedName("SourceRoot") @Nullable String sourceRoot
) {
    public Snapshot(@Nullable String name, @Nullable String created) {
        this(name, created, null, null, null);
    }

    /**
     * DDEV interprets bare names starting with {@code -} (such as {@code --latest}) as CLI flags,
     * and resolves {@code .}, {@code ..}, or path separators relative to {@code .ddev/db_snapshots}
     * during cleanup.
     */
    public boolean hasUsableName() {
        return isSafeSnapshotName(this.name);
    }

    /**
     * Returns whether this snapshot belongs to the current project rather than a sibling Git worktree.
     * DDEV sets {@code Path} to the bare snapshot name for local snapshots and to an absolute file path
     * for sibling worktree snapshots; older DDEV versions omit {@code Path}.
     */
    public boolean isLocal() {
        return this.path == null || this.path.isBlank() || this.path.equals(this.name);
    }

    /**
     * Returns the display label shown in the UI, falling back to {@link #name()} for older DDEV responses.
     */
    public @Nullable String displayLabel() {
        return this.label != null && !this.label.isBlank() ? this.label : this.name;
    }

    /**
     * Returns the argument to pass to {@code ddev snapshot restore}: the absolute path for sibling
     * worktree snapshots, or the bare name for local snapshots and older DDEV responses.
     */
    public @Nullable String restoreTarget() {
        return this.path != null && !this.path.isBlank() ? this.path : this.name;
    }

    public boolean hasUsableRestoreTarget() {
        final String target = this.restoreTarget();
        return this.isLocal() ? isSafeSnapshotName(target) : isSafeRestoreTarget(target);
    }

    public static boolean isSafeSnapshotName(@Nullable String value) {
        return value != null
                && !value.isBlank()
                && !value.startsWith("-")
                && !".".equals(value)
                && !"..".equals(value)
                && value.indexOf('/') < 0
                && value.indexOf('\\') < 0;
    }

    public static boolean isSafeRestoreTarget(@Nullable String value) {
        return value != null
                && !value.isBlank()
                && !value.startsWith("-")
                && !hasDotSegment(value);
    }

    private static boolean hasDotSegment(@NotNull String value) {
        for (final String segment : value.split("[/\\\\]", -1)) {
            if (".".equals(segment) || "..".equals(segment)) {
                return true;
            }
        }
        return false;
    }
}
