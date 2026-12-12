package de.php_perfect.intellij.ddev.toolwindow;

import com.intellij.icons.AllIcons;
import com.intellij.ide.BrowserUtil;
import com.intellij.ide.actions.RevealFileAction;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.actionSystem.ActionManager;
import com.intellij.openapi.actionSystem.ActionToolbar;
import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.DefaultActionGroup;
import com.intellij.openapi.actionSystem.Separator;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.options.ShowSettingsUtil;
import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.progress.Task;
import com.intellij.openapi.project.DumbAwareAction;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.MessageDialogBuilder;
import com.intellij.openapi.ui.SimpleToolWindowPanel;
import com.intellij.openapi.util.io.FileUtil;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.ui.PopupHandler;
import com.intellij.ui.ScrollPaneFactory;
import com.intellij.ui.SimpleTextAttributes;
import com.intellij.ui.treeStructure.Tree;
import com.intellij.util.messages.MessageBusConnection;
import de.php_perfect.intellij.ddev.DdevIntegrationBundle;
import de.php_perfect.intellij.ddev.DescriptionChangedListener;
import de.php_perfect.intellij.ddev.StateChangedListener;
import de.php_perfect.intellij.ddev.StateInitializedListener;
import de.php_perfect.intellij.ddev.cmd.CommandFailedException;
import de.php_perfect.intellij.ddev.cmd.Ddev;
import de.php_perfect.intellij.ddev.cmd.DdevProject;
import de.php_perfect.intellij.ddev.cmd.DdevRunner;
import de.php_perfect.intellij.ddev.cmd.DdevRunnerImpl;
import de.php_perfect.intellij.ddev.cmd.Description;
import de.php_perfect.intellij.ddev.settings.DdevSettingsConfigurable;
import de.php_perfect.intellij.ddev.settings.DdevSettingsState;
import de.php_perfect.intellij.ddev.state.DdevStateManager;
import de.php_perfect.intellij.ddev.state.State;
import de.php_perfect.intellij.ddev.util.DdevProjectOpener;
import de.php_perfect.intellij.ddev.util.DdevProjectRoot;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.Icon;
import javax.swing.event.TreeExpansionEvent;
import javax.swing.event.TreeWillExpandListener;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeModel;
import javax.swing.tree.TreePath;
import javax.swing.tree.TreeSelectionModel;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.File;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

import static de.php_perfect.intellij.ddev.toolwindow.DdevProjectsTree.*;

public final class DdevProjectsPanel extends SimpleToolWindowPanel {
    private final transient @NotNull Project ideProject;
    private final @NotNull DefaultMutableTreeNode root = new DefaultMutableTreeNode();
    private final @NotNull DefaultTreeModel treeModel = new DefaultTreeModel(this.root);
    private final @NotNull Tree tree;
    private boolean showCurrentProjectOnly;
    private transient @Nullable String lastLoadedBinary;
    private transient @NotNull List<DdevProject> lastLoadedProjects = List.of();
    private final transient @NotNull AtomicBoolean refreshInProgress = new AtomicBoolean(false);
    private final transient @NotNull AtomicBoolean refreshPending = new AtomicBoolean(false);
    private final transient @NotNull Map<String, List<ServiceItem>> cachedServices = new HashMap<>();

