package de.php_perfect.intellij.ddev.cms;

import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.execution.process.ProcessOutput;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.ui.TestDialog;
import com.intellij.openapi.ui.TestDialogManager;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.ServiceContainerUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import de.php_perfect.intellij.ddev.actions.DdevStateStub;
import de.php_perfect.intellij.ddev.cmd.CommandFailedException;
import de.php_perfect.intellij.ddev.cmd.DatabaseInfo;
import de.php_perfect.intellij.ddev.cmd.Ddev;
import de.php_perfect.intellij.ddev.cmd.Description;
import de.php_perfect.intellij.ddev.cmd.ProcessExecutor;
import de.php_perfect.intellij.ddev.cmd.Runner;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mockito;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

final class CmsProjectInstallerTest extends BasePlatformTestCase {
    @TempDir
    Path projectRoot;

    @Override
    @BeforeEach
    protected void setUp() throws Exception {
        super.setUp();
    }

    @Override
    @AfterEach
    protected void tearDown() throws Exception {
        try {
            TestDialogManager.setTestDialog(TestDialog.DEFAULT);
        } finally {
            super.tearDown();
        }
    }

    private String configuredSite() throws java.io.IOException {
        Files.writeString(Files.createDirectories(this.projectRoot.resolve(".ddev")).resolve("config.yaml"), "name: my-cms\n");
        return this.projectRoot.toString();
    }

    @Test
    void doesNotContinueFromADeletedProjectConfig() throws Exception {
        DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.RUNNING);
        final Runner runner = Mockito.mock(Runner.class);
        final Ddev ddev = Mockito.mock(Ddev.class);
        ServiceContainerUtil.replaceService(getProject(), Runner.class, runner, getTestRootDisposable());
        ServiceContainerUtil.replaceService(ApplicationManager.getApplication(), Ddev.class, ddev, getTestRootDisposable());
        final CountDownLatch blocked = new CountDownLatch(1);
        TestDialogManager.setTestDialog(message -> {
            blocked.countDown();
            return 0;
        });
        Mockito.doAnswer(invocation -> {
            Files.delete(this.projectRoot.resolve(".ddev/config.yaml"));
            invocation.getArgument(3, Runnable.class).run();
            return null;
        }).when(runner).runWithOutcome(Mockito.any(), Mockito.anyString(), Mockito.any(), Mockito.any(), Mockito.any());

