package de.php_perfect.intellij.ddev.toolwindow;

import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.impl.SimpleDataContext;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.ui.TestDialog;
import com.intellij.openapi.ui.TestDialogManager;
import com.intellij.openapi.wm.ToolWindow;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.ServiceContainerUtil;
import com.intellij.testFramework.TestActionEvent;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.ui.content.Content;
import com.intellij.ui.content.ContentManager;
import de.php_perfect.intellij.ddev.DdevIntegrationBundle;
import de.php_perfect.intellij.ddev.DescriptionChangedListener;
import de.php_perfect.intellij.ddev.actions.DdevStateStub;
import de.php_perfect.intellij.ddev.cmd.CommandFailedException;
import de.php_perfect.intellij.ddev.cmd.Ddev;
import de.php_perfect.intellij.ddev.cmd.DdevProject;
import de.php_perfect.intellij.ddev.cmd.DdevRunner;
import de.php_perfect.intellij.ddev.cmd.DdevRunnerImpl;
import de.php_perfect.intellij.ddev.cmd.Description;
import de.php_perfect.intellij.ddev.cmd.Service;
import de.php_perfect.intellij.ddev.settings.DdevSettingsState;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.TreePath;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

final class DdevProjectsPanelTest extends BasePlatformTestCase {
    private Ddev ddev;
    private DdevRunner runner;
    private boolean originalShowCurrentOnly;
    private boolean originalExpandServices;
    private String originalNameFormat;

    @Override
    @BeforeEach
    protected void setUp() throws Exception {
        super.setUp();
        final DdevSettingsState settings = DdevSettingsState.getInstance(getProject());
        this.originalShowCurrentOnly = settings.showCurrentProjectOnly;
        this.originalExpandServices = settings.expandServicesInProjectsToolWindow;
        this.originalNameFormat = settings.projectNameFormat;
        settings.showCurrentProjectOnly = false;
        settings.expandServicesInProjectsToolWindow = true;
        settings.projectNameFormat = DdevProjectNameFormatter.DEFAULT;

        this.ddev = Mockito.mock(Ddev.class);
        this.runner = Mockito.mock(DdevRunner.class);
        ServiceContainerUtil.replaceService(ApplicationManager.getApplication(), Ddev.class, this.ddev, getTestRootDisposable());
        ServiceContainerUtil.replaceService(ApplicationManager.getApplication(), DdevRunner.class, this.runner, getTestRootDisposable());
    }

    @Override
    @AfterEach
    protected void tearDown() throws Exception {
        try {
            TestDialogManager.setTestDialog(TestDialog.DEFAULT);
            final DdevSettingsState settings = DdevSettingsState.getInstance(getProject());
            settings.showCurrentProjectOnly = this.originalShowCurrentOnly;
            settings.expandServicesInProjectsToolWindow = this.originalExpandServices;
            settings.projectNameFormat = this.originalNameFormat;
        } finally {
            super.tearDown();
        }
    }

    @Test
    void toolWindowFactoryRegistersPanelContent() {
        DdevStateStub.install(getProject(), getTestRootDisposable(), false, false, null);
        final ToolWindow toolWindow = Mockito.mock(ToolWindow.class);
        final ContentManager contentManager = Mockito.mock(ContentManager.class);
        Mockito.when(toolWindow.getDisposable()).thenReturn(getTestRootDisposable());
        Mockito.when(toolWindow.getContentManager()).thenReturn(contentManager);

        ApplicationManager.getApplication().invokeAndWait(() ->
                new DdevProjectsToolWindowFactory().createToolWindowContent(getProject(), toolWindow));

        Mockito.verify(contentManager).addContent(Mockito.any(Content.class));
    }

    @Test
    void panelLoadsProjectsAndRunsLifecycleAndFilterActions() throws Exception {
        final String basePath = Objects.requireNonNull(getProject().getBasePath());
        DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.RUNNING);

        final DdevProject runningA = project("site-a", basePath, "~/site-a",
                Description.Status.RUNNING, "running", "php", "https://site-a.ddev.site");
        final DdevProject runningB = project("site-b", "/tmp/site-b", "~/site-b",
                Description.Status.RUNNING, "running", "drupal", "https://site-b.ddev.site");
        final DdevProject stoppedC = project("site-c", "/tmp/site-c", "~/site-c",
                Description.Status.STOPPED, "stopped", "wordpress", null);
        Mockito.when(this.ddev.listProjects(Mockito.anyString(), Mockito.eq(getProject())))
                .thenReturn(List.of(runningA, runningB, stoppedC));

        final DdevProjectsPanel panel = createPanel();
        assertThat(panel.getRootNode().getChildCount()).isEqualTo(3);

