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
        assertThat(ProjectLocks.shared().locksDirectory()
                .startsWith(Path.of(System.getProperty("user.home"), ".ddev"))).isFalse();
    }

    @Test
    void resolvesOsStandardCacheDirectoriesWithoutUsingDdevHome() {
        final Path home = this.locks.resolve("home");
        final Path customAppData = this.locks.resolve("appdata");
        final Path customXdg = this.locks.resolve("xdg");

        assertThat(ProjectLocks.resolveLocksDirectory(true, false, home.toString(), customAppData.toString(), null))
                .isEqualTo(customAppData.resolve("ddev-intellij-plugin").resolve("locks"));
        assertThat(ProjectLocks.resolveLocksDirectory(true, false, home.toString(), "  ", null))
                .isEqualTo(home.resolve("AppData").resolve("Local").resolve("ddev-intellij-plugin").resolve("locks"));
        assertThat(ProjectLocks.resolveLocksDirectory(true, false, home.toString(), null, null))
                .isEqualTo(home.resolve("AppData").resolve("Local").resolve("ddev-intellij-plugin").resolve("locks"));
        assertThat(ProjectLocks.resolveLocksDirectory(false, true, home.toString(), null, null))
                .isEqualTo(home.resolve("Library").resolve("Caches").resolve("ddev-intellij-plugin").resolve("locks"));
        assertThat(ProjectLocks.resolveLocksDirectory(false, false, home.toString(), null, customXdg.toString()))
                .isEqualTo(customXdg.resolve("ddev-intellij-plugin").resolve("locks"));
        assertThat(ProjectLocks.resolveLocksDirectory(false, false, home.toString(), null, ""))
                .isEqualTo(home.resolve(".cache").resolve("ddev-intellij-plugin").resolve("locks"));
        assertThat(ProjectLocks.resolveLocksDirectory(false, false, home.toString(), null, null))
                .isEqualTo(home.resolve(".cache").resolve("ddev-intellij-plugin").resolve("locks"));

        AutoStartStop.StopListener.awaitPendingStops();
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