    public DdevProjectsPanel(@NotNull Project ideProject, @NotNull Disposable parentDisposable) {
        super(true, true);
        this.ideProject = ideProject;
        this.showCurrentProjectOnly = DdevSettingsState.getInstance(ideProject).showCurrentProjectOnly;

        this.tree = new Tree(this.treeModel);
        this.tree.setRootVisible(false);
        this.tree.setShowsRootHandles(true);
        this.tree.getSelectionModel().setSelectionMode(TreeSelectionModel.SINGLE_TREE_SELECTION);
        this.tree.setCellRenderer(new DdevProjectsTree.Renderer(ideProject));
        this.tree.getEmptyText().setText(DdevIntegrationBundle.message("toolWindow.projects.empty"));

        this.tree.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent event) {
                if (event.getClickCount() == 2) {
                    DdevProjectsPanel.this.openSelectedUrl();
                }
            }
        });

        this.tree.addTreeWillExpandListener(new TreeWillExpandListener() {
            @Override
            public void treeWillExpand(TreeExpansionEvent event) {
                DdevProjectsPanel.this.onTreeNodeExpanding(event.getPath().getLastPathComponent());
            }

            @Override
            public void treeWillCollapse(TreeExpansionEvent event) {
                DdevProjectsPanel.this.onTreeNodeCollapsing(event.getPath().getLastPathComponent());
            }
        });

        final DefaultActionGroup toolbarGroup = new DefaultActionGroup(
                new DdevLifecycleActions.Refresh(this),
                new DdevLifecycleActions.ToggleCurrentProjectOnly(this),
                Separator.getInstance(),
                new DdevLifecycleActions.Start(this),
                new DdevLifecycleActions.Stop(this),
                new DdevLifecycleActions.Restart(this),
                Separator.getInstance(),
                new OpenBrowserAction(),
                Objects.requireNonNull(ActionManager.getInstance().getAction("DdevIntegration.Run.PowerOff"))
        );

        final ActionToolbar toolbar = ActionManager.getInstance().createActionToolbar("DdevProjectsToolWindow", toolbarGroup, true);
        toolbar.setTargetComponent(this.tree);
        this.setToolbar(toolbar.getComponent());
        this.setContent(ScrollPaneFactory.createScrollPane(this.tree));

        final DefaultActionGroup contextMenu = new DefaultActionGroup(
                new DdevLifecycleActions.Start(this),
                new DdevLifecycleActions.Stop(this),
                new DdevLifecycleActions.Restart(this),
                new DdevLifecycleActions.StopOthers(this),
                Separator.getInstance(),
                new OpenBrowserAction(),
                new OpenInCurrentWindowAction(),
                new OpenInNewWindowAction(),
                new RevealDirectoryAction(),
                Separator.getInstance(),
                new OpenConfigFileAction(),
                Separator.getInstance(),
                new DeleteProjectAction()
        );
        PopupHandler.installPopupMenu(this.tree, contextMenu, "DdevProjectsPopup");

        // The DDEV binary and project state resolve asynchronously, possibly after this panel exists.
        final MessageBusConnection connection = ideProject.getMessageBus().connect(parentDisposable);
        connection.subscribe(StateInitializedListener.STATE_INITIALIZED, state -> this.refreshLater());
        connection.subscribe(StateChangedListener.DDEV_CHANGED, state -> this.refreshLater());
        connection.subscribe(DescriptionChangedListener.DESCRIPTION_CHANGED, this::onDescriptionChanged);

        this.refresh();
    }

    private void onDescriptionChanged(@Nullable Description description) {
        ApplicationManager.getApplication().invokeLater(() -> {
            if (description != null && description.getName() != null) {
                this.cachedServices.remove(description.getName());
            } else {
                this.cachedServices.clear();
            }
            this.refresh();
        }, this.ideProject.getDisposed());
    }

    private void onTreeNodeCollapsing(@Nullable Object node) {
        if (node instanceof DefaultMutableTreeNode treeNode && treeNode.getUserObject() instanceof ServicesGroup servicesGroup) {
            this.cachedServices.remove(servicesGroup.projectName);
            servicesGroup.loaded = false;
            treeNode.removeAllChildren();
            treeNode.add(new DefaultMutableTreeNode(LoadingItem.INSTANCE));
            this.treeModel.reload(treeNode);
        }
    }

    private void onTreeNodeExpanding(@Nullable Object node) {
        if (node instanceof DefaultMutableTreeNode treeNode && treeNode.getUserObject() instanceof ServicesGroup servicesGroup) {
            this.loadServices(treeNode, servicesGroup);
        } else if (node instanceof DefaultMutableTreeNode treeNode
                && treeNode.getUserObject() instanceof DdevProject
                && DdevSettingsState.getInstance(this.ideProject).expandServicesInProjectsToolWindow) {
            this.expandServicesChild(treeNode);
        }
    }

    private void expandServicesChild(@NotNull DefaultMutableTreeNode projectNode) {
        for (int i = 0; i < projectNode.getChildCount(); i++) {
            final DefaultMutableTreeNode child = (DefaultMutableTreeNode) projectNode.getChildAt(i);
            if (child.getUserObject() instanceof ServicesGroup) {
                ApplicationManager.getApplication().invokeLater(() -> {
                    if (child.getRoot() == this.root) {
                        this.tree.expandPath(new TreePath(child.getPath()));
                    }
                }, this.ideProject.getDisposed());
                break;
            }
        }
    }

    public void forceRefresh() {
        this.cachedServices.clear();
        this.refresh();
    }

    void refreshProjectServices(@NotNull String projectName) {
        this.cachedServices.remove(projectName);
        this.refreshLater();
    }

    public void refresh() {
        if (!this.refreshInProgress.compareAndSet(false, true)) {
            this.refreshPending.set(true);
            return;
        }

        final State state = DdevStateManager.getInstance(this.ideProject).getState();
        final String binary = state.getDdevBinary();

        if (!state.isAvailable() || binary == null || binary.isBlank()) {
            this.refreshPending.set(false);
            this.refreshInProgress.set(false);
            this.tree.getEmptyText().setText(DdevIntegrationBundle.message("toolWindow.projects.notAvailable"));
            this.tree.getEmptyText().appendLine(DdevIntegrationBundle.message("toolWindow.projects.configurePath"),
                    SimpleTextAttributes.LINK_PLAIN_ATTRIBUTES, event -> ShowSettingsUtil.getInstance()
                            .showSettingsDialog(this.ideProject, DdevSettingsConfigurable.class));
            this.clearProjects();
            return;
        }

        new Task.Backgroundable(this.ideProject, DdevIntegrationBundle.message("toolWindow.projects.loading"), true) {
            private @Nullable List<DdevProject> projects;

            @Override
            public void run(@NotNull ProgressIndicator indicator) {
                try {
                    this.projects = Ddev.getInstance().listProjects(binary, DdevProjectsPanel.this.ideProject);
                } catch (CommandFailedException exception) {
                    this.projects = null;
                }
            }

            @Override
            public void onSuccess() {
                if (DdevProjectsPanel.this.ideProject.isDisposed()) {
                    return;
                }
                if (!DdevProjectsPanel.this.isCurrentBinary(binary)) {
                    DdevProjectsPanel.this.refreshPending.set(true);
                    return;
                }
                if (this.projects != null) {
                    if (!binary.equals(DdevProjectsPanel.this.lastLoadedBinary)) {
                        DdevProjectsPanel.this.cachedServices.clear();
                    }
                    DdevProjectsPanel.this.lastLoadedBinary = binary;
                    DdevProjectsPanel.this.rebuildTree(this.projects);
                } else {
                    DdevProjectsPanel.this.tree.getEmptyText().setText(DdevIntegrationBundle.message("toolWindow.projects.loadFailed"));
                    DdevProjectsPanel.this.clearProjects();
                }
            }

            @Override
            public void onFinished() {
                DdevProjectsPanel.this.refreshInProgress.set(false);
                if (DdevProjectsPanel.this.refreshPending.getAndSet(false)) {
                    DdevProjectsPanel.this.refreshLater();
                }
            }
        }.queue();
    }

    private void clearProjects() {
        this.lastLoadedBinary = null;
        this.lastLoadedProjects = List.of();
        this.cachedServices.clear();
        this.root.removeAllChildren();
        this.treeModel.reload();
    }

    void rebuildTree(@NotNull List<DdevProject> projects) {
        final List<List<String>> expandedKeys = new ArrayList<>();
        final Enumeration<TreePath> expandedPaths = this.tree.getExpandedDescendants(new TreePath(this.root));
        if (expandedPaths != null) {
            while (expandedPaths.hasMoreElements()) {
                expandedKeys.add(nodeKeys(expandedPaths.nextElement()));
            }
        }
        final TreePath selectionPath = this.tree.getSelectionPath();
        final List<String> selectedKeys = selectionPath == null ? null : nodeKeys(selectionPath);

        this.pruneServicesCache(projects);
        this.lastLoadedProjects = projects;
        this.tree.getEmptyText().setText(DdevIntegrationBundle.message("toolWindow.projects.empty"));
        this.root.removeAllChildren();

        final String basePath = DdevProjectRoot.of(this.ideProject);

        for (final DdevProject ddevProject : projects) {
            if (!this.showCurrentProjectOnly || basePath == null || FileUtil.pathsEqual(basePath, ddevProject.getAppRoot())) {
                this.root.add(this.createProjectNode(ddevProject));
            }
        }

        this.treeModel.reload();
        this.restoreViewState(expandedKeys, selectedKeys);
    }

    private void pruneServicesCache(@NotNull List<DdevProject> projects) {
        final Map<String, String> runningRoots = new HashMap<>();
        for (final DdevProject ddevProject : projects) {
            if (ddevProject.isRunning() && ddevProject.getName() != null) {
                runningRoots.put(ddevProject.getName(), ddevProject.getAppRoot());
            }
        }
        this.cachedServices.keySet().retainAll(runningRoots.keySet());
        // DDEV can re-register a name for a different directory between refreshes.
        for (final DdevProject previous : this.lastLoadedProjects) {
            if (!Objects.equals(previous.getAppRoot(), runningRoots.get(previous.getName()))) {
                this.cachedServices.remove(previous.getName());
            }
        }
    }

    private @NotNull DefaultMutableTreeNode createProjectNode(@NotNull DdevProject ddevProject) {
        final DefaultMutableTreeNode projectNode = new DefaultMutableTreeNode(ddevProject);

        final String primaryUrl = DdevProjectsTree.webUrl(ddevProject.getPrimaryUrl());
        if (primaryUrl != null && ddevProject.isRunning()) {
            projectNode.add(new DefaultMutableTreeNode(new UrlItem(primaryUrl)));
        }

        if (ddevProject.getShortRoot() != null) {
            projectNode.add(new DefaultMutableTreeNode(new PathItem(ddevProject.getShortRoot(), ddevProject.getAppRoot())));
        }

        if (ddevProject.isRunning() && ddevProject.getName() != null) {
            final ServicesGroup servicesGroup = new ServicesGroup(ddevProject.getName());
            final DefaultMutableTreeNode servicesNode = new DefaultMutableTreeNode(servicesGroup);
            final List<ServiceItem> cached = this.cachedServices.get(ddevProject.getName());
            if (cached != null) {
                servicesGroup.loaded = true;
                populateServicesNode(servicesNode, cached);
            } else {
                servicesNode.add(new DefaultMutableTreeNode(LoadingItem.INSTANCE));
            }
            projectNode.add(servicesNode);
        }

        return projectNode;
    }

    private static void populateServicesNode(@NotNull DefaultMutableTreeNode servicesNode, @NotNull List<ServiceItem> items) {
        if (items.isEmpty()) {
            servicesNode.add(new DefaultMutableTreeNode(new MessageItem(
                    DdevIntegrationBundle.message("toolWindow.projects.node.noServices"), false)));
            return;
        }
        for (final ServiceItem item : items) {
            servicesNode.add(new DefaultMutableTreeNode(item));
        }
    }

    private void restoreViewState(@NotNull List<List<String>> expandedKeys, @Nullable List<String> selectedKeys) {
        for (List<String> keys : expandedKeys) {
            final TreePath path = this.findPath(keys);
            if (path.getPathCount() == keys.size() + 1) {
                this.tree.expandPath(path);
            }
        }
        if (selectedKeys != null && !selectedKeys.isEmpty()) {
            final TreePath path = this.findPath(selectedKeys);
            if (path.getPathCount() > 1) {
                this.tree.setSelectionPath(path);
            }
        }
    }

    private @NotNull TreePath findPath(@NotNull List<String> keys) {
        DefaultMutableTreeNode node = this.root;
        TreePath path = new TreePath(this.root);
        for (String key : keys) {
            final DefaultMutableTreeNode match = key == null ? null : findChildByKey(node, key);
            if (match == null) {
                break;
            }
            node = match;
            path = path.pathByAddingChild(match);
        }
        return path;
    }

    private static @Nullable DefaultMutableTreeNode findChildByKey(@NotNull DefaultMutableTreeNode parent, @NotNull String key) {
        for (int i = 0; i < parent.getChildCount(); i++) {
            final DefaultMutableTreeNode child = (DefaultMutableTreeNode) parent.getChildAt(i);
            if (key.equals(nodeKey(child.getUserObject()))) {
                return child;
            }
        }
        return null;
    }

    private static @NotNull List<String> nodeKeys(@NotNull TreePath path) {
        final List<String> keys = new ArrayList<>();
        for (int i = 1; i < path.getPathCount(); i++) {
            keys.add(nodeKey(((DefaultMutableTreeNode) path.getPathComponent(i)).getUserObject()));
        }
        return keys;
    }

    private static @Nullable String nodeKey(@Nullable Object userObject) {
        if (userObject instanceof DdevProject ddevProject) {
            return "project:" + ddevProject.getAppRoot() + ":" + ddevProject.getName();
        } else if (userObject instanceof UrlItem) {
            return "url";
        } else if (userObject instanceof PathItem) {
            return "path";
        } else if (userObject instanceof ServicesGroup) {
            return "services";
        } else if (userObject instanceof ServiceItem serviceItem) {
            return "service:" + serviceItem.name;
        }
        return null;
    }

    void loadServices(@NotNull DefaultMutableTreeNode servicesNode, @NotNull ServicesGroup servicesGroup) {
        if (servicesGroup.loaded) {
            return;
        }

        final String binary = this.lastLoadedBinary;
        if (binary == null || !this.isCurrentBinary(binary)) {
            this.forceRefresh();
            return;
        }

        servicesGroup.loaded = true;

        new Task.Backgroundable(this.ideProject, DdevIntegrationBundle.message("toolWindow.projects.loadingServices", servicesGroup.projectName), true) {
            private @Nullable Description description;

            @Override
            public void run(@NotNull ProgressIndicator indicator) {
                try {
                    this.description = Ddev.getInstance().describeProject(binary, DdevProjectsPanel.this.ideProject, servicesGroup.projectName);
                } catch (CommandFailedException exception) {
                    this.description = null;
                }
            }

            @Override
            public void onCancel() {
                servicesGroup.loaded = false;
            }

            @Override
            public void onSuccess() {
                if (DdevProjectsPanel.this.ideProject.isDisposed()) {
                    return;
                }
                if (!servicesGroup.loaded || servicesNode.getRoot() != DdevProjectsPanel.this.root) {
                    return;
                }

                if (!DdevProjectsPanel.this.isCurrentBinary(binary)) {
                    servicesGroup.loaded = false;
                    DdevProjectsPanel.this.forceRefresh();
                    return;
                }

                if (this.description != null) {
                    final List<ServiceItem> items = this.description.getServices().entrySet().stream()
                            .filter(entry -> entry.getKey() != null && entry.getValue() != null)
                            .filter(entry -> !"web".equals(entry.getKey()) && !"db".equals(entry.getKey()))
                            .sorted(Map.Entry.comparingByKey())
                            .map(entry -> new ServiceItem(entry.getKey(), entry.getValue()))
                            .toList();
                    DdevProjectsPanel.this.cachedServices.put(servicesGroup.projectName, items);
                    servicesNode.removeAllChildren();
                    populateServicesNode(servicesNode, items);
                } else {
                    // Left unloaded so the next expansion retries.
                    servicesGroup.loaded = false;
                    servicesNode.removeAllChildren();
                    servicesNode.add(new DefaultMutableTreeNode(new MessageItem(
                            DdevIntegrationBundle.message("toolWindow.projects.node.servicesFailed"), true)));
                }

                DdevProjectsPanel.this.treeModel.reload(servicesNode);
                DdevProjectsPanel.this.tree.expandPath(new TreePath(servicesNode.getPath()));
            }
        }.queue();
    }

    void refreshLater() {
        ApplicationManager.getApplication().invokeLater(this::refresh, this.ideProject.getDisposed());
    }

    @NotNull Tree getTree() {
        return this.tree;
    }

    @NotNull DefaultMutableTreeNode getRootNode() {
        return this.root;
    }

    @Nullable DefaultMutableTreeNode getSelectedNode() {
        final TreePath selectionPath = this.tree.getSelectionPath();
        return selectionPath == null ? null : (DefaultMutableTreeNode) selectionPath.getLastPathComponent();
    }

    @Nullable DdevProject getSelectedProject() {
        final DefaultMutableTreeNode node = this.getSelectedNode();
        return node != null && node.getUserObject() instanceof DdevProject ddevProject ? ddevProject : null;
    }

    @Nullable String selectedUrl() {
        final DefaultMutableTreeNode node = this.getSelectedNode();
        if (node == null) {
            return null;
        }
        return urlForUserObject(node.getUserObject());
    }

    private void openSelectedUrl() {
        final String url = this.selectedUrl();
        if (url != null) {
            BrowserUtil.browse(url);
        }
    }

    private static @Nullable String urlForUserObject(@Nullable Object userObject) {
        if (userObject instanceof UrlItem urlItem) {
            return DdevProjectsTree.webUrl(urlItem.url);
        }
        if (userObject instanceof ServiceItem serviceItem) {
            return serviceItem.getUrl();
        }
        if (userObject instanceof DdevProject ddevProject && ddevProject.isRunning()) {
            return DdevProjectsTree.webUrl(ddevProject.getPrimaryUrl());
        }
        return null;
    }

    @NotNull Project project() {
        return this.ideProject;
    }

    boolean isShowingCurrentProjectOnly() {
        return this.showCurrentProjectOnly;
    }

    void setShowingCurrentProjectOnly(boolean state) {
        this.showCurrentProjectOnly = state;
        DdevSettingsState.getInstance(this.ideProject).showCurrentProjectOnly = state;
        // Keep the current error message and configure link until a successful refresh.
        if (!this.lastLoadedProjects.isEmpty()) {
            this.rebuildTree(this.lastLoadedProjects);
        }
    }

    @NotNull List<DdevProject> otherRunningProjects(@NotNull DdevProject selected) {
        return this.lastLoadedProjects.stream().filter(other -> other.isRunning() && other.getName() != null
                && !Objects.equals(other.getName(), selected.getName())).toList();
    }

    @NotNull List<String> collectOtherRunning(@NotNull DdevProject selected) {
        return this.otherRunningProjects(selected).stream().map(DdevProject::getName).toList();
    }

    private boolean isCurrentBinary(@Nullable String binary) {
        final State state = DdevStateManager.getInstance(this.ideProject).getState();
        return state.isAvailable() && binary != null && binary.equals(state.getDdevBinary());
    }

    // Lifecycle commands address a project by name. Check all affected rows in one fresh
    // registry read and refuse the entire batch if a name was reused or its status changed.
    void runIfCurrent(@NotNull List<DdevProject> targets, @NotNull Runnable command) {
        final String binary = this.lastLoadedBinary;
        if (binary == null || !this.isCurrentBinary(binary)) {
            this.forceRefresh();
            return;
        }
        new Task.Backgroundable(this.ideProject, DdevIntegrationBundle.message("toolWindow.projects.loading"), true) {
            private boolean verified;

            @Override
            public void run(@NotNull ProgressIndicator indicator) {
                try {
                    final var registry = Ddev.getInstance().listProjects(binary, DdevProjectsPanel.this.ideProject);
                    this.verified = targets.stream().allMatch(target -> stillRegistered(target, registry));
                } catch (CommandFailedException ignored) {
                    this.verified = false;
                }
            }

            @Override
            public void onSuccess() {
                if (DdevProjectsPanel.this.ideProject.isDisposed()) {
                    return;
                }
                if (this.verified && DdevProjectsPanel.this.isCurrentBinary(binary)
                        && binary.equals(DdevProjectsPanel.this.lastLoadedBinary)) {
                    command.run();
                } else {
                    DdevProjectsPanel.this.forceRefresh();
                }
            }
        }.queue();
    }

    private static boolean stillRegistered(DdevProject target, List<DdevProject> registry) {
        final String name = target.getName();
        final String root = target.getAppRoot();
        if (name == null || name.isBlank() || name.startsWith("-") || root == null || root.isBlank()
                || target.getStatus() == null) {
            return false;
        }
        final List<DdevProject> matches = registry.stream()
                .filter(row -> name.equalsIgnoreCase(row.getName())).toList();
        return matches.size() == 1 && name.equals(matches.getFirst().getName())
                && target.getStatus() == matches.getFirst().getStatus()
                && FileUtil.pathsEqual(root, matches.getFirst().getAppRoot());
    }

    private abstract class SelectionAwareAction extends DdevProjectAction {
        SelectionAwareAction(@NotNull String text, @Nullable Icon icon) {
            super(DdevProjectsPanel.this, text, icon);
        }
    }

    final class OpenBrowserAction extends DumbAwareAction {
        OpenBrowserAction() {
            super(DdevIntegrationBundle.message("toolWindow.projects.action.openBrowser"), null, AllIcons.General.Web);
        }

        @Override
        public void update(@NotNull AnActionEvent e) {
            final DefaultMutableTreeNode node = DdevProjectsPanel.this.getSelectedNode();
            final Object selected = node != null ? node.getUserObject() : null;
            final String url = urlForUserObject(selected);
            e.getPresentation().setEnabledAndVisible(url != null);

            if (selected instanceof ServiceItem serviceItem) {
                e.getPresentation().setText(DdevIntegrationBundle.message(
                        "toolWindow.projects.action.openService", serviceItem.name));
            } else {
                e.getPresentation().setText(DdevIntegrationBundle.message("toolWindow.projects.action.openBrowser"));
            }
        }

        @Override
        public void actionPerformed(@NotNull AnActionEvent e) {
            DdevProjectsPanel.this.openSelectedUrl();
        }

        @Override
        public @NotNull ActionUpdateThread getActionUpdateThread() {
            return ActionUpdateThread.EDT;
        }
    }

    private static boolean hasLocalRoot(@Nullable DdevProject selected) {
        if (selected == null || selected.getAppRoot() == null) {
            return false;
        }
        try {
            return Path.of(selected.getAppRoot()).isAbsolute();
        } catch (java.nio.file.InvalidPathException ignored) {
            return false;
        }
    }

    final class OpenInCurrentWindowAction extends SelectionAwareAction {
        OpenInCurrentWindowAction() {
            super(DdevIntegrationBundle.message("toolWindow.projects.action.openInCurrentWindow"), AllIcons.Actions.MenuOpen);
        }

        @Override
        protected boolean isEnabledFor(@Nullable DdevProject selected) {
            return hasLocalRoot(selected);
        }

        @Override
        protected void perform(@NotNull DdevProject selected) {
            if (selected.getAppRoot() != null) {
                DdevProjectOpener.openInCurrentWindow(selected.getAppRoot(), DdevProjectsPanel.this.ideProject);
            }
        }
    }

    final class OpenInNewWindowAction extends SelectionAwareAction {
        OpenInNewWindowAction() {
            super(DdevIntegrationBundle.message("toolWindow.projects.action.openInNewWindow"), AllIcons.Actions.MenuOpen);
        }

        @Override
        protected boolean isEnabledFor(@Nullable DdevProject selected) {
            return hasLocalRoot(selected);
        }

        @Override
        protected void perform(@NotNull DdevProject selected) {
            if (selected.getAppRoot() != null) {
                DdevProjectOpener.openInNewWindow(selected.getAppRoot());
            }
        }
    }

    final class RevealDirectoryAction extends SelectionAwareAction {
        RevealDirectoryAction() {
            super(DdevIntegrationBundle.message("toolWindow.projects.action.revealDirectory"), AllIcons.Nodes.Folder);
        }

        @Override
        protected boolean isEnabledFor(@Nullable DdevProject selected) {
            return hasLocalRoot(selected);
        }

        @Override
        protected void perform(@NotNull DdevProject selected) {
            if (selected.getAppRoot() != null) {
                RevealFileAction.openDirectory(new File(selected.getAppRoot()));
            }
        }
    }

    final class OpenConfigFileAction extends SelectionAwareAction {
        OpenConfigFileAction() {
            super(DdevIntegrationBundle.message("toolWindow.projects.action.openConfig"), AllIcons.Actions.EditSource);
        }

        @Override
        protected boolean isEnabledFor(@Nullable DdevProject selected) {
            return hasLocalRoot(selected);
        }

        @Override
        protected void perform(@NotNull DdevProject selected) {
            final String appRoot = selected.getAppRoot();

            if (appRoot == null) {
                return;
            }

            final Path configPath = Path.of(appRoot, ".ddev", "config.yaml");
            final VirtualFile configFile = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(configPath);

            if (configFile != null) {
                FileEditorManager.getInstance(DdevProjectsPanel.this.ideProject).openFile(configFile, true);
            }
        }
    }

    final class DeleteProjectAction extends SelectionAwareAction {
        DeleteProjectAction() {
            super(DdevIntegrationBundle.message("toolWindow.projects.action.delete"), AllIcons.General.Delete);
        }

        @Override
        protected void perform(@NotNull DdevProject selected) {
            if (selected.getAppRoot() == null || selected.getAppRoot().isBlank()) {
                return;
            }
            final String projectName = Objects.requireNonNull(selected.getName());
            final String binary = DdevProjectsPanel.this.lastLoadedBinary;
            final boolean confirmed = MessageDialogBuilder.yesNo(
                    DdevIntegrationBundle.message("toolWindow.projects.delete.confirm.title"),
                    DdevRunnerImpl.deleteConfirmationMessage(DdevProjectsPanel.this.ideProject, projectName)
                            + "\n" + selected.getAppRoot()
            ).ask(DdevProjectsPanel.this.ideProject);

            if (confirmed && !DdevProjectsPanel.this.isCurrentBinary(binary)) {
                DdevProjectsPanel.this.forceRefresh();
                return;
            }
            if (confirmed) {
                DdevRunner.getInstance().deleteProject(DdevProjectsPanel.this.ideProject,
                        projectName, selected.getAppRoot(), DdevProjectsPanel.this::refreshLater);
            }
        }
    }
}
