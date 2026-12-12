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
        projectLocks.claim("/work/site", "window-a", LIVE_PID, "ddev", true);
        projectLocks.claim("/work/site", "window-b", LIVE_PID, "ddev", true);

        assertThat(projectLocks.releaseAndCheckInUse("/work/site", "window-a", LIVE_PID, null)).isTrue();
        assertThat(projectLocks.releaseAndCheckInUse("/work/site", "window-b", LIVE_PID, null)).isFalse();
    }

    @Test
    void locksOfEndedProcessesAndOtherProjectsAreIgnored() {
        final ProjectLocks projectLocks = new ProjectLocks(this.locks);
        projectLocks.claim("/work/site", "crashed", Long.MAX_VALUE, "ddev", true);
        projectLocks.claim("/work/other", "window-b", LIVE_PID, "ddev", true);
        projectLocks.claim("/work/site", "window-a", LIVE_PID, "ddev", true);

        assertThat(projectLocks.releaseAndCheckInUse("/work/site", "window-a", LIVE_PID, null)).isFalse();
    }

    @Test
    void releaseWithoutExistingLockDirectoryReturnsFalseAndIgnoresMalformedLockFiles() throws IOException {
        final ProjectLocks projectLocks = new ProjectLocks(this.locks);

        projectLocks.claim("/work/malformed", "window-a", LIVE_PID, "ddev", true);
        try (var dirs = Files.list(this.locks)) {
            final Path projectDir = dirs.findFirst().orElseThrow();
            Files.writeString(projectDir.resolve("bad-lock.lock"), "corrupt");
        }
        assertThat(projectLocks.releaseAndCheckInUse("/work/malformed", "window-a", LIVE_PID, null)).isFalse();
        assertThat(projectLocks.releaseAndCheckInUse("/never/acquired", "window-a", LIVE_PID, null)).isFalse();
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
        assertThat(projectLocks.claim("/work/site", "window-b", LIVE_PID, "ddev", false)).isEqualTo(ProjectLocks.Claim.NONE);

        // Stale crashed lock -> pruned and does not join.
        projectLocks.claim("/work/site", "crashed", Long.MAX_VALUE, "ddev", true);
        assertThat(projectLocks.claim("/work/site", "window-b", LIVE_PID, "ddev", false)).isEqualTo(ProjectLocks.Claim.NONE);

        // Live lock held by window-a -> window-b joins, so closing window-a leaves it in use.
        projectLocks.claim("/work/site", "window-a", LIVE_PID, "ddev", true);
        assertThat(projectLocks.claim("/work/site", "window-b", LIVE_PID, "ddev", false)).isEqualTo(ProjectLocks.Claim.JOINED);
        assertThat(projectLocks.releaseAndCheckInUse("/work/site", "window-a", LIVE_PID, null)).isTrue();
        assertThat(projectLocks.releaseAndCheckInUse("/work/site", "window-b", LIVE_PID, null)).isFalse();
    }

    @Test
    void racingWindowsHaveOneStarterAndOneLastCloser() throws Exception {
        final var locksA = new ProjectLocks(this.locks);
        final var locksB = new ProjectLocks(this.locks);
        final var start = new java.util.concurrent.CountDownLatch(1);
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            final var a = pool.submit(() -> {
                start.await();
                return locksA.claim("site", "a", LIVE_PID, "ddev", true);
            });
            final var b = pool.submit(() -> {
                start.await();
                return locksB.claim("site", "b", LIVE_PID, "ddev", true);
            });
            start.countDown();
            assertThat(java.util.List.of(a.get(), b.get())).containsExactlyInAnyOrder(ProjectLocks.Claim.START, ProjectLocks.Claim.JOINED);
            final var first = pool.submit(() -> locksA.releaseAndCheckInUse("site", "a", LIVE_PID, "ddev"));
            final var second = pool.submit(() -> locksB.releaseAndCheckInUse("site", "b", LIVE_PID, "ddev"));
            assertThat(first.get()).isNotEqualTo(second.get());
        }
    }

    @Test
    void newWindowCannotTakeOverStopWithAnotherBinaryOrAMissingLock() {
        final var sessions = new ProjectLocks(this.locks);
        assertThat(sessions.claim("site", "a", LIVE_PID, "first", true)).isEqualTo(ProjectLocks.Claim.START);
        assertThat(sessions.claim("site", "b", LIVE_PID, "second", true)).isEqualTo(ProjectLocks.Claim.JOINED);
        assertThat(sessions.releaseAndCheckInUse("site", "a", LIVE_PID, "first")).isTrue();
        assertThat(sessions.releaseAndCheckInUse("site", "b", LIVE_PID, "second")).isTrue();
        assertThat(sessions.releaseAndCheckInUse("site", "b", LIVE_PID, "first")).isTrue();
    }
}
