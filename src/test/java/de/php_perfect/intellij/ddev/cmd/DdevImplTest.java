package de.php_perfect.intellij.ddev.cmd;

import com.intellij.execution.ExecutionException;
import com.intellij.execution.process.ProcessOutput;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.project.Project;
import com.intellij.execution.wsl.WslPath;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import de.php_perfect.intellij.ddev.version.Version;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;

import static org.mockito.Mockito.*;

final class DdevImplTest extends BasePlatformTestCase {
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

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"level\":\"warning\",\"msg\":\"project lookup failed\"}",
            "{\"raw\":[{\"status\":\"running\",\"approot\":\"/work/site\"}]}",
            "{\"level\":\"warning\",\"msg\":\"could not read registry\",\"raw\":null}",
            "{\"level\":{},\"raw\":[]}"
    })
    void rejectsIncompleteOrInvalidProjectLists(String output) {
        final MockProcessExecutor executor = (MockProcessExecutor) ProcessExecutor.getInstance();
        executor.addProcessOutput("ddev list --json-output", new ProcessOutput(output, "", 0, false, false));
        final DdevImpl ddev = new DdevImpl();
        final Project project = getProject();
        Assertions.assertThrows(CommandFailedException.class, () -> ddev.listProjects("ddev", project));
    }

    @Test
    void detectsSeedSupportFromStartFlags() throws CommandFailedException {
        final MockProcessExecutor executor = (MockProcessExecutor) ProcessExecutor.getInstance();
        executor.addProcessOutput("ddev start --help", new ProcessOutput("  --seed-snapshot string   Seed database", "", 0, false, false));
        Assertions.assertTrue(new DdevImpl().supportsSeedSnapshot("ddev", getProject(), null));
        executor.addProcessOutput("ddev start --help", new ProcessOutput("  --reset-database", "", 0, false, false));
        Assertions.assertFalse(new DdevImpl().supportsSeedSnapshot("ddev", getProject(), null));
    }

    @Test
    void version() throws CommandFailedException {
        final Version expected = new Version("v1.22.0");
        final ProcessOutput processOutput = new ProcessOutput("ddev version v1.22.0", "", 0, false, false);

        final MockProcessExecutor mockProcessExecutor = (MockProcessExecutor) ApplicationManager.getApplication().getService(ProcessExecutor.class);
        mockProcessExecutor.addProcessOutput("ddev --version", processOutput);

        Assertions.assertEquals(expected, new DdevImpl().version("ddev", getProject()));
    }

    @Test
    void headVersion() throws CommandFailedException {
        final Version expected = new Version("v1.24.4-36-ge74e3a95f");
        final ProcessOutput processOutput = new ProcessOutput("ddev version v1.24.4-36-ge74e3a95f", "", 0, false, false);

        final MockProcessExecutor mockProcessExecutor = (MockProcessExecutor) ApplicationManager.getApplication().getService(ProcessExecutor.class);
        mockProcessExecutor.addProcessOutput("ddev --version", processOutput);

        Version actual = new DdevImpl().version("ddev", getProject());
        Assertions.assertEquals(expected, actual);
        Assertions.assertTrue(actual.isHeadVersion());
        Assertions.assertEquals("36-ge74e3a95f", actual.getBuildInfo());
    }

    @Test
    void detailedVersions() throws CommandFailedException, IOException {
        Versions expected = new Versions("v1.19.0", "20.10.12", "v2.2.2", "docker-desktop");

        ProcessOutput processOutput = new ProcessOutput(Files.readString(Path.of("src/test/resources/ddev_version.json")), "", 0, false, false);

        MockProcessExecutor mockProcessExecutor = (MockProcessExecutor) ApplicationManager.getApplication().getService(ProcessExecutor.class);
        mockProcessExecutor.addProcessOutput("ddev version --json-output", processOutput);

        Assertions.assertEquals(expected, new DdevImpl().detailedVersions("ddev", getProject()));
    }

    @Test
    void listAddOns() throws CommandFailedException, IOException {
        final List<AddOn> expected = List.of(
                new AddOn("ddev/ddev-redis", "Redis service for DDEV", "official", "v2.1.0"),
                new AddOn("2ndkauboy/ddev-elasticvue", "Elasticvue service for DDEV", "contrib", "1.1.0")
        );

        ProcessOutput processOutput = new ProcessOutput(Files.readString(Path.of("src/test/resources/ddev_addon_list.json")), "", 0, false, false);

        MockProcessExecutor mockProcessExecutor = (MockProcessExecutor) ApplicationManager.getApplication().getService(ProcessExecutor.class);
        mockProcessExecutor.addProcessOutput("ddev add-on list --all --json-output", processOutput);

        Assertions.assertEquals(expected, new DdevImpl().listAddOns("ddev", getProject()));
    }

    @Test
    void listInstalledAddOns() throws CommandFailedException, IOException {
        final List<InstalledAddOn> expected = List.of(
                new InstalledAddOn("adminer", "ddev/ddev-adminer", "v1.3.1")
        );

        ProcessOutput processOutput = new ProcessOutput(Files.readString(Path.of("src/test/resources/ddev_addon_list_installed.json")), "", 0, false, false);

        MockProcessExecutor mockProcessExecutor = (MockProcessExecutor) ApplicationManager.getApplication().getService(ProcessExecutor.class);
        mockProcessExecutor.addProcessOutput("ddev add-on list --installed --json-output", processOutput);

        Assertions.assertEquals(expected, new DdevImpl().listInstalledAddOns("ddev", getProject()));
    }

    @Test
    void listInstalledAddOnsReturnsEmptyListWhenNoAddOnsInstalled() throws CommandFailedException {
        final String output = "{\"level\":\"info\",\"msg\":\"No registered add-ons were found.\",\"raw\":null,\"time\":\"2026-07-06T08:15:32+02:00\"}\n";
        final MockProcessExecutor mockProcessExecutor = (MockProcessExecutor) ApplicationManager.getApplication().getService(ProcessExecutor.class);
        mockProcessExecutor.addProcessOutput("ddev add-on list --installed --json-output",
                new ProcessOutput(output, "", 0, false, false));

        Assertions.assertEquals(List.of(), new DdevImpl().listInstalledAddOns("ddev", getProject()));
    }

    @Test
    void listProjectsReturnsEmptyListWhenRawIsNull() throws CommandFailedException {
        final String output = "{\"level\":\"info\",\"msg\":\"There are no active DDEV projects.\",\"raw\":null,\"time\":\"2026-07-06T08:15:32+02:00\"}\n";
        final MockProcessExecutor mockProcessExecutor = (MockProcessExecutor) ApplicationManager.getApplication().getService(ProcessExecutor.class);
        mockProcessExecutor.addProcessOutput("ddev list --json-output",
                new ProcessOutput(output, "", 0, false, false));

        Assertions.assertEquals(List.of(), new DdevImpl().listProjects("ddev", getProject()));
    }

    @Test
    void rejectsPartialProjectListsWhenDescribeFails() {
        final MockProcessExecutor executor = (MockProcessExecutor) ProcessExecutor.getInstance();
        executor.addProcessOutput("ddev list --json-output", new ProcessOutput("""
                {"raw":[{"name":"first","approot":"/work/one"},null]}
                """, "Failed to describe project second", 0, false, false));

        Assertions.assertThrows(CommandFailedException.class, () -> new DdevImpl().listProjects("ddev", getProject()));
    }

    @Test
    void listProjects() throws CommandFailedException, IOException {
        final List<DdevProject> expected = List.of(
                DdevProject.builder().name("alpha").appRoot("/home/user/Projects/alpha").shortRoot("~/Projects/alpha")
                        .status(Description.Status.RUNNING).statusDesc("running").type("laravel")
                        .primaryUrl("https://alpha.ddev.site").docroot("public").build(),
                DdevProject.builder().name("beta").appRoot("/home/user/Projects/beta").shortRoot("~/Projects/beta")
                        .status(Description.Status.STOPPED).statusDesc("stopped").type("drupal11")
                        .primaryUrl("https://beta.ddev.site").docroot("web").build()
        );

        ProcessOutput processOutput = new ProcessOutput(Files.readString(Path.of("src/test/resources/ddev_list.json")), "", 0, false, false);

        MockProcessExecutor mockProcessExecutor = (MockProcessExecutor) ApplicationManager.getApplication().getService(ProcessExecutor.class);
        mockProcessExecutor.addProcessOutput("ddev list --json-output", processOutput);

        Assertions.assertEquals(expected, new DdevImpl().listProjects("ddev", getProject()));
    }

    @Test
    void listsWslProjectsWithHostAccessibleRootsAndDocumentRoots() throws Exception {
        final String base = "\\\\wsl.localhost\\Ubuntu\\home\\user\\current";
        final Project project = mock(Project.class);
        when(project.getBasePath()).thenReturn(base);
        final MockProcessExecutor executor = (MockProcessExecutor) ProcessExecutor.getInstance();
        executor.addProcessOutput("ddev list --json-output", new ProcessOutput(
                Files.readString(Path.of("src/test/resources/ddev_list.json")), "", 0, false, false));
        try (var paths = mockStatic(WslPath.class)) {
            paths.when(() -> WslPath.parseWindowsUncPath(base))
                    .thenReturn(new WslPath("\\\\wsl.localhost\\", "Ubuntu", "/home/user/current"));
            final List<DdevProject> projects = new DdevImpl().listProjects("ddev", project);
            Assertions.assertEquals("\\\\wsl.localhost\\Ubuntu\\home\\user\\Projects\\alpha", projects.getFirst().getAppRoot());
            Assertions.assertEquals("public", projects.getFirst().getDocroot());
            Assertions.assertEquals("web", projects.getLast().getDocroot());
        }
    }

    @Test
    void listSnapshots() throws CommandFailedException, IOException {
        final List<Snapshot> expected = List.of(
                new Snapshot("claude-test-snap", "2026-07-06T08:15:32.93905135+02:00"),
                new Snapshot("older-snap", "2026-07-01T10:00:00.00000000+02:00")
        );

        ProcessOutput processOutput = new ProcessOutput(Files.readString(Path.of("src/test/resources/ddev_snapshot_list.json")), "", 0, false, false);

        MockProcessExecutor mockProcessExecutor = (MockProcessExecutor) ApplicationManager.getApplication().getService(ProcessExecutor.class);
        mockProcessExecutor.addProcessOutput("ddev snapshot --list --json-output", processOutput);

        Assertions.assertEquals(expected, new DdevImpl().listSnapshots("ddev", getProject()));
    }

    @Test
    void listSnapshotsEmpty() throws CommandFailedException, IOException {
        ProcessOutput processOutput = new ProcessOutput(Files.readString(Path.of("src/test/resources/ddev_snapshot_list_empty.json")), "", 0, false, false);

        MockProcessExecutor mockProcessExecutor = (MockProcessExecutor) ApplicationManager.getApplication().getService(ProcessExecutor.class);
        mockProcessExecutor.addProcessOutput("ddev snapshot --list --json-output", processOutput);

        Assertions.assertEquals(List.of(), new DdevImpl().listSnapshots("ddev", getProject()));
    }

    @Test
    void describe() throws CommandFailedException, IOException {
        Description expected = Description.builder()
                .name("acol")
                .docroot("public")
                .type("php")
                .webserverType("apache-fpm")
                .phpVersion("8.1")
                .status(Description.Status.STOPPED)
                .services(new HashMap<>())
                .primaryUrl("https://acol.ddev.site")
                .build();

        ProcessOutput processOutput = new ProcessOutput(Files.readString(Path.of("src/test/resources/ddev_describe.json")), "", 0, false, false);

        MockProcessExecutor mockProcessExecutor = (MockProcessExecutor) ApplicationManager.getApplication().getService(ProcessExecutor.class);
        mockProcessExecutor.addProcessOutput("ddev describe --json-output", processOutput);

        Assertions.assertEquals(expected, new DdevImpl().describe("ddev", getProject()));
    }

    @Test
    void versionFromJsonOutput() throws CommandFailedException {
        final String output = "{\"level\":\"info\",\"msg\":\"ddev version v1.25.3\",\"raw\":{\"version\":\"v1.25.3\"},\"time\":\"2026-08-19T09:46:38+02:00\"}";
        final ProcessOutput processOutput = new ProcessOutput(output, "", 0, false, false);

        final MockProcessExecutor mockProcessExecutor = (MockProcessExecutor) ApplicationManager.getApplication().getService(ProcessExecutor.class);
        mockProcessExecutor.addProcessOutput("ddev --version", processOutput);

        Assertions.assertEquals(new Version("v1.25.3"), new DdevImpl().version("ddev", getProject()));
    }

    @Test
    void versionWithoutOutput() {
        final ProcessOutput processOutput = new ProcessOutput("", "", 0, false, false);

        final MockProcessExecutor mockProcessExecutor = (MockProcessExecutor) ApplicationManager.getApplication().getService(ProcessExecutor.class);
        mockProcessExecutor.addProcessOutput("ddev --version", processOutput);

        final CommandFailedException exception = Assertions.assertThrows(CommandFailedException.class, () -> new DdevImpl().version("ddev", getProject()));
        Assertions.assertTrue(exception.getMessage().contains("no output"));
    }

    @Test
    void describeWithoutOutput() {
        final ProcessOutput processOutput = new ProcessOutput("", "", 0, false, false);

        final MockProcessExecutor mockProcessExecutor = (MockProcessExecutor) ApplicationManager.getApplication().getService(ProcessExecutor.class);
        mockProcessExecutor.addProcessOutput("ddev describe --json-output", processOutput);

        final CommandFailedException exception = Assertions.assertThrows(CommandFailedException.class, () -> new DdevImpl().describe("ddev", getProject()));
        Assertions.assertTrue(exception.getMessage().contains("returned no output"));
    }

    @Test
    void describeFailureCarriesDdevMessage() {
        final String stderr = "{\"level\":\"fatal\",\"msg\":\"Failed to describe project(s): GetFileAttributesEx /home/user/projects/app: The system cannot find the path specified.\",\"time\":\"2026-09-26T19:45:50+02:00\"}\n";
        final ProcessOutput processOutput = new ProcessOutput("", stderr, 1, false, false);

        final MockProcessExecutor mockProcessExecutor = (MockProcessExecutor) ApplicationManager.getApplication().getService(ProcessExecutor.class);
        mockProcessExecutor.addProcessOutput("ddev describe --json-output", processOutput);

        final CommandFailedException exception = Assertions.assertThrows(CommandFailedException.class, () -> new DdevImpl().describe("ddev", getProject()));
        Assertions.assertEquals("Failed to describe project(s): GetFileAttributesEx /home/user/projects/app: The system cannot find the path specified.", exception.getDdevMessage());
    }

    @Test
    void versionWithUnexpectedOutput() {
        this.executor().addProcessOutput("ddev --version", new ProcessOutput("something else", "", 0, false, false));

        final CommandFailedException exception = Assertions.assertThrows(CommandFailedException.class, () -> new DdevImpl().version("ddev", getProject()));
        Assertions.assertTrue(exception.getMessage().contains("something else"));
    }

    @Test
    void versionTimeout() {
        this.executor().addProcessOutput("ddev --version", new ProcessOutput("", "", -1, true, false));

        final CommandFailedException exception = Assertions.assertThrows(CommandFailedException.class, () -> new DdevImpl().version("ddev", getProject()));
        Assertions.assertTrue(exception.getMessage().startsWith("Command timed out after 15 seconds"));
    }

    @Test
    void versionFailureCarriesDdevMessage() {
        this.executor().addProcessOutput("ddev --version", new ProcessOutput("", "Docker is not running", 1, false, false));

        final CommandFailedException exception = Assertions.assertThrows(CommandFailedException.class, () -> new DdevImpl().version("ddev", getProject()));
        Assertions.assertEquals("Docker is not running", exception.getDdevMessage());
    }

    @Test
    void versionExecutionFailure() {
        final ExecutionException cause = new ExecutionException("not startable");
        this.executor().addProcessFailure("ddev --version", cause);

        final CommandFailedException exception = Assertions.assertThrows(CommandFailedException.class, () -> new DdevImpl().version("ddev", getProject()));
        Assertions.assertSame(cause, exception.getCause());
        Assertions.assertNull(exception.getDdevMessage());
    }

    @Test
    void describeTimeout() {
        this.executor().addProcessOutput("ddev describe --json-output", new ProcessOutput("", "", -1, true, false));

        final CommandFailedException exception = Assertions.assertThrows(CommandFailedException.class, () -> new DdevImpl().describe("ddev", getProject()));
        Assertions.assertTrue(exception.getMessage().startsWith("Command timed out after 300 seconds"));
    }

    @Test
    void describeExecutionFailure() {
        final ExecutionException cause = new ExecutionException("not startable");
        this.executor().addProcessFailure("ddev describe --json-output", cause);

        final CommandFailedException exception = Assertions.assertThrows(CommandFailedException.class, () -> new DdevImpl().describe("ddev", getProject()));
        Assertions.assertSame(cause, exception.getCause());
    }

    @Test
    void describeWithInvalidJson() {
        this.executor().addProcessOutput("ddev describe --json-output", new ProcessOutput("not json", "", 0, false, false));

        final CommandFailedException exception = Assertions.assertThrows(CommandFailedException.class, () -> new DdevImpl().describe("ddev", getProject()));
        Assertions.assertFalse(exception.getMessage().contains("not json"));
        Assertions.assertNotNull(exception.getCause());
    }

    private MockProcessExecutor executor() {
        return (MockProcessExecutor) ApplicationManager.getApplication().getService(ProcessExecutor.class);
    }

    @Test
    void skipsWarningsAndAcceptsAnExplicitEmptyList() throws Exception {
        this.executor().addProcessOutput("ddev list --json-output", new ProcessOutput(
                "{\"level\":\"warning\"}\n{\"raw\":[]}", "", 0, false, false));
        Assertions.assertEquals(List.of(), new DdevImpl().listProjects("ddev", getProject()));
    }

    @Test
    void rejectsBlankRootsBeforeTheyCanBecomeRelativePaths() {
        this.executor().addProcessOutput("ddev list --json-output", new ProcessOutput(
                "{\"raw\":[{\"name\":\"site\",\"approot\":\" \"}]}", "", 0, false, false));
        Assertions.assertThrows(CommandFailedException.class, () -> new DdevImpl().listProjects("ddev", getProject()));
    }

    @Test
    void ignoresUnusableSnapshotEntriesAndRejectsAmbiguousResults() throws Exception {
        this.executor().addProcessOutput("ddev snapshot --list --json-output", new ProcessOutput(
                "{\"raw\":{\"site\":[null,{}, {\"Name\":\" \"}]}}", "", 0, false, false));
        Assertions.assertTrue(new DdevImpl().listSnapshots("ddev", getProject()).isEmpty());
        this.executor().addProcessOutput("ddev snapshot --list --json-output", new ProcessOutput(
                "{\"raw\":{\"site\":null,\"other\":[]}}", "", 0, false, false));
        Assertions.assertThrows(CommandFailedException.class, () -> new DdevImpl().listSnapshots("ddev", getProject()));
    }

    @Test
    void rejectsCanceledLookupsEvenWhenTheyReturnPlausibleOutputAndExitZero() {
        final MockProcessExecutor executor = (MockProcessExecutor) ProcessExecutor.getInstance();
        executor.addProcessOutput("ddev list --json-output", new ProcessOutput("{\"raw\":[]}", "", 0, false, true));
        executor.addProcessOutput("ddev --version", new ProcessOutput("ddev version v1.25.6", "", 0, false, true));
        Assertions.assertThrows(CommandFailedException.class, () -> new DdevImpl().listProjects("ddev", getProject()));
        Assertions.assertThrows(CommandFailedException.class, () -> new DdevImpl().version("ddev", getProject()));
    }
}
