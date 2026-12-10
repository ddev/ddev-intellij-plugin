package de.php_perfect.intellij.ddev.state;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

final class ProjectLocksTest {
    private static final long LIVE_PID = ProcessHandle.current().pid();

    @TempDir
    private Path locks;

    @Test
    void theProjectStaysInUseWhileAnotherWindowHoldsIt() {
        final ProjectLocks projectLocks = new ProjectLocks(this.locks);
        projectLocks.acquire("/work/site", "window-a", LIVE_PID);
        projectLocks.acquire("/work/site", "window-b", LIVE_PID);

        assertThat(projectLocks.releaseAndCheckInUse("/work/site", "window-a", LIVE_PID)).isTrue();
        assertThat(projectLocks.releaseAndCheckInUse("/work/site", "window-b", LIVE_PID)).isFalse();
    }

    @Test
    void locksOfEndedProcessesAndOtherProjectsAreIgnored() {
        final ProjectLocks projectLocks = new ProjectLocks(this.locks);
        projectLocks.acquire("/work/site", "crashed", Long.MAX_VALUE);
        projectLocks.acquire("/work/other", "window-b", LIVE_PID);
        projectLocks.acquire("/work/site", "window-a", LIVE_PID);

        assertThat(projectLocks.releaseAndCheckInUse("/work/site", "window-a", LIVE_PID)).isFalse();
    }

    @Test
    void releaseWithoutExistingLockDirectoryReturnsFalseAndIgnoresMalformedLockFiles() throws IOException {
        final ProjectLocks projectLocks = new ProjectLocks(this.locks);
        assertThat(projectLocks.releaseAndCheckInUse("/never/acquired", "window-a", LIVE_PID)).isFalse();

        projectLocks.acquire("/work/malformed", "window-a", LIVE_PID);
        try (var dirs = Files.list(this.locks)) {
            final Path projectDir = dirs.findFirst().orElseThrow();
            Files.writeString(projectDir.resolve("bad-lock.lock"), "corrupt");
        }
        assertThat(projectLocks.releaseAndCheckInUse("/work/malformed", "window-a", LIVE_PID)).isFalse();
        assertThat(ProjectLocks.shared().getLocksDirectory()
                .startsWith(Path.of(System.getProperty("user.home"), ".ddev"))).isFalse();
    }

    @Test
    void joinIfActiveOnlyJoinsLiveSessions() {
        final ProjectLocks projectLocks = new ProjectLocks(this.locks);

        // No lock yet (manually started outside IDE) -> does not join.
        assertThat(projectLocks.joinIfActive("/work/site", "window-b", LIVE_PID)).isFalse();

        // Stale crashed lock -> pruned and does not join.
        projectLocks.acquire("/work/site", "crashed", Long.MAX_VALUE);
        assertThat(projectLocks.joinIfActive("/work/site", "window-b", LIVE_PID)).isFalse();

        // Live lock held by window-a -> window-b joins, so closing window-a leaves it in use.
        projectLocks.acquire("/work/site", "window-a", LIVE_PID);
        assertThat(projectLocks.joinIfActive("/work/site", "window-b", LIVE_PID)).isTrue();
        assertThat(projectLocks.releaseAndCheckInUse("/work/site", "window-a", LIVE_PID)).isTrue();
        assertThat(projectLocks.releaseAndCheckInUse("/work/site", "window-b", LIVE_PID)).isFalse();
    }
}