        CmsProjectInstaller.install(getProject(), configuredSite(), "my-cms",
                CmsInstallationRecipe.byId("wordpress"), CmsProjectInstaller.Credentials.NONE, null);
        Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> {
            ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);
            return blocked.getCount() == 0;
        });
        Mockito.verifyNoInteractions(ddev);
        Mockito.verify(runner).runWithOutcome(Mockito.any(), Mockito.anyString(), Mockito.any(), Mockito.any(), Mockito.any());
    }

    private void mockProjectWithTableCount(Ddev ddev, String count) throws Exception {
        final DatabaseInfo db = new DatabaseInfo(DatabaseInfo.Type.MARIADB, "10.11", 3306, "db", "db", "db", null, 0);
        Mockito.when(ddev.describeProject("ddev", getProject(), "my-cms"))
                .thenReturn(Description.builder().name("my-cms").primaryUrl("https://my-cms.ddev.site").databaseInfo(db).build());
        final ProcessExecutor executor = Mockito.mock(ProcessExecutor.class);
        ServiceContainerUtil.replaceService(ApplicationManager.getApplication(), ProcessExecutor.class, executor, getTestRootDisposable());
        Mockito.when(executor.executeCommandLine(Mockito.any(), Mockito.anyInt(), Mockito.eq(false)))
                .thenReturn(new ProcessOutput(count + "\n", "", 0, false, false));
    }

    @Test
    void retainedDatabaseStopsTheRecipeAfterStart() throws Exception {
        DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.RUNNING);
        final Runner runner = Mockito.mock(Runner.class);
        final Ddev ddev = Mockito.mock(Ddev.class);
        ServiceContainerUtil.replaceService(getProject(), Runner.class, runner, getTestRootDisposable());
        ServiceContainerUtil.replaceService(ApplicationManager.getApplication(), Ddev.class, ddev, getTestRootDisposable());
        mockProjectWithTableCount(ddev, "24");
        final CountDownLatch blocked = new CountDownLatch(1);
        TestDialogManager.setTestDialog(message -> {
            assertThat(message).contains("database contains tables");
            blocked.countDown();
            return 0;
        });
        Mockito.doAnswer(invocation -> {
            final GeneralCommandLine command = invocation.getArgument(0);
            assertThat(command.getParametersList().getList().getFirst()).isEqualTo("start");
            invocation.getArgument(3, Runnable.class).run();
            return null;
        }).when(runner).runWithOutcome(Mockito.any(), Mockito.anyString(), Mockito.any(), Mockito.any(), Mockito.any());

        CmsProjectInstaller.install(getProject(), configuredSite(), "my-cms",
                CmsInstallationRecipe.byId("magento2"), CmsProjectInstaller.Credentials.NONE, null);
        Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> {
            ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);
            return blocked.getCount() == 0;
        });
        Mockito.verify(runner).runWithOutcome(Mockito.any(), Mockito.anyString(), Mockito.any(), Mockito.any(), Mockito.any());
    }

    @Test
    void databaseVerificationFailsClosedOnErrorsOrMissingMetadata() throws Exception {
        final ProcessExecutor executor = Mockito.mock(ProcessExecutor.class);
        ServiceContainerUtil.replaceService(ApplicationManager.getApplication(), ProcessExecutor.class, executor, getTestRootDisposable());
        Mockito.when(executor.executeCommandLine(Mockito.any(), Mockito.anyInt(), Mockito.eq(false)))
                .thenReturn(new ProcessOutput("0", "", 1, false, false), new ProcessOutput("0", "", 0, true, false),
                        new ProcessOutput("", "", 0, false, false), new ProcessOutput("0\n", "", 0, false, false));
        final DatabaseInfo db = new DatabaseInfo(DatabaseInfo.Type.POSTGRESQL, "16", 5432, "db", "db", "db", null, 0);
        final String root = this.projectRoot.toString();
        assertThat(CmsProjectInstaller.hasEmptyDatabase("ddev", root, null)).isFalse();
        assertThat(CmsProjectInstaller.hasEmptyDatabase("ddev", root, db)).isFalse();
        assertThat(CmsProjectInstaller.hasEmptyDatabase("ddev", root, db)).isFalse();
        assertThat(CmsProjectInstaller.hasEmptyDatabase("ddev", root, db)).isFalse();
        assertThat(CmsProjectInstaller.hasEmptyDatabase("ddev", root, db)).isTrue();
    }

    @Test
    void movesGeneratedProjectContentsWithoutReplacingDdevConfiguration() throws Exception {
        Files.createDirectories(this.projectRoot.resolve(".ddev"));
        Files.createDirectories(this.projectRoot.resolve("generated/src"));
        Files.writeString(this.projectRoot.resolve("generated/package.json"), "{}");
        Files.writeString(this.projectRoot.resolve("generated/src/index.js"), "export {};");

        CmsProjectInstaller.moveProjectContents(this.projectRoot, "generated");

        assertThat(this.projectRoot.resolve("package.json")).hasContent("{}");
        assertThat(this.projectRoot.resolve("src/index.js")).hasContent("export {};");
        assertThat(this.projectRoot.resolve(".ddev")).isDirectory();
        assertThat(this.projectRoot.resolve("generated")).doesNotExist();
    }

    @Test
    void rejectsGeneratedProjectConflictsWithoutMovingOtherFiles() throws Exception {
        Files.createDirectories(this.projectRoot.resolve("generated"));
        Files.writeString(this.projectRoot.resolve("generated/a-first.txt"), "first");
        Files.writeString(this.projectRoot.resolve("generated/package.json"), "new");
        Files.writeString(this.projectRoot.resolve("package.json"), "existing");

        assertThatThrownBy(() -> CmsProjectInstaller.moveProjectContents(this.projectRoot, "generated"))
                .isInstanceOf(java.io.IOException.class)
                .hasMessageContaining("conflicts");
        assertThat(this.projectRoot.resolve("package.json")).hasContent("existing");
        assertThat(this.projectRoot.resolve("a-first.txt")).doesNotExist();
        assertThat(this.projectRoot.resolve("generated/a-first.txt")).hasContent("first");
    }

    @Test
    void mergesExistingGitignoreWhenMovingGeneratedContents() throws Exception {
        Files.createDirectories(this.projectRoot.resolve("generated"));
        Files.writeString(this.projectRoot.resolve(".gitignore"),
                "# local\n/.idea/\n\n# local\n/vendor/\n\n");
        Files.writeString(this.projectRoot.resolve("generated/.gitignore"),
                "/vendor/\n\n/node_modules/\n");
        Files.writeString(this.projectRoot.resolve("generated/index.php"), "<?php");

        CmsProjectInstaller.moveProjectContents(this.projectRoot, "generated");

        assertThat(Files.readAllLines(this.projectRoot.resolve(".gitignore")))
                .containsExactly("# local", "/.idea/", "", "# local", "/vendor/", "", "/node_modules/");
        assertThat(this.projectRoot.resolve("index.php")).hasContent("<?php");
        assertThat(this.projectRoot.resolve("generated")).doesNotExist();
    }

    @Test
    void retriesFileActionsWhenUserChoosesRetry() throws Exception {
        DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.RUNNING);
        final Ddev ddev = Mockito.mock(Ddev.class);
        ServiceContainerUtil.replaceService(ApplicationManager.getApplication(), Ddev.class, ddev, getTestRootDisposable());
        mockProjectWithTableCount(ddev, "0");

        Files.createDirectories(this.projectRoot.resolve("generated"));
        Files.writeString(this.projectRoot.resolve("generated/index.php"), "new");
        final Path conflict = this.projectRoot.resolve("index.php");
        Files.writeString(conflict, "old");

        final AtomicInteger dialogCalls = new AtomicInteger();
        TestDialogManager.setTestDialog(message -> {
            dialogCalls.incrementAndGet();
            try {
                Files.deleteIfExists(conflict);
            } catch (Exception ignored) {
                // handled by retry assertion
            }
            return 0; // Retry Step
        });

        final CmsInstallationRecipe recipe = new CmsInstallationRecipe(
                "custom", "Custom CMS", "php", List.of(),
                List.of(new CmsInstallationRecipe.Step("Move Files", List.of(),
                        List.of(new CmsInstallationRecipe.MoveContents("generated")), null, false)),
                false, false, CmsInstallationRecipe.Launch.DEFAULT
        );

        final CountDownLatch completed = new CountDownLatch(1);
        CmsProjectInstaller.install(getProject(), configuredSite(), "my-cms", recipe,
                CmsProjectInstaller.Credentials.NONE, completed::countDown);

        Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> {
            ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);
            return completed.getCount() == 0;
        });

        assertThat(dialogCalls.get()).isEqualTo(1);
        assertThat(this.projectRoot.resolve("index.php")).hasContent("new");
        assertThat(this.projectRoot.resolve("generated")).doesNotExist();
    }

    @Test
    void rejectsFileWritesOutsideProject() {
        final CmsInstallationRecipe.WriteFile outside = new CmsInstallationRecipe.WriteFile("../outside", "no");
        assertThatThrownBy(() -> CmsProjectInstaller.writeProjectFile(this.projectRoot, outside))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void generatesIndependentHighEntropyLoginTokens() {
        final CmsProjectInstaller.Credentials first = CmsProjectInstaller.Credentials.create(
                "admin", "password", "admin@example.com");
        final CmsProjectInstaller.Credentials second = CmsProjectInstaller.Credentials.create(
                "admin", "password", "admin@example.com");

        assertThat(first.toString()).doesNotContain(first.password(), first.loginToken());
        assertThat(first.loginToken()).hasSize(64).matches("[0-9a-f]{64}");
        assertThat(second.loginToken()).hasSize(64).isNotEqualTo(first.loginToken());
    }

    @Test
    void quotesSecretsForProtectedContainerStandardInput() {
        assertThat(CmsProjectInstaller.shellQuote("p$ ss'word"))
                .isEqualTo("'p$ ss'\\''word'");
    }

    @Test
    void installExecutesStepsSensitiveStdinFileActionsAndCompletion() throws Exception {
        DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.RUNNING);
        final Runner runner = Mockito.mock(Runner.class);
        final Ddev ddev = Mockito.mock(Ddev.class);
        ServiceContainerUtil.replaceService(getProject(), Runner.class, runner, getTestRootDisposable());
        ServiceContainerUtil.replaceService(ApplicationManager.getApplication(), Ddev.class, ddev, getTestRootDisposable());

        mockProjectWithTableCount(ddev, "0");

        final List<String> executedCommands = new ArrayList<>();
        final List<String> sensitiveInputs = new ArrayList<>();
        Mockito.doAnswer(invocation -> {
            final GeneralCommandLine cmd = invocation.getArgument(0);
            final byte[] stdin = invocation.getArgument(2);
            final Runnable onSuccess = invocation.getArgument(3);
            executedCommands.add(cmd.getCommandLineString());
            if (stdin != null) {
                sensitiveInputs.add(new String(stdin, StandardCharsets.UTF_8));
            }
            onSuccess.run();
            return null;
        }).when(runner).runWithOutcome(Mockito.any(), Mockito.anyString(), Mockito.any(), Mockito.any(), Mockito.any());

        final CmsInstallationRecipe recipe = new CmsInstallationRecipe(
                "custom", "Custom CMS", "php", List.of("--project-type=php"),
                List.of(
                        new CmsInstallationRecipe.Step("Start DDEV", List.of("start"), List.of(), null, false),
                        new CmsInstallationRecipe.Step("Configure", List.of("exec", "setup", "--pass=${PASSWORD}"),
                                List.of(new CmsInstallationRecipe.WriteFile("site.txt", "url=${PRIMARY_URL}")), null, true),
                        new CmsInstallationRecipe.Step("Write Only", List.of(),
                                List.of(new CmsInstallationRecipe.WriteFile("done.txt", "ok")), null, false)
                ),
                true, false, CmsInstallationRecipe.Launch.DEFAULT
        );
        final CmsProjectInstaller.Credentials credentials = CmsProjectInstaller.Credentials.create(
                "admin", "s3cr3t'pw", "admin@example.com");

        final CountDownLatch completed = new CountDownLatch(1);
        CmsProjectInstaller.install(getProject(), configuredSite(), "my-cms", recipe, credentials,
                completed::countDown);

        Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> {
            ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);
            return completed.getCount() == 0;
        });

        assertThat(completed.await(1, TimeUnit.SECONDS)).isTrue();
        assertThat(executedCommands).containsExactly("ddev start", "ddev exec bash -s");
        assertThat(sensitiveInputs).singleElement().asString().contains("--pass=s3cr3t'\\''pw");
        assertThat(this.projectRoot.resolve("site.txt")).hasContent("url=https://my-cms.ddev.site");
        assertThat(this.projectRoot.resolve("done.txt")).hasContent("ok");
    }

    @Test
    void installRetriesFailedStepWhenConfirmedAndHandlesPrimaryUrlError() throws Exception {
        DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.RUNNING);
        final Runner runner = Mockito.mock(Runner.class);
        final Ddev ddev = Mockito.mock(Ddev.class);
        ServiceContainerUtil.replaceService(getProject(), Runner.class, runner, getTestRootDisposable());
        ServiceContainerUtil.replaceService(ApplicationManager.getApplication(), Ddev.class, ddev, getTestRootDisposable());

        Mockito.when(ddev.describeProject(Mockito.anyString(), Mockito.eq(getProject()), Mockito.eq("my-cms")))
                .thenThrow(new CommandFailedException("no url"));

        final AtomicInteger attempts = new AtomicInteger();
        Mockito.doAnswer(invocation -> {
            final Runnable onSuccess = invocation.getArgument(3);
            final Runnable onFailure = invocation.getArgument(4);
            if (attempts.getAndIncrement() == 0) {
                onFailure.run();
            } else {
                onSuccess.run();
            }
            return null;
        }).when(runner).runWithOutcome(Mockito.any(), Mockito.anyString(), Mockito.any(), Mockito.any(), Mockito.any());

        TestDialogManager.setTestDialog(message -> 0); // 0 = Retry Step / OK

        final CmsInstallationRecipe recipe = new CmsInstallationRecipe(
                "custom", "Custom CMS", "php", List.of(),
                List.of(new CmsInstallationRecipe.Step("Start DDEV", List.of("start"), List.of(), "Check Docker", false)),
                false, false, CmsInstallationRecipe.Launch.DEFAULT
        );

        CmsProjectInstaller.install(getProject(), configuredSite(), "my-cms", recipe,
                CmsProjectInstaller.Credentials.NONE, null);

        Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> {
            ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);
            return attempts.get() >= 2;
        });

        // Also test MoveContents action and file action error handling
        Files.createDirectories(this.projectRoot.resolve("missing-target-test"));
        assertThatThrownBy(() -> CmsProjectInstaller.moveProjectContents(this.projectRoot, "does-not-exist"))
                .isInstanceOf(java.io.IOException.class);

        ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);
        assertThat(attempts.get()).isEqualTo(2);
    }

    @Test
    void sensitiveStepRetryCanChangeCredentialsAndDeliversUpdatedTokenToCompletion() throws Exception {
        final Runner runner = Mockito.mock(Runner.class);
        final Ddev ddev = Mockito.mock(Ddev.class);
        ServiceContainerUtil.replaceService(getProject(), Runner.class, runner, getTestRootDisposable());
        ServiceContainerUtil.replaceService(ApplicationManager.getApplication(), Ddev.class, ddev, getTestRootDisposable());
        DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.RUNNING);
        mockProjectWithTableCount(ddev, "0");

        final java.util.List<String> stdins = new java.util.ArrayList<>();
        final AtomicInteger attempts = new AtomicInteger();
        Mockito.doAnswer(invocation -> {
            final byte[] stdin = invocation.getArgument(2);
            if (stdin != null) {
                stdins.add(new String(stdin, java.nio.charset.StandardCharsets.UTF_8));
            }
            final Runnable onSuccess = invocation.getArgument(3);
            final Runnable onFailure = invocation.getArgument(4);
            if (stdin != null && attempts.getAndIncrement() == 0) {
                onFailure.run();
            } else {
                onSuccess.run();
            }
            return null;
        }).when(runner).runWithOutcome(Mockito.any(), Mockito.anyString(), Mockito.any(), Mockito.any(), Mockito.any());

        TestDialogManager.setTestDialog(message -> 1); // 1 = Change Credentials & Retry

        final CmsInstallationRecipe recipe = new CmsInstallationRecipe(
                "wp-like", "WordPress", "wordpress", List.of(),
                List.of(
                        new CmsInstallationRecipe.Step("Start", List.of("start"), List.of(), null, false),
                        new CmsInstallationRecipe.Step("Configure", List.of("install", "--user=${USERNAME}", "--pass=${PASSWORD}"), List.of(), null, true),
                        new CmsInstallationRecipe.Step("Write login", List.of(),
                                List.of(new CmsInstallationRecipe.WriteFile("wp-content/mu-plugins/ddev-intellij-login.php",
                                        "token=${LOGIN_TOKEN} user=${USERNAME}")), null, false)
                ),
                true, false, new CmsInstallationRecipe.Launch("/wp-admin", null,
                "ddev_intellij_login=${USERNAME_URLENCODED}&ddev_intellij_token=${LOGIN_TOKEN_URLENCODED}")
        );

        final CmsProjectInstaller.Credentials weak = CmsProjectInstaller.Credentials.create("admin1", "weak", "a@b.c");
        final CmsProjectInstaller.Credentials strong = CmsProjectInstaller.Credentials.create("admin2", "Str0ng!Pass", "a@b.c");
        final java.util.concurrent.atomic.AtomicReference<CmsProjectInstaller.Credentials> finalCredentials =
                new java.util.concurrent.atomic.AtomicReference<>();

        CmsProjectInstaller.install(getProject(), configuredSite(), "my-cms", recipe,
                weak, () -> strong, finalCredentials::set);

        Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> {
            ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);
            return finalCredentials.get() != null;
        });

        assertThat(stdins).hasSize(2);
        assertThat(stdins.get(0)).contains("--pass=weak");
        assertThat(stdins.get(1)).contains("--pass=Str0ng!Pass");
        assertThat(finalCredentials.get()).isEqualTo(strong);
        assertThat(this.projectRoot.resolve("wp-content/mu-plugins/ddev-intellij-login.php"))
                .hasContent("token=" + strong.loginToken() + " user=admin2");
        assertThat(recipe.firstLaunchUrl("https://my-cms.ddev.site",
                finalCredentials.get().username(), finalCredentials.get().loginToken()))
                .contains("ddev_intellij_login=admin2")
                .contains("ddev_intellij_token=" + strong.loginToken());
    }

    @Test
    void rejectsLinkedGitignoreBeforeMovingAnyGeneratedFiles() throws Exception {
        final Path site = Files.createDirectory(this.projectRoot.resolve("site"));
        final Path shared = Files.writeString(this.projectRoot.resolve("shared-ignore"), "/local/\n");
        symlink(site.resolve(".gitignore"), shared);
        Files.createDirectories(site.resolve("ddev-astro"));
        Files.writeString(site.resolve("ddev-astro/.gitignore"), "/node_modules/\n");
        Files.writeString(site.resolve("ddev-astro/index.html"), "new");
        assertThatThrownBy(() -> CmsProjectInstaller.moveProjectContents(site, "ddev-astro"))
                .isInstanceOf(java.io.IOException.class);
        assertThat(site.resolve("ddev-astro/.gitignore")).exists();
        assertThat(site.resolve("ddev-astro/index.html")).exists();
        assertThat(site.resolve("index.html")).doesNotExist();
        assertThat(Files.readString(shared)).isEqualTo("/local/\n");
    }

    @Test
    void refusesLinkedSourcesAndTemplateParents() throws Exception {
        final Path site = Files.createDirectory(this.projectRoot.resolve("site"));
        final Path shared = Files.createDirectory(this.projectRoot.resolve("shared"));
        final Path original = Files.writeString(shared.resolve("config.php"), "original");
        symlink(site.resolve("generated"), shared);
        assertThatThrownBy(() -> CmsProjectInstaller.moveProjectContents(site, "generated"))
                .isInstanceOf(java.io.IOException.class);
        final var write = new CmsInstallationRecipe.WriteFile("generated/config.php", "new");
        assertThatThrownBy(() -> CmsProjectInstaller.writeProjectFile(site, write))
                .isInstanceOf(java.io.IOException.class);
        assertThat(original).hasContent("original");
        assertThatThrownBy(() -> CmsProjectInstaller.moveProjectContents(site, "."))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void templateReplacementLeavesOtherHardLinksIntact() throws Exception {
        final Path original = Files.writeString(this.projectRoot.resolve("original"), "keep");
        Files.createLink(this.projectRoot.resolve("astro.config.mjs"), original);
        CmsProjectInstaller.writeProjectFile(this.projectRoot,
                new CmsInstallationRecipe.WriteFile("astro.config.mjs", "updated"));
        assertThat(original).hasContent("keep");
        assertThat(this.projectRoot.resolve("astro.config.mjs")).hasContent("updated");
    }

    private static void symlink(Path path, Path target) throws Exception {
        try {
            Files.createSymbolicLink(path, target);
        } catch (java.nio.file.FileSystemException exception) {
            org.junit.jupiter.api.Assumptions.assumeFalse(com.intellij.openapi.util.SystemInfo.isWindows,
                    "Windows symlink permission unavailable");
            throw exception;
        }
    }
}