        final DefaultMutableTreeNode nodeA = (DefaultMutableTreeNode) panel.getRootNode().getChildAt(0);
        final DefaultMutableTreeNode nodeC = (DefaultMutableTreeNode) panel.getRootNode().getChildAt(2);
        ApplicationManager.getApplication().invokeAndWait(() -> {
            panel.getTree().setSelectionPath(new TreePath(nodeA.getPath()));
            assertThat(panel.getSelectedProject()).isEqualTo(runningA);
            assertThat(panel.selectedUrl()).isEqualTo("https://site-a.ddev.site");
            assertThat(panel.collectOtherRunning(runningA)).containsExactly("site-b");

            final DdevLifecycleActions.Start start = new DdevLifecycleActions.Start(panel);
            final DdevLifecycleActions.Stop stop = new DdevLifecycleActions.Stop(panel);
            final DdevLifecycleActions.Restart restart = new DdevLifecycleActions.Restart(panel);
            final DdevLifecycleActions.StopOthers stopOthers = new DdevLifecycleActions.StopOthers(panel);

            final AnActionEvent startEv = event(start);
            start.update(startEv);
            assertThat(startEv.getPresentation().isEnabled()).isFalse();

            final AnActionEvent stopEv = event(stop);
            stop.update(stopEv);
            assertThat(stopEv.getPresentation().isEnabled()).isTrue();
            stop.actionPerformed(stopEv);

            restart.actionPerformed(event(restart));
            stopOthers.actionPerformed(event(stopOthers));

            panel.getTree().setSelectionPath(new TreePath(nodeC.getPath()));
            final AnActionEvent startCEv = event(start);
            start.update(startCEv);
            assertThat(startCEv.getPresentation().isEnabled()).isTrue();
            start.actionPerformed(startCEv);
            PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();

            final DdevLifecycleActions.ToggleCurrentProjectOnly toggle = new DdevLifecycleActions.ToggleCurrentProjectOnly(panel);
            assertThat(toggle.getActionUpdateThread()).isEqualTo(ActionUpdateThread.EDT);
            assertThat(toggle.isSelected(event(toggle))).isFalse();
            toggle.setSelected(event(toggle), true);
            assertThat(panel.getRootNode().getChildCount()).isEqualTo(1);
            toggle.setSelected(event(toggle), false);
            assertThat(panel.getRootNode().getChildCount()).isEqualTo(3);
        });

        Mockito.verify(this.runner).stopProject(Mockito.eq(getProject()), Mockito.eq("site-a"), Mockito.any());
        Mockito.verify(this.runner).restartProject(Mockito.eq(getProject()), Mockito.eq("site-a"), Mockito.any());
        Mockito.verify(this.runner).stopProjects(Mockito.eq(getProject()), Mockito.eq(List.of("site-b")), Mockito.any());
        Mockito.verify(this.runner).startProject(Mockito.eq(getProject()), Mockito.eq("site-c"), Mockito.any());
    }

    @Test
    void panelLoadsServicesHandlesConfigDeleteAndFailures() throws Exception {
        final String basePath = Objects.requireNonNull(getProject().getBasePath());
        DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.RUNNING);

        final DdevProject runningA = project("site-a", basePath, "~/site-a",
                Description.Status.RUNNING, "running", "php", "https://site-a.ddev.site");
        final DdevProject runningB = project("site-b", "/tmp/site-b", "~/site-b",
                Description.Status.RUNNING, "running", "drupal", "https://site-b.ddev.site");
        final DdevProject stoppedC = project("site-c", "/tmp/site-c", "~/site-c",
                Description.Status.STOPPED, "stopped", "wordpress", null);
        Mockito.when(this.ddev.listProjects(Mockito.anyString(), Mockito.eq(getProject())))
                .thenReturn(List.of(runningA, runningB, stoppedC));
        Mockito.when(this.ddev.describeProject(Mockito.anyString(), Mockito.eq(getProject()), Mockito.eq("site-a")))
                .thenReturn(Description.builder()
                        .name("site-a")
                        .services(Map.of(
                                "web", new Service("web", "https://site-a.ddev.site", null),
                                "mailpit", new Service("mailpit", "https://site-a.ddev.site:8026", "http://site-a.ddev.site:8025")
                        ))
                        .build());

        final DdevProjectsPanel panel = createPanel();
        final DefaultMutableTreeNode nodeA = (DefaultMutableTreeNode) panel.getRootNode().getChildAt(0);
        final DefaultMutableTreeNode servicesNode = (DefaultMutableTreeNode) nodeA.getChildAt(2);
        final DdevProjectsTree.ServicesGroup group = (DdevProjectsTree.ServicesGroup) servicesNode.getUserObject();

        ApplicationManager.getApplication().invokeAndWait(() -> {
            panel.getTree().expandPath(new TreePath(nodeA.getPath()));
            PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
            panel.loadServices(servicesNode, group);
            PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
        });
        assertThat(servicesNode.getChildCount()).isEqualTo(1);
        final DefaultMutableTreeNode mailpitNode = (DefaultMutableTreeNode) servicesNode.getChildAt(0);
        final DdevProjectsTree.ServiceItem mailpit = (DdevProjectsTree.ServiceItem) mailpitNode.getUserObject();
        assertThat(mailpit.name).isEqualTo("mailpit");
        assertThat(mailpit.getUrl()).isEqualTo("https://site-a.ddev.site:8026");

        ApplicationManager.getApplication().invokeAndWait(() -> {
            panel.getTree().setSelectionPath(new TreePath(mailpitNode.getPath()));
            panel.rebuildTree(List.of(runningA, runningB, stoppedC));
            PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
        });

        final DefaultMutableTreeNode nodeB = (DefaultMutableTreeNode) panel.getRootNode().getChildAt(1);
        final DefaultMutableTreeNode servicesNodeB = (DefaultMutableTreeNode) nodeB.getChildAt(2);
        final DdevProjectsTree.ServicesGroup groupB = (DdevProjectsTree.ServicesGroup) servicesNodeB.getUserObject();
        Mockito.when(this.ddev.describeProject(Mockito.anyString(), Mockito.eq(getProject()), Mockito.eq("site-b")))
                .thenThrow(new CommandFailedException("boom"));
        ApplicationManager.getApplication().invokeAndWait(() -> {
            panel.loadServices(servicesNodeB, groupB);
            PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
            assertThat(groupB.loaded).isFalse();
        });
        Mockito.when(this.ddev.describeProject(Mockito.anyString(), Mockito.eq(getProject()), Mockito.eq("site-b")))
                .thenReturn(Description.builder().name("site-b").services(Map.of()).build());
        ApplicationManager.getApplication().invokeAndWait(() -> {
            panel.loadServices(servicesNodeB, groupB);
            PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
            assertThat(groupB.loaded).isTrue();
        });

        ApplicationManager.getApplication().invokeAndWait(() -> {
            final DefaultMutableTreeNode reNodeA = (DefaultMutableTreeNode) panel.getRootNode().getChildAt(0);
            final DefaultMutableTreeNode urlNodeA = (DefaultMutableTreeNode) reNodeA.getChildAt(0);
            panel.getTree().setSelectionPath(new TreePath(urlNodeA.getPath()));
            assertThat(panel.selectedUrl()).isEqualTo("https://site-a.ddev.site");

            final DdevProjectsPanel.OpenBrowserAction browserAction = panel.new OpenBrowserAction();
            assertThat(browserAction.getActionUpdateThread()).isEqualTo(ActionUpdateThread.EDT);
            final AnActionEvent ev = event(browserAction);
            browserAction.update(ev);
            assertThat(ev.getPresentation().isEnabled()).isTrue();

            panel.getTree().setSelectionPath(new TreePath(reNodeA.getPath()));
            assertThat(panel.new OpenInCurrentWindowAction().isEnabledFor(runningA)).isTrue();
            assertThat(panel.new OpenInNewWindowAction().isEnabledFor(runningA)).isTrue();
            assertThat(panel.new RevealDirectoryAction().isEnabledFor(runningA)).isTrue();
        });

        final Path configPath = Path.of(basePath, ".ddev", "config.yaml");
        Files.createDirectories(configPath.getParent());
        Files.writeString(configPath, "name: site-a\n");
        try {
            ApplicationManager.getApplication().invokeAndWait(() -> {
                final DefaultMutableTreeNode reNodeA = (DefaultMutableTreeNode) panel.getRootNode().getChildAt(0);
                panel.getTree().setSelectionPath(new TreePath(reNodeA.getPath()));
                final DdevProjectsPanel.OpenConfigFileAction openConfig = panel.new OpenConfigFileAction();
                openConfig.actionPerformed(event(openConfig));
                assertThat(FileEditorManager.getInstance(getProject()).getOpenFiles())
                        .anyMatch(file -> file.getName().equals("config.yaml"));

                TestDialogManager.setTestDialog(TestDialog.YES);
                final DdevProjectsPanel.DeleteProjectAction deleteAction = panel.new DeleteProjectAction();
                deleteAction.actionPerformed(event(deleteAction));
            });
            Mockito.verify(this.runner).deleteProject(Mockito.eq(getProject()), Mockito.eq("site-a"),
                    Mockito.eq(basePath), Mockito.any());
        } finally {
            Files.deleteIfExists(configPath);
        }

        final DdevProjectsTree.Renderer renderer = new DdevProjectsTree.Renderer(getProject());
        for (Object item : List.of(
                runningA,
                stoppedC,
                new DdevProjectsTree.UrlItem("https://site-a.ddev.site"),
                new DdevProjectsTree.PathItem("~/site-a", basePath),
                new DdevProjectsTree.ServicesGroup("site-a"),
                mailpit,
                new DdevProjectsTree.MessageItem("empty", false),
                new DdevProjectsTree.MessageItem("error", true),
                DdevProjectsTree.LoadingItem.INSTANCE
        )) {
            renderer.customizeCellRenderer(panel.getTree(), new DefaultMutableTreeNode(item), false, false, true, 0, false);
        }

        Mockito.when(this.ddev.listProjects(Mockito.anyString(), Mockito.eq(getProject())))
                .thenThrow(new CommandFailedException("failed"));
        ApplicationManager.getApplication().invokeAndWait(() -> {
            new DdevLifecycleActions.Refresh(panel).actionPerformed(event(new DdevLifecycleActions.Refresh(panel)));
            PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
        });
        assertThat(panel.getRootNode().getChildCount()).isZero();
        ApplicationManager.getApplication().invokeAndWait(() -> {
            panel.setShowingCurrentProjectOnly(false);
            assertThat(panel.getRootNode().getChildCount()).isZero();
            assertThat(panel.getTree().getEmptyText().getText())
                    .isEqualTo(DdevIntegrationBundle.message("toolWindow.projects.loadFailed"));
        });

        DdevStateStub.install(getProject(), getTestRootDisposable(), false, false, null);
        ApplicationManager.getApplication().invokeAndWait(panel::refresh);
        assertThat(panel.getRootNode().getChildCount()).isZero();
    }

    @Test
    void lifecycleActionsHandleDisabledAndNullStates() {
        DdevStateStub.install(getProject(), getTestRootDisposable(), false, false, null);
        final DdevProjectsPanel panel = createPanel();

        final DdevProject nameless = project(null, null, null, Description.Status.STOPPED, "stopped", "php", null);
        final DdevProject runningOnly = project("solo", "/tmp/solo", "~/solo", Description.Status.RUNNING, "running", "php", null);
        final DdevProject stopped = project("stopped", null, null, Description.Status.STOPPED, "stopped", "php", null);

        final DdevLifecycleActions.Start start = new DdevLifecycleActions.Start(panel);
        final DdevLifecycleActions.Stop stop = new DdevLifecycleActions.Stop(panel);
        final DdevLifecycleActions.Restart restart = new DdevLifecycleActions.Restart(panel);
        final DdevLifecycleActions.StopOthers stopOthers = new DdevLifecycleActions.StopOthers(panel);

        ApplicationManager.getApplication().invokeAndWait(() -> {
            panel.getTree().clearSelection();
            assertThat(start.getActionUpdateThread()).isEqualTo(ActionUpdateThread.EDT);

            for (DdevProjectAction action : List.of(start, stop, restart, stopOthers)) {
                final AnActionEvent ev = event(action);
                action.update(ev);
                assertThat(ev.getPresentation().isEnabled()).isFalse();
                action.actionPerformed(ev);
            }

            assertThat(start.isEnabledFor(null)).isFalse();
            assertThat(start.isEnabledFor(nameless)).isFalse();
            assertThat(stop.isEnabledFor(null)).isFalse();
            assertThat(stop.isEnabledFor(stopped)).isFalse();
            assertThat(restart.isEnabledFor(null)).isFalse();
            assertThat(restart.isEnabledFor(stopped)).isFalse();
            assertThat(stopOthers.isEnabledFor(null)).isFalse();
            assertThat(stopOthers.isEnabledFor(runningOnly)).isFalse();
        });

        Mockito.verifyNoInteractions(this.runner);
    }

    @Test
    void projectActionsAndBrowserHandleMissingDataAndCancelledDelete() {
        DdevStateStub.install(getProject(), getTestRootDisposable(), false, false, null);
        final DdevProjectsPanel panel = createPanel();

        final DdevProject nameless = project(null, null, null, Description.Status.STOPPED, "stopped", "php", null);
        final DdevProject runningOnly = project("solo", "/tmp/solo", "~/solo", Description.Status.RUNNING, "running", "php", null);
        final DdevProject stopped = project("stopped", null, null, Description.Status.STOPPED, "stopped", "php", null);
        final DdevProject missingConfig = project("missing-cfg", "/tmp/does-not-exist-ddev-test", "~/missing",
                Description.Status.STOPPED, "stopped", "php", null);

        ApplicationManager.getApplication().invokeAndWait(() -> {
            assertThat(panel.new OpenInCurrentWindowAction().isEnabledFor(null)).isFalse();
            assertThat(panel.new OpenInCurrentWindowAction().isEnabledFor(nameless)).isFalse();
            assertThat(panel.new OpenInCurrentWindowAction().isEnabledFor(stopped)).isFalse();
            assertThat(panel.new OpenInNewWindowAction().isEnabledFor(null)).isFalse();
            assertThat(panel.new OpenInNewWindowAction().isEnabledFor(stopped)).isFalse();
            assertThat(panel.new OpenConfigFileAction().isEnabledFor(stopped.withAppRoot(""))).isFalse();
            assertThat(panel.new RevealDirectoryAction().isEnabledFor(stopped.withAppRoot("../other"))).isFalse();
            assertThat(panel.new RevealDirectoryAction().isEnabledFor(null)).isFalse();
            assertThat(panel.new RevealDirectoryAction().isEnabledFor(stopped)).isFalse();
            final DdevProjectsPanel.OpenConfigFileAction openConfig = panel.new OpenConfigFileAction();
            assertThat(openConfig.isEnabledFor(null)).isFalse();
            assertThat(openConfig.isEnabledFor(stopped)).isFalse();
            openConfig.perform(stopped);
            openConfig.perform(missingConfig);

            final DdevProjectsPanel.OpenBrowserAction openBrowser = panel.new OpenBrowserAction();
            final AnActionEvent browserEv = event(openBrowser);
            openBrowser.update(browserEv);
            assertThat(browserEv.getPresentation().isEnabled()).isFalse();
            openBrowser.actionPerformed(browserEv);

            panel.rebuildTree(List.of(runningOnly, stopped));
            final DefaultMutableTreeNode stoppedNode = (DefaultMutableTreeNode) panel.getRootNode().getChildAt(1);
            panel.getTree().setSelectionPath(new TreePath(stoppedNode.getPath()));
            assertThat(panel.selectedUrl()).isNull();

            final DefaultMutableTreeNode serviceNode = new DefaultMutableTreeNode(
                    new DdevProjectsTree.ServiceItem("mailpit", new Service("mailpit", "https://solo.ddev.site:8026", null)));
            stoppedNode.add(serviceNode);
            panel.getTree().setSelectionPath(new TreePath(serviceNode.getPath()));
            final AnActionEvent serviceBrowserEv = event(openBrowser);
            openBrowser.update(serviceBrowserEv);
            assertThat(serviceBrowserEv.getPresentation().isEnabled()).isTrue();
            assertThat(serviceBrowserEv.getPresentation().getText()).contains("mailpit");

            panel.getTree().setSelectionPath(new TreePath(stoppedNode.getPath()));
            TestDialogManager.setTestDialog(TestDialog.NO);
            final DdevProjectsPanel.DeleteProjectAction deleteAction = panel.new DeleteProjectAction();
            deleteAction.actionPerformed(event(deleteAction));
        });

        Mockito.verifyNoInteractions(this.runner);

        final DdevSettingsState blankState = new DdevSettingsState();
        blankState.projectNameFormat = "";
        final DdevSettingsState target = new DdevSettingsState();
        target.loadState(blankState);
        assertThat(target.projectNameFormat).isEqualTo(DdevProjectNameFormatter.DEFAULT);
    }

    @Test
    void servicesAreCachedAcrossRefreshesAndClearedOnForceRefreshOrStop() throws Exception {
        final String basePath = Objects.requireNonNull(getProject().getBasePath());
        DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.RUNNING);

        final DdevProject runningA = project("site-a", basePath, "~/site-a",
                Description.Status.RUNNING, "running", "php", "https://site-a.ddev.site");
        final DdevProject stoppedA = project("site-a", basePath, "~/site-a",
                Description.Status.STOPPED, "stopped", "php", null);
        Mockito.when(this.ddev.listProjects(Mockito.anyString(), Mockito.eq(getProject())))
                .thenReturn(List.of(runningA));
        Mockito.when(this.ddev.describeProject(Mockito.anyString(), Mockito.eq(getProject()), Mockito.eq("site-a")))
                .thenReturn(Description.builder()
                        .name("site-a")
                        .services(Map.of("mailpit", new Service("mailpit", "https://site-a.ddev.site:8026", null)))
                        .build());

        final DdevProjectsPanel panel = createPanel();
        ApplicationManager.getApplication().invokeAndWait(() -> {
            final DefaultMutableTreeNode nodeA = (DefaultMutableTreeNode) panel.getRootNode().getChildAt(0);
            panel.getTree().expandPath(new TreePath(nodeA.getPath()));
            PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
        });
        Mockito.verify(this.ddev, Mockito.times(1))
                .describeProject(Mockito.anyString(), Mockito.eq(getProject()), Mockito.eq("site-a"));

        // Automatic refresh reuses cached services without re-running describeProject.
        ApplicationManager.getApplication().invokeAndWait(() -> {
            panel.refresh();
            PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
        });
        Mockito.verify(this.ddev, Mockito.times(1))
                .describeProject(Mockito.anyString(), Mockito.eq(getProject()), Mockito.eq("site-a"));

        // Explicit forceRefresh clears cache and reloads expanded services.
        ApplicationManager.getApplication().invokeAndWait(() -> {
            panel.forceRefresh();
            PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
        });
        Mockito.verify(this.ddev, Mockito.times(2))
                .describeProject(Mockito.anyString(), Mockito.eq(getProject()), Mockito.eq("site-a"));

        // Restart invalidates services cache for that project.
        ApplicationManager.getApplication().invokeAndWait(() -> {
            panel.refreshProjectServices("site-a");
            PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
        });
        Mockito.verify(this.ddev, Mockito.times(3))
                .describeProject(Mockito.anyString(), Mockito.eq(getProject()), Mockito.eq("site-a"));

        // External description updates (e.g. add-on installed in terminal) invalidate the services cache.
        ApplicationManager.getApplication().invokeAndWait(() -> {
            getProject().getMessageBus().syncPublisher(DescriptionChangedListener.DESCRIPTION_CHANGED)
                    .onDescriptionChanged(Description.builder().name("site-a").build());
            PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
        });
        Mockito.verify(this.ddev, Mockito.times(4))
                .describeProject(Mockito.anyString(), Mockito.eq(getProject()), Mockito.eq("site-a"));

        // Collapsing and re-expanding the Services node reloads fresh services.
        ApplicationManager.getApplication().invokeAndWait(() -> {
            final DefaultMutableTreeNode nodeA = (DefaultMutableTreeNode) panel.getRootNode().getChildAt(0);
            final DefaultMutableTreeNode servicesNode = (DefaultMutableTreeNode) nodeA.getChildAt(2);
            final TreePath servicesPath = new TreePath(servicesNode.getPath());
            panel.getTree().collapsePath(servicesPath);
            panel.getTree().expandPath(servicesPath);
            PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
        });
        Mockito.verify(this.ddev, Mockito.times(5))
                .describeProject(Mockito.anyString(), Mockito.eq(getProject()), Mockito.eq("site-a"));

        // Stopping a project evicts its cached services.
        ApplicationManager.getApplication().invokeAndWait(() -> {
            panel.rebuildTree(List.of(stoppedA));
            panel.rebuildTree(List.of(runningA));
            final DefaultMutableTreeNode nodeA = (DefaultMutableTreeNode) panel.getRootNode().getChildAt(0);
            final DefaultMutableTreeNode servicesNode = (DefaultMutableTreeNode) nodeA.getChildAt(2);
            final DdevProjectsTree.ServicesGroup group = (DdevProjectsTree.ServicesGroup) servicesNode.getUserObject();
            assertThat(group.loaded).isFalse();
        });
    }

    @Test
    void overlappingRefreshCallsCoalesceIntoSingleFollowUp() throws Exception {
        final String basePath = Objects.requireNonNull(getProject().getBasePath());
        DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.RUNNING);

        final DdevProject runningA = project("site-a", basePath, "~/site-a",
                Description.Status.RUNNING, "running", "php", "https://site-a.ddev.site");
        final AtomicInteger listCalls = new AtomicInteger();
        final DdevProjectsPanel[] panelRef = new DdevProjectsPanel[1];
        Mockito.when(this.ddev.listProjects(Mockito.anyString(), Mockito.eq(getProject())))
                .thenAnswer(inv -> {
                    if (listCalls.incrementAndGet() == 2 && panelRef[0] != null) {
                        // Two overlapping refreshes while the second refresh is in flight coalesce into one.
                        panelRef[0].refresh();
                        panelRef[0].refresh();
                    }
                    return List.of(runningA);
                });

        final DdevProjectsPanel panel = createPanel();
        panelRef[0] = panel;
        ApplicationManager.getApplication().invokeAndWait(() -> {
            panel.refresh();
            PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
        });
        // 1 (initial) + 1 (triggered) + 1 (coalesced follow-up) = 3
        assertThat(listCalls.get()).isEqualTo(3);
    }

    @Test
    void deleteConfirmationWarnsAboutDatabaseRemoval() {
        final String message = DdevRunnerImpl.deleteConfirmationMessage(getProject(), "my-site");
        assertThat(message).contains("my-site").contains("database").contains("snapshot");
    }

    @Test
    void showsBinaryNotFoundStateWhenDdevIsUnavailableOrEmptyBinary() throws Exception {
        final var state = DdevStateStub.install(getProject(), getTestRootDisposable(), false, false, null).getState();
        Mockito.when(state.getDdevBinary()).thenReturn("");

        final DdevProjectsPanel panel = createPanel();

        ApplicationManager.getApplication().invokeAndWait(() -> {
            assertThat(panel.getRootNode().getChildCount()).isZero();
            assertThat(panel.getTree().getEmptyText().getText())
                    .isEqualTo(DdevIntegrationBundle.message("toolWindow.projects.notAvailable"));
        });
        Mockito.verify(this.ddev, Mockito.never()).listProjects(Mockito.anyString(), Mockito.any());
    }

    @Test
    void togglingFilterAfterLosingDdevCannotRestoreStaleProjects() {
        final String base = Objects.requireNonNull(getProject().getBasePath());
        DdevStateStub.install(getProject(), getTestRootDisposable(), false, false, null);
        final DdevProjectsPanel panel = createPanel();
        final DdevProject current = project("current", base, "~/current", Description.Status.RUNNING, "running", "php", null);
        ApplicationManager.getApplication().invokeAndWait(() -> {
            panel.rebuildTree(List.of(current));
            panel.refresh();
            panel.setShowingCurrentProjectOnly(true);
            assertThat(panel.getRootNode().getChildCount()).isZero();
            assertThat(panel.getTree().getEmptyText().getText())
                    .isEqualTo(DdevIntegrationBundle.message("toolWindow.projects.notAvailable"));
        });
    }

    @Test
    void collectOtherRunningFindsOtherProjectsWhenFilteredToCurrentProject() {
        final String basePath = Objects.requireNonNull(getProject().getBasePath());
        DdevStateStub.install(getProject(), getTestRootDisposable(), false, false, null);
        final DdevProjectsPanel panel = createPanel();
        final DdevProject current = project("current", basePath, "~/current",
                Description.Status.RUNNING, "running", "php", "https://current.ddev.site");
        final DdevProject other = project("other", "/tmp/other", "~/other",
                Description.Status.RUNNING, "running", "php", "https://other.ddev.site");

        ApplicationManager.getApplication().invokeAndWait(() -> {
            panel.rebuildTree(List.of(current, other));
            panel.setShowingCurrentProjectOnly(true);
            assertThat(panel.getRootNode().getChildCount()).isEqualTo(1);
            assertThat(panel.collectOtherRunning(current)).containsExactly("other");
        });
    }

    private DdevProjectsPanel createPanel() {
        final DdevProjectsPanel[] panelHolder = new DdevProjectsPanel[1];
        ApplicationManager.getApplication().invokeAndWait(() -> {
            panelHolder[0] = new DdevProjectsPanel(getProject(), getTestRootDisposable());
            PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
        });
        return panelHolder[0];
    }

    private static DdevProject project(String name, String appRoot, String shortRoot, Description.Status status,
                                       String statusDesc, String type, String primaryUrl) {
        return DdevProject.builder()
                .name(name).appRoot(appRoot).shortRoot(shortRoot)
                .status(status).statusDesc(statusDesc).type(type)
                .primaryUrl(primaryUrl).docroot("")
                .build();
    }

    private AnActionEvent event(AnAction action) {
        return TestActionEvent.createTestEvent(action, SimpleDataContext.getProjectContext(getProject()));
    }

    @Test
    void reloadsServicesWhenProjectRootChanges() throws Exception {
        String basePath = Objects.requireNonNull(getProject().getBasePath());
        DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.RUNNING);
        DdevProject first = project("site-a", basePath + "/first", "~/first", Description.Status.RUNNING, "running",
                "php", "https://site-a.ddev.site");
        DdevProject second = project("site-a", basePath + "/second", "~/second", Description.Status.RUNNING,
                "running", "php", "https://site-a.ddev.site");
        Mockito.when(this.ddev.listProjects(Mockito.anyString(), Mockito.eq(getProject())))
                .thenReturn(List.of(first), List.of(second));
        Mockito.when(this.ddev.describeProject(Mockito.anyString(), Mockito.eq(getProject()), Mockito.eq("site-a")))
                .thenReturn(Description.builder()
                                    .name("site-a")
                                    .services(Map.of("old", new Service("old", "https://old.test", null)))
                                    .build(),
                        Description.builder()
                                .name("site-a")
                                .services(Map.of("new", new Service("new", "https://new.test", null)))
                                .build());
        var panel = createPanel();
        ApplicationManager.getApplication().invokeAndWait(() -> {
            panel.setShowingCurrentProjectOnly(false);
            DefaultMutableTreeNode node = (DefaultMutableTreeNode) panel.getRootNode().getChildAt(0);
            panel.getTree().expandPath(new TreePath(node.getPath()));
            PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
            panel.refresh();
            PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
            node = (DefaultMutableTreeNode) panel.getRootNode().getChildAt(0);
            assertThat(((DdevProject) node.getUserObject()).getAppRoot()).isEqualTo(basePath + "/second");
            panel.getTree().expandPath(new TreePath(node.getPath()));
            PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
            var services = (DefaultMutableTreeNode) node.getChildAt(2);
            var entry =
                    (DdevProjectsTree.ServiceItem) ((DefaultMutableTreeNode) services.getChildAt(0)).getUserObject();
            assertThat(entry.name).isEqualTo("new");
        });
    }

    @Test
    void missingOrStartingProjectCannotBeStarted() {
        DdevStateStub.install(getProject(), getTestRootDisposable(), false, false, null);
        final DdevProjectsPanel panel = createPanel();
        final DdevLifecycleActions.Start start = new DdevLifecycleActions.Start(panel);
        for (Description.Status status : List.of(Description.Status.DIR_MISSING, Description.Status.CONFIG_MISSING,
                Description.Status.STARTING, Description.Status.UNHEALTHY)) {
            assertThat(start.isEnabledFor(project("gone", "/tmp/gone", "~/gone", status, "missing", "php", null)))
                    .as("Start action for %s", status).isFalse();
        }
    }

    @Test
    void stoppingStaleSelectionDoesNotStopANewCheckout() throws Exception {
        DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.RUNNING);
        final DdevProject original = project("site", "/tmp/first", "~/first", Description.Status.RUNNING, "running", "php", null);
        final DdevProject current = project("site", "/tmp/second", "~/second", Description.Status.RUNNING, "running", "php", null);
        Mockito.when(this.ddev.listProjects(Mockito.anyString(), Mockito.eq(getProject()))).thenReturn(List.of(original));
        final DdevProjectsPanel panel = createPanel();
        final DefaultMutableTreeNode node = (DefaultMutableTreeNode) panel.getRootNode().getChildAt(0);
        Mockito.when(this.ddev.listProjects(Mockito.anyString(), Mockito.eq(getProject()))).thenReturn(List.of(current));
        ApplicationManager.getApplication().invokeAndWait(() -> {
            panel.getTree().setSelectionPath(new TreePath(node.getPath()));
            assertThat(panel.getSelectedProject()).isEqualTo(original);
            final DdevLifecycleActions.Stop stop = new DdevLifecycleActions.Stop(panel);
            stop.actionPerformed(event(stop));
            PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
            final var refreshed = (DefaultMutableTreeNode) panel.getRootNode().getChildAt(0);
            assertThat(refreshed.getUserObject()).isEqualTo(current);
        });
        Mockito.verify(this.runner, Mockito.never()).stopProject(Mockito.eq(getProject()), Mockito.eq("site"), Mockito.any());
    }

    @Test
    void stopOthersRechecksEveryDisplayedRootBeforeStoppingAnyProject() throws Exception {
        DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.RUNNING);
        final var selected = project("selected", "/keep", null, Description.Status.RUNNING, "", "php", null);
        final var first = project("first", "/first", null, Description.Status.RUNNING, "", "php", null);
        final var second = project("second", "/second", null, Description.Status.RUNNING, "", "php", null);
        final var moved = project("second", "/replacement", null, Description.Status.RUNNING, "", "php", null);
        Mockito.when(this.ddev.listProjects(Mockito.anyString(), Mockito.eq(getProject())))
                .thenReturn(List.of(selected, first, second), List.of(selected, first, moved));
        final var panel = createPanel();
        ApplicationManager.getApplication().invokeAndWait(() -> {
            final var node = (DefaultMutableTreeNode) panel.getRootNode().getChildAt(0);
            panel.getTree().setSelectionPath(new TreePath(node.getPath()));
            final var action = new DdevLifecycleActions.StopOthers(panel);
            action.actionPerformed(event(action));
            PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
            assertThat(((DefaultMutableTreeNode) panel.getRootNode().getChildAt(2)).getUserObject()).isEqualTo(moved);
        });
        Mockito.verifyNoInteractions(this.runner);
    }

    @Test
    void changingBinaryWhileLoadingServicesDiscardsTheOldResponse() throws Exception {
        final var state = DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.RUNNING).getState();
        final var running = project("site", "/site", null, Description.Status.RUNNING, "running", "php", null);
        Mockito.when(this.ddev.listProjects(Mockito.anyString(), Mockito.eq(getProject()))).thenReturn(List.of(running));
        Mockito.when(this.ddev.listProjects("other-ddev", getProject())).thenReturn(List.of());
        Mockito.when(this.ddev.describeProject("ddev", getProject(), "site")).thenAnswer(invocation -> {
            Mockito.when(state.getDdevBinary()).thenReturn("other-ddev");
            return Description.builder().name("site").services(Map.of("old", new Service("old", "https://old.test", null))).build();
        });
        final var panel = createPanel();
        ApplicationManager.getApplication().invokeAndWait(() -> {
            final var node = (DefaultMutableTreeNode) panel.getRootNode().getChildAt(0);
            final var services = (DefaultMutableTreeNode) node.getChildAt(0);
            final var group = (DdevProjectsTree.ServicesGroup) services.getUserObject();
            panel.loadServices(services, group);
            PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
            assertThat(group.loaded).isFalse();
            assertThat(panel.getRootNode().getChildCount()).isZero();
        });
    }

    @Test
    void browserActionsRequireAWebOriginAndFallBackToAUsableServiceUrl() {
        for (String url : List.of("file:///tmp/site", "https://", "https://user@site", "bad url", "http://host:99999")) {
            assertThat(DdevProjectsTree.webUrl(url)).isNull();
        }
        final String valid = "http://[::1]:8025/";
        final var service = new DdevProjectsTree.ServiceItem("mailpit", new Service("mailpit", "file:///tmp/site", valid));
        assertThat(service.getUrl()).isEqualTo(valid);
    }

    @Test
    void ignoresServicesDescribedForAnotherProjectAndAllowsRetry() throws Exception {
        DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.RUNNING);
        final var running = project("site", "/site", null, Description.Status.RUNNING, "running", "php", null);
        Mockito.when(this.ddev.listProjects("ddev", getProject())).thenReturn(List.of(running));
        Mockito.when(this.ddev.describeProject("ddev", getProject(), "site")).thenReturn(
                Description.builder().name("other").services(Map.of(
                        "redis", new Service("redis", "https://other.test", null))).build(),
                Description.builder().name("site").build());
        final var panel = createPanel();
        ApplicationManager.getApplication().invokeAndWait(() -> {
            final var node = (DefaultMutableTreeNode) panel.getRootNode().getChildAt(0);
            final var services = (DefaultMutableTreeNode) node.getChildAt(0);
            final var group = (DdevProjectsTree.ServicesGroup) services.getUserObject();
            panel.loadServices(services, group);
            PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
            assertThat(group.loaded).isFalse();
            panel.loadServices(services, group);
            PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
            assertThat(group.loaded).isTrue();
        });
        Mockito.verify(this.ddev, Mockito.times(2)).describeProject("ddev", getProject(), "site");
    }

    @Test
    void displaysOnlyTheReplacementRegistryWhenTheBinaryChangesDuringRefresh() throws Exception {
        final var state = DdevStateStub.install(getProject(), getTestRootDisposable(), true, true,
                Description.Status.RUNNING).getState();
        final var stale = project("previous", "/site", null, Description.Status.RUNNING, "running", "php", null);
        final var current = project("new", "/other", null, Description.Status.RUNNING, "running", "php", null);
        Mockito.when(this.ddev.listProjects("ddev", getProject())).thenAnswer(invocation -> {
            Mockito.when(state.getDdevBinary()).thenReturn("replacement");
            return List.of(stale);
        });
        Mockito.when(this.ddev.listProjects("replacement", getProject())).thenReturn(List.of(current));
        final var panel = createPanel();
        ApplicationManager.getApplication().invokeAndWait(() -> {
            final var root = panel.getRootNode();
            assertThat(root.getChildCount()).isOne();
            assertThat(((DefaultMutableTreeNode) root.getChildAt(0)).getUserObject()).isSameAs(current);
        });
    }

    @Test
    void failedRegistryCheckNeverAuthorizesALifecycleCommand() throws Exception {
        DdevStateStub.install(getProject(), getTestRootDisposable(), true, true, Description.Status.RUNNING);
        final var site = project("site", "/site", null, Description.Status.RUNNING, "running", "php", null);
        Mockito.when(this.ddev.listProjects("ddev", getProject()))
                .thenReturn(List.of(site))
                .thenThrow(new CommandFailedException("unavailable"))
                .thenReturn(List.of());
        final var panel = createPanel();
        final Runnable command = Mockito.mock(Runnable.class);
        ApplicationManager.getApplication().invokeAndWait(() -> {
            panel.runIfCurrent(List.of(site), command);
            PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
            assertThat(panel.getRootNode().getChildCount()).isZero();
        });
        Mockito.verifyNoInteractions(command);
    }
}
