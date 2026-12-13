package de.php_perfect.intellij.ddev.php;

import com.intellij.execution.configuration.EnvironmentVariablesData;
import com.intellij.notification.Notification;
import com.intellij.notification.NotificationsManager;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.remote.CredentialsType;
import com.intellij.remote.RemoteMappingsManager;
import com.intellij.remote.ext.UnknownCredentialsHolder;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.jetbrains.php.composer.ComposerDataService;
import com.jetbrains.php.composer.execution.ComposerExecution;
import com.jetbrains.php.composer.execution.UnknownComposerExecution;
import com.jetbrains.php.composer.execution.executable.ExecutableComposerExecution;
import com.jetbrains.php.config.PhpProjectConfigurationFacade;
import com.jetbrains.php.config.interpreters.PhpInterpreter;
import com.jetbrains.php.config.interpreters.PhpInterpretersManagerImpl;
import com.jetbrains.php.config.interpreters.PhpInterpretersPhpInfoCacheImpl;
import com.jetbrains.php.config.interpreters.PhpInterpretersSerializer;
import com.jetbrains.php.config.interpreters.PhpInterpretersStateListener;
import com.jetbrains.php.config.phpInfo.PhpInfo;
import com.jetbrains.php.config.phpInfo.PhpInfoUtil;
import com.jetbrains.php.remote.composer.ComposerRemoteInterpreterExecution;
import com.jetbrains.php.remote.interpreter.PhpRemoteSdkAdditionalData;
import com.jetbrains.php.tools.quality.QualityToolConfiguration;
import com.jetbrains.php.tools.quality.QualityToolType;
import de.php_perfect.intellij.ddev.index.IndexEntry;
import de.php_perfect.intellij.ddev.index.ManagedConfigurationIndex;
import de.php_perfect.intellij.ddev.php.remote.DdevPhpSdkHelpersManager;
import de.php_perfect.intellij.ddev.remote.DdevCredentialsHolder;
import de.php_perfect.intellij.ddev.remote.DdevCredentialsType;
import org.jdom.Element;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

final class PhpInterpreterProviderImplTest extends BasePlatformTestCase {
    private final PhpInfo phpInfo = new PhpInfo();
    private ComposerExecution originalComposerExecution;
    private MockedStatic<PhpInfoUtil> phpInfoUtil;

    private final List<Runnable> restoreQualityTools = new ArrayList<>();

    private <T extends QualityToolConfiguration> void saveQualitySettings(QualityToolType<T> tool) {
        final var manager = tool.getConfigurationManager(getProject());
        final var original = new ArrayList<>(manager.getAllSettings());
        this.restoreQualityTools.add(() -> manager.setSettings(original));
    }

    private void restoreQualityToolSettings() {
        this.restoreQualityTools.forEach(Runnable::run);
    }

    @Override
    @BeforeEach
    protected void setUp() throws Exception {
        super.setUp();
        for (var tool : QualityToolType.getQualityToolTypes()) {
            saveQualitySettings(tool);
        }
        this.phpInfoUtil = Mockito.mockStatic(PhpInfoUtil.class);
        this.phpInfoUtil.when(() -> PhpInfoUtil.getPhpInfo(Mockito.any(), Mockito.any(PhpInterpreter.class), Mockito.any())).thenReturn(this.phpInfo);
        this.originalComposerExecution = ComposerDataService.getInstance(this.getProject()).getComposerExecution();
        ComposerDataService.getInstance(this.getProject()).setComposerExecution(ComposerExecution.DEFAULT);
    }

    @Override
    @AfterEach
    protected void tearDown() throws Exception {
        try {
            // Restore auto-created tool entries before removing their default interpreter on 2025.1.
            this.restoreQualityToolSettings();
            PhpProjectConfigurationFacade.getInstance(this.getProject()).getProjectConfiguration().setInterpreterName(null);
            PhpInterpretersManagerImpl.getInstance(this.getProject()).setInterpreters(new ArrayList<>());
            ComposerDataService.getInstance(this.getProject()).setComposerExecution(this.originalComposerExecution);
            ManagedConfigurationIndex.getInstance(this.getProject()).remove(DdevInterpreterConfig.class);
            ApplicationManager.getApplication().invokeAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);
            final NotificationsManager notificationsManager = NotificationsManager.getNotificationsManager();
            for (Notification notification : notificationsManager.getNotificationsOfType(Notification.class, this.getProject())) {
                notificationsManager.expire(notification);
            }
        } finally {
            this.restoreQualityTools.clear();
            try {
                if (this.phpInfoUtil != null) {
                    this.phpInfoUtil.close();
                }
            } finally {
                super.tearDown();
            }
        }
    }

    @Test
    void registersNewDdevInterpreter() {
        final DdevInterpreterConfig config = new DdevInterpreterConfig("acol", "php8.1");

        new PhpInterpreterProviderImpl(this.getProject()).registerInterpreter(config);

        final List<PhpInterpreter> interpreters = PhpInterpretersManagerImpl.getInstance(this.getProject()).getInterpreters();
        Assertions.assertEquals(1, interpreters.size());

        final PhpInterpreter interpreter = interpreters.get(0);
        Assertions.assertEquals("acol", interpreter.getName());
        Assertions.assertTrue(interpreter.isProjectLevel());
        Assertions.assertInstanceOf(PhpRemoteSdkAdditionalData.class, interpreter.getPhpSdkAdditionalData());

        final PhpRemoteSdkAdditionalData sdkData = (PhpRemoteSdkAdditionalData) interpreter.getPhpSdkAdditionalData();
        Assertions.assertSame(DdevCredentialsType.getInstance(), sdkData.getRemoteConnectionType());
        Assertions.assertEquals(DdevPhpSdkHelpersManager.DEFAULT_HELPERS_DIR, sdkData.getHelpersPath());
        Assertions.assertEquals(new DdevCredentialsHolder("acol"), sdkData.connectionCredentials().getCredentials());

        Assertions.assertEquals("acol", PhpProjectConfigurationFacade.getInstance(this.getProject()).getProjectConfiguration().getInterpreterName());
        final ComposerExecution composerExecution = ComposerDataService.getInstance(this.getProject()).getComposerExecution();
        Assertions.assertInstanceOf(ComposerRemoteInterpreterExecution.class, composerExecution);
        Assertions.assertEquals("acol", ((ComposerRemoteInterpreterExecution) composerExecution).getInterpreterName());
        Assertions.assertEquals("composer", ((ComposerRemoteInterpreterExecution) composerExecution).getComposerPath());
        Assertions.assertSame(this.phpInfo, PhpInterpretersPhpInfoCacheImpl.getInstance(this.getProject()).getPhpInfo("acol"));

        final IndexEntry indexEntry = ManagedConfigurationIndex.getInstance(this.getProject()).get(DdevInterpreterConfig.class);
        Assertions.assertNotNull(indexEntry);
        Assertions.assertEquals(interpreter.getId(), indexEntry.id());
        Assertions.assertTrue(indexEntry.hashEquals(config.hashCode()));

        final RemoteMappingsManager.Mappings mappings = RemoteMappingsManager.getInstance(this.getProject()).getForServer("php", interpreter.getId());
        Assertions.assertNotNull(mappings);
        Assertions.assertEquals("/var/www/html", mappings.getSettings().get(0).getRemoteRoot());
    }

    @Test
    void upToDateInterpreterIsLeftUntouched() {
        final DdevInterpreterConfig config = new DdevInterpreterConfig("acol", "php8.1");
        final PhpInterpreterProviderImpl provider = new PhpInterpreterProviderImpl(this.getProject());
        provider.registerInterpreter(config);

        final PhpInterpreter interpreter = PhpInterpretersManagerImpl.getInstance(this.getProject()).getInterpreters().get(0);
        interpreter.setName("renamed");

        provider.registerInterpreter(config);

        final List<PhpInterpreter> interpreters = PhpInterpretersManagerImpl.getInstance(this.getProject()).getInterpreters();
        Assertions.assertEquals(1, interpreters.size());
        Assertions.assertEquals("renamed", interpreters.get(0).getName());
    }

    @Test
    void changedConfigurationUpdatesManagedInterpreter() {
        final PhpInterpreterProviderImpl provider = new PhpInterpreterProviderImpl(this.getProject());
        provider.registerInterpreter(new DdevInterpreterConfig("acol", "php8.1"));
        final String id = PhpInterpretersManagerImpl.getInstance(this.getProject()).getInterpreters().get(0).getId();

        final DdevInterpreterConfig changedConfig = new DdevInterpreterConfig("acol", "php8.3");
        provider.registerInterpreter(changedConfig);

        final List<PhpInterpreter> interpreters = PhpInterpretersManagerImpl.getInstance(this.getProject()).getInterpreters();
        Assertions.assertEquals(1, interpreters.size());
        Assertions.assertEquals(id, interpreters.get(0).getId());
        Assertions.assertTrue(ManagedConfigurationIndex.getInstance(this.getProject()).isUpToDate(DdevInterpreterConfig.class, changedConfig.hashCode()));
    }

    @Test
    void legacyInterpreterIsReusedAndPreservesExplicitComposerExecutable() {
        final PhpInterpretersManagerImpl interpretersManager = PhpInterpretersManagerImpl.getInstance(this.getProject());
        final PhpInterpreter legacyInterpreter = new PhpInterpreter();
        legacyInterpreter.setName("DDEV");
        legacyInterpreter.setIsProjectLevel(true);
        interpretersManager.setInterpreters(new ArrayList<>(List.of(legacyInterpreter)));

        PhpProjectConfigurationFacade.getInstance(this.getProject()).getProjectConfiguration().setInterpreterName("other");
        final ExecutableComposerExecution customComposer = new ExecutableComposerExecution("/usr/local/bin/composer");
        ComposerDataService.getInstance(this.getProject()).setComposerExecution(customComposer);

        new PhpInterpreterProviderImpl(this.getProject()).registerInterpreter(new DdevInterpreterConfig("acol", "php8.1"));

        final List<PhpInterpreter> interpreters = interpretersManager.getInterpreters();
        Assertions.assertEquals(1, interpreters.size());
        Assertions.assertEquals(legacyInterpreter.getId(), interpreters.get(0).getId());
        Assertions.assertEquals("acol", interpreters.get(0).getName());
        Assertions.assertSame(
                DdevCredentialsType.getInstance(),
                ((PhpRemoteSdkAdditionalData) interpreters.get(0).getPhpSdkAdditionalData()).getRemoteConnectionType()
        );
        Assertions.assertEquals("other", PhpProjectConfigurationFacade.getInstance(this.getProject()).getProjectConfiguration().getInterpreterName());
        Assertions.assertSame(customComposer, ComposerDataService.getInstance(this.getProject()).getComposerExecution());
    }

    @Test
    void remapsLegacyDdevComposerXmlExecutionToRemoteInterpreter() {
        final ComposerDataService composerService = ComposerDataService.getInstance(this.getProject());
        final Element legacyExecutionElement = new Element("execution")
                .addContent(new Element("ddev").setAttribute("type", "ddev"));
        final ComposerDataService.ComposerState state = composerService.getState();
        state.setExecutionElement(legacyExecutionElement);
        composerService.loadState(state);
        Assertions.assertInstanceOf(UnknownComposerExecution.class, composerService.getComposerExecution());

        final PhpInterpreterProviderImpl provider = new PhpInterpreterProviderImpl(this.getProject());
        final DdevInterpreterConfig config = new DdevInterpreterConfig("acol", "php8.3");
        provider.registerInterpreter(config);

        final ComposerExecution migrated = composerService.getComposerExecution();
        Assertions.assertInstanceOf(ComposerRemoteInterpreterExecution.class, migrated);
        Assertions.assertEquals("acol", ((ComposerRemoteInterpreterExecution) migrated).getInterpreterName());
        Assertions.assertEquals("composer", ((ComposerRemoteInterpreterExecution) migrated).getComposerPath());

        // Also remaps on the up-to-date interpreter fast path (e.g. direct <ddev/> UnknownComposerExecution)
        composerService.setComposerExecution(new UnknownComposerExecution(new Element("ddev")));
        provider.registerInterpreter(config);
        final ComposerExecution remappedOnFastPath = composerService.getComposerExecution();
        Assertions.assertInstanceOf(ComposerRemoteInterpreterExecution.class, remappedOnFastPath);
        Assertions.assertEquals("acol", ((ComposerRemoteInterpreterExecution) remappedOnFastPath).getInterpreterName());
    }

    @Test
    void composerRemoteExecutionFollowsRenamesAndRemapsBrokenInterpreters() {
        final PhpInterpretersManagerImpl interpretersManager = PhpInterpretersManagerImpl.getInstance(this.getProject());
        final PhpInterpreter otherValid = new PhpInterpreter();
        otherValid.setName("custom-php");
        interpretersManager.setInterpreters(new ArrayList<>(List.of(otherValid)));

        final ComposerDataService composerService = ComposerDataService.getInstance(this.getProject());
        final PhpInterpreterProviderImpl provider = new PhpInterpreterProviderImpl(this.getProject());

        // Broken remote interpreter reference is remapped to DDEV
        composerService.setComposerExecution(new ComposerRemoteInterpreterExecution("deleted-php", ""));
        provider.registerInterpreter(new DdevInterpreterConfig("old-name", "php8.3"));
        ComposerRemoteInterpreterExecution remote = (ComposerRemoteInterpreterExecution) composerService.getComposerExecution();
        Assertions.assertEquals("old-name", remote.getInterpreterName());
        Assertions.assertEquals("composer", remote.getComposerPath());

        // Custom composer path is preserved across DDEV interpreter rename
        composerService.setComposerExecution(new ComposerRemoteInterpreterExecution("old-name", "/usr/local/bin/composer"));
        provider.registerInterpreter(new DdevInterpreterConfig("new-name", "php8.3"));
        remote = (ComposerRemoteInterpreterExecution) composerService.getComposerExecution();
        Assertions.assertEquals("new-name", remote.getInterpreterName());
        Assertions.assertEquals("/usr/local/bin/composer", remote.getComposerPath());

        // Explicit valid non-DDEV remote interpreter is preserved
        composerService.setComposerExecution(new ComposerRemoteInterpreterExecution("custom-php", "composer"));
        provider.registerInterpreter(new DdevInterpreterConfig("new-name", "php8.3"));
        remote = (ComposerRemoteInterpreterExecution) composerService.getComposerExecution();
        Assertions.assertEquals("custom-php", remote.getInterpreterName());

        // Unknown non-DDEV composer execution is left alone
        final UnknownComposerExecution foreignUnknown = new UnknownComposerExecution(new Element("execution").addContent(new Element("other")));
        composerService.setComposerExecution(foreignUnknown);
        provider.registerInterpreter(new DdevInterpreterConfig("new-name", "php8.3"));
        Assertions.assertSame(foreignUnknown, composerService.getComposerExecution());
    }

    @Test
    void persistedInterpreterSurvivesXmlRoundTripAndIsNotReupdated() {
        final DdevInterpreterConfig config = new DdevInterpreterConfig("acol", "php8.3");
        final PhpInterpreterProviderImpl provider = new PhpInterpreterProviderImpl(this.getProject());
        provider.registerInterpreter(config);

        final PhpInterpretersManagerImpl interpretersManager = PhpInterpretersManagerImpl.getInstance(this.getProject());
        final Element serialized = PhpInterpretersSerializer.serialize(interpretersManager.getInterpreters());
        final List<PhpInterpreter> reloaded = PhpInterpretersSerializer.deserialize(this.getProject(), serialized);

        Assertions.assertEquals(1, reloaded.size());
        final PhpRemoteSdkAdditionalData reloadedData = (PhpRemoteSdkAdditionalData) reloaded.get(0).getPhpSdkAdditionalData();
        Assertions.assertSame(DdevCredentialsType.getInstance(), reloadedData.getRemoteConnectionType());
        Assertions.assertEquals(new DdevCredentialsHolder("acol"), reloadedData.connectionCredentials().getCredentials());

        reloaded.get(0).setName("kept-after-restart");
        interpretersManager.setInterpreters(reloaded);

        provider.registerInterpreter(config);

        Assertions.assertEquals("kept-after-restart", interpretersManager.getInterpreters().get(0).getName());
    }

    @Test
    void projectSelectionFollowsLegacyAndManagedInterpreterRenames() {
        final PhpInterpretersManagerImpl interpretersManager = PhpInterpretersManagerImpl.getInstance(this.getProject());
        final PhpInterpreter legacyInterpreter = new PhpInterpreter();
        legacyInterpreter.setName("DDEV");
        legacyInterpreter.setIsProjectLevel(true);
        interpretersManager.setInterpreters(new ArrayList<>(List.of(legacyInterpreter)));
        PhpProjectConfigurationFacade.getInstance(this.getProject()).getProjectConfiguration().setInterpreterName("DDEV");

        final PhpInterpreterProviderImpl provider = new PhpInterpreterProviderImpl(this.getProject());
        provider.registerInterpreter(new DdevInterpreterConfig("old-name", "php8.3"));
        Assertions.assertEquals("old-name", PhpProjectConfigurationFacade.getInstance(this.getProject()).getProjectConfiguration().getInterpreterName());

        provider.registerInterpreter(new DdevInterpreterConfig("new-name", "php8.3"));
        Assertions.assertEquals("new-name", PhpProjectConfigurationFacade.getInstance(this.getProject()).getProjectConfiguration().getInterpreterName());
    }

    @Test
    void recreatesInterpreterWhenIndexedInterpreterIsMissingOrNonDdev() {
        final DdevInterpreterConfig config = new DdevInterpreterConfig("acol", "php8.3");
        final PhpInterpreterProviderImpl provider = new PhpInterpreterProviderImpl(this.getProject());
        provider.registerInterpreter(config);

        final PhpInterpretersManagerImpl interpretersManager = PhpInterpretersManagerImpl.getInstance(this.getProject());
        interpretersManager.setInterpreters(new ArrayList<>());
        provider.registerInterpreter(config);
        Assertions.assertEquals(1, interpretersManager.getInterpreters().size());

        final PhpInterpreter existing = interpretersManager.getInterpreters().get(0);
        final PhpInterpreter localReplacement = new PhpInterpreter();
        localReplacement.setId(existing.getId());
        localReplacement.setName("local");
        // Clear quality tool entries referencing the previous default interpreter before replacing it on 2025.1.
        this.restoreQualityToolSettings();
        interpretersManager.setInterpreters(new ArrayList<>(List.of(localReplacement)));
        provider.registerInterpreter(config);
        Assertions.assertInstanceOf(PhpRemoteSdkAdditionalData.class, localReplacement.getPhpSdkAdditionalData());
        Assertions.assertSame(
                DdevCredentialsType.getInstance(),
                ((PhpRemoteSdkAdditionalData) localReplacement.getPhpSdkAdditionalData()).getRemoteConnectionType()
        );
    }

    @Test
    void firstTimeSetupSelectsDdevOverPreselectedLocalInterpreterAndRespectsLaterUserChange() {
        PhpProjectConfigurationFacade.getInstance(this.getProject()).getProjectConfiguration().setInterpreterName("Local PHP 8.3");
        ComposerDataService.getInstance(this.getProject()).setComposerExecution(new ExecutableComposerExecution("/usr/local/bin/composer"));

        final PhpInterpreterProviderImpl provider = new PhpInterpreterProviderImpl(this.getProject());
        provider.registerInterpreter(new DdevInterpreterConfig("acol", "php8.3"));

        Assertions.assertEquals("acol", PhpProjectConfigurationFacade.getInstance(this.getProject()).getProjectConfiguration().getInterpreterName());
        final ComposerExecution composerExecution = ComposerDataService.getInstance(this.getProject()).getComposerExecution();
        Assertions.assertInstanceOf(ComposerRemoteInterpreterExecution.class, composerExecution);
        Assertions.assertEquals("acol", ((ComposerRemoteInterpreterExecution) composerExecution).getInterpreterName());

        // After first-time setup, manual user overrides are preserved on subsequent config updates.
        PhpProjectConfigurationFacade.getInstance(this.getProject()).getProjectConfiguration().setInterpreterName("Local PHP 8.3");
        final ExecutableComposerExecution customComposer = new ExecutableComposerExecution("/opt/custom/composer");
        ComposerDataService.getInstance(this.getProject()).setComposerExecution(customComposer);
        provider.registerInterpreter(new DdevInterpreterConfig("acol", "php8.4"));

        Assertions.assertEquals("Local PHP 8.3", PhpProjectConfigurationFacade.getInstance(this.getProject()).getProjectConfiguration().getInterpreterName());
        Assertions.assertSame(customComposer, ComposerDataService.getInstance(this.getProject()).getComposerExecution());
    }

    @Test
    void blankProjectInterpreterNameIsReplacedWithDdevInterpreter() {
        final PhpInterpreterProviderImpl provider = new PhpInterpreterProviderImpl(this.getProject());
        provider.registerInterpreter(new DdevInterpreterConfig("acol", "php8.3"));

        PhpProjectConfigurationFacade.getInstance(this.getProject()).getProjectConfiguration().setInterpreterName("   ");
        provider.registerInterpreter(new DdevInterpreterConfig("acol", "php8.4"));

        Assertions.assertEquals("acol", PhpProjectConfigurationFacade.getInstance(this.getProject()).getProjectConfiguration().getInterpreterName());
    }

    @Test
    void restoresBlankNameWithUnchangedPhpVersion() {
        final PhpInterpreterProviderImpl provider = new PhpInterpreterProviderImpl(this.getProject());
        provider.registerInterpreter(new DdevInterpreterConfig("acol", "php8.3"));

        PhpProjectConfigurationFacade.getInstance(this.getProject())
                .getProjectConfiguration()
                .setInterpreterName("   ");
        provider.registerInterpreter(new DdevInterpreterConfig("acol", "php8.3"));

        Assertions.assertEquals("acol",
                PhpProjectConfigurationFacade.getInstance(this.getProject())
                        .getProjectConfiguration()
                        .getInterpreterName());
    }

    @Test
    void firstChoiceResolvesToDdevWhenNameExists() {
        final var manager = PhpInterpretersManagerImpl.getInstance(getProject());
        final var local = new PhpInterpreter();
        local.setName("acol");
        local.setIsProjectLevel(true);
        local.setHomePath("/usr/bin/php");
        final var second = new PhpInterpreter();
        second.setName("acol (DDEV)");
        second.setHomePath("/opt/php");
        manager.setInterpreters(new ArrayList<>(List.of(local, second)));
        final var configuration = PhpProjectConfigurationFacade.getInstance(getProject()).getProjectConfiguration();
        configuration.setInterpreterName("acol");
        final var provider = new PhpInterpreterProviderImpl(getProject());
        final var config = new DdevInterpreterConfig("acol", "php8.3");
        provider.registerInterpreter(config);
        final var index = ManagedConfigurationIndex.getInstance(getProject()).get(DdevInterpreterConfig.class);
        Assertions.assertEquals(index.id(), manager.findInterpreter(configuration.getInterpreterName()).getId());
        Assertions.assertEquals("acol (DDEV) 2", configuration.getInterpreterName());
        final var composer = (ComposerRemoteInterpreterExecution) ComposerDataService.getInstance(getProject()).getComposerExecution();
        Assertions.assertEquals(index.id(), manager.findInterpreter(composer.getInterpreterName()).getId());
        final var managed = manager.findInterpreterById(index.id());
        final var data = (PhpRemoteSdkAdditionalData) managed.getPhpSdkAdditionalData();
        Assertions.assertEquals(new DdevCredentialsHolder("acol"), data.connectionCredentials().getCredentials());
        provider.registerInterpreter(config);
        configuration.setInterpreterName("acol");
        provider.registerInterpreter(new DdevInterpreterConfig("acol", "php8.4"));
        Assertions.assertEquals(local.getId(), manager.findInterpreter(configuration.getInterpreterName()).getId());
        Assertions.assertEquals("acol (DDEV) 2", manager.findInterpreterById(index.id()).getName());
    }

    @Test
    void leavesAConfiguredLocalInterpreterNamedDdevAlone() {
        final var manager = PhpInterpretersManagerImpl.getInstance(getProject());
        final var local = new PhpInterpreter();
        local.setName("DDEV");
        local.setIsProjectLevel(true);
        local.setHomePath("/usr/bin/php");
        manager.setInterpreters(new ArrayList<>(List.of(local)));
        new PhpInterpreterProviderImpl(getProject()).registerInterpreter(new DdevInterpreterConfig("DDEV", "php8.3"));
        Assertions.assertEquals(2, manager.getInterpreters().size());
        Assertions.assertEquals("/usr/bin/php", manager.findInterpreter("DDEV").getHomePath());
        final var configured = PhpProjectConfigurationFacade.getInstance(getProject()).getProjectConfiguration();
        Assertions.assertEquals("DDEV (DDEV)", configured.getInterpreterName());
    }

    @Test
    void repairsAlreadyRegisteredDuplicateWithoutChangingTheDdevProject() {
        final var manager = PhpInterpretersManagerImpl.getInstance(getProject());
        final var provider = new PhpInterpreterProviderImpl(getProject());
        final var config = new DdevInterpreterConfig("acol", "php8.3");
        provider.registerInterpreter(config);
        final var managed = manager.findInterpreter("acol");
        final var local = new PhpInterpreter();
        local.setName("acol");
        local.setHomePath("/usr/bin/php");
        local.setIsProjectLevel(true);
        manager.setInterpreters(new ArrayList<>(List.of(local, managed)));
        // Previous releases assigned the name *after* registration, bypassing IDE disambiguation.
        managed.setName("acol");
        final var selection = PhpProjectConfigurationFacade.getInstance(getProject()).getProjectConfiguration();
        selection.setInterpreterName("acol");
        ComposerDataService.getInstance(getProject()).setComposerExecution(
                new ComposerRemoteInterpreterExecution("acol", "/tools/composer"));
        provider.registerInterpreter(config);
        final var configured = PhpProjectConfigurationFacade.getInstance(getProject()).getProjectConfiguration();
        Assertions.assertEquals(managed.getId(), manager.findInterpreter(configured.getInterpreterName()).getId());
        final var composer = (ComposerRemoteInterpreterExecution) ComposerDataService.getInstance(getProject()).getComposerExecution();
        Assertions.assertEquals(managed.getId(), manager.findInterpreter(composer.getInterpreterName()).getId());
        Assertions.assertEquals("/tools/composer", composer.getComposerPath());
    }

    @Test
    void repairsAlreadyRegisteredDuplicateWhenConfigurationChanges() {
        final var manager = PhpInterpretersManagerImpl.getInstance(getProject());
        final var provider = new PhpInterpreterProviderImpl(getProject());
        provider.registerInterpreter(new DdevInterpreterConfig("acol", "php8.3"));
        final var managed = manager.findInterpreter("acol");
        final var local = new PhpInterpreter();
        local.setName("acol");
        local.setHomePath("/usr/bin/php");
        local.setIsProjectLevel(true);
        manager.setInterpreters(new ArrayList<>(List.of(local, managed)));
        managed.setName("acol");
        final var selection = PhpProjectConfigurationFacade.getInstance(getProject()).getProjectConfiguration();
        selection.setInterpreterName("acol");
        ComposerDataService.getInstance(getProject()).setComposerExecution(
                new ComposerRemoteInterpreterExecution("acol", "/tools/composer"));

        provider.registerInterpreter(new DdevInterpreterConfig("acol", "php8.4"));

        Assertions.assertEquals("acol (DDEV)", managed.getName());
        Assertions.assertEquals("/usr/bin/php", local.getHomePath());
        Assertions.assertEquals("acol (DDEV)", selection.getInterpreterName());
        Assertions.assertEquals(managed.getId(), manager.findInterpreter(selection.getInterpreterName()).getId());
        final var composer = (ComposerRemoteInterpreterExecution) ComposerDataService.getInstance(getProject()).getComposerExecution();
        Assertions.assertEquals("acol (DDEV)", composer.getInterpreterName());
        Assertions.assertEquals("/tools/composer", composer.getComposerPath());

        // Subsequent manual selection of the local interpreter is preserved on further config updates.
        selection.setInterpreterName("acol");
        provider.registerInterpreter(new DdevInterpreterConfig("acol", "php8.5"));
        Assertions.assertEquals("acol", selection.getInterpreterName());
        Assertions.assertEquals(local.getId(), manager.findInterpreter(selection.getInterpreterName()).getId());
    }

    @Test
    void repairsDuplicateNameWhenUpgradingIndexedLegacyDockerComposeInterpreter() {
        final var manager = PhpInterpretersManagerImpl.getInstance(getProject());
        final var local = new PhpInterpreter();
        local.setName("acol");
        local.setHomePath("/usr/bin/php");
        local.setIsProjectLevel(true);
        final String composePath = getProject().getBasePath() + "/.ddev/.ddev-docker-compose-full.yaml";
        final PhpInterpreter legacyCompose = deserializeDockerComposeInterpreter(
                "legacy-dup-id", "placeholder", composePath, "web", true, false);
        manager.setInterpreters(new ArrayList<>(List.of(local, legacyCompose)));
        legacyCompose.setName("acol");
        ManagedConfigurationIndex.getInstance(getProject()).set(
                legacyCompose.getId(), DdevInterpreterConfig.class, 12345);

        final var selection = PhpProjectConfigurationFacade.getInstance(getProject()).getProjectConfiguration();
        selection.setInterpreterName("acol");
        ComposerDataService.getInstance(getProject()).setComposerExecution(
                new ComposerRemoteInterpreterExecution("acol", "/tools/composer"));

        new PhpInterpreterProviderImpl(getProject()).registerInterpreter(new DdevInterpreterConfig("acol", "php8.3"));

        Assertions.assertEquals(2, manager.getInterpreters().size());
        Assertions.assertEquals("/usr/bin/php", local.getHomePath());
        final PhpInterpreter upgraded = manager.findInterpreterById("legacy-dup-id");
        Assertions.assertEquals("acol (DDEV)", upgraded.getName());
        final var data = (PhpRemoteSdkAdditionalData) upgraded.getPhpSdkAdditionalData();
        Assertions.assertSame(DdevCredentialsType.getInstance(), data.getRemoteConnectionType());
        Assertions.assertEquals(new DdevCredentialsHolder("acol"), data.connectionCredentials().getCredentials());
        Assertions.assertEquals("acol (DDEV)", selection.getInterpreterName());
        final var composer = (ComposerRemoteInterpreterExecution) ComposerDataService.getInstance(getProject()).getComposerExecution();
        Assertions.assertEquals("acol (DDEV)", composer.getInterpreterName());
        Assertions.assertEquals("/tools/composer", composer.getComposerPath());
    }

    @Test
    void preservesShadowedSelectionWhenRepairingIndexedEmptyPlaceholder() {
        final var manager = PhpInterpretersManagerImpl.getInstance(getProject());
        final var local = new PhpInterpreter();
        local.setName("acol");
        local.setHomePath("/usr/bin/php");
        local.setIsProjectLevel(true);
        final var placeholder = new PhpInterpreter();
        placeholder.setId("indexed-placeholder-id");
        placeholder.setName("temp");
        placeholder.setIsProjectLevel(true);
        manager.setInterpreters(new ArrayList<>(List.of(local, placeholder)));
        placeholder.setName("acol");
        ManagedConfigurationIndex.getInstance(getProject()).set(
                placeholder.getId(), DdevInterpreterConfig.class, 12345);

        final var selection = PhpProjectConfigurationFacade.getInstance(getProject()).getProjectConfiguration();
        selection.setInterpreterName("acol");
        ComposerDataService.getInstance(getProject()).setComposerExecution(
                new ComposerRemoteInterpreterExecution("acol", "/tools/composer"));

        new PhpInterpreterProviderImpl(getProject()).registerInterpreter(new DdevInterpreterConfig("acol", "php8.3"));

        Assertions.assertEquals("acol (DDEV)", manager.findInterpreterById("indexed-placeholder-id").getName());
        Assertions.assertEquals("acol", selection.getInterpreterName());
        Assertions.assertEquals(local.getId(), manager.findInterpreter(selection.getInterpreterName()).getId());
        final var composer = (ComposerRemoteInterpreterExecution) ComposerDataService.getInstance(getProject()).getComposerExecution();
        Assertions.assertEquals("acol", composer.getInterpreterName());
        Assertions.assertEquals("/tools/composer", composer.getComposerPath());
    }

    @Test
    void keepsAnExplicitLocalReplacementEvenWhenItReusesTheManagedId() {
        final var manager = PhpInterpretersManagerImpl.getInstance(getProject());
        final var provider = new PhpInterpreterProviderImpl(getProject());
        final var config = new DdevInterpreterConfig("site", "php8.3");
        provider.registerInterpreter(config);
        final var local = new PhpInterpreter();
        local.setId(manager.findInterpreter("site").getId());
        local.setName("local");
        local.setIsProjectLevel(true);
        local.setHomePath("/opt/php");
        manager.setInterpreters(new ArrayList<>(List.of(local)));
        final var selection = PhpProjectConfigurationFacade.getInstance(getProject()).getProjectConfiguration();
        selection.setInterpreterName("local");
        provider.registerInterpreter(config);
        Assertions.assertEquals("/opt/php", local.getHomePath());
        Assertions.assertEquals("local", selection.getInterpreterName());
        Assertions.assertNotEquals(local.getId(), manager.findInterpreter("site").getId());
        provider.registerInterpreter(config);
        Assertions.assertEquals(2, manager.getInterpreters().size());
    }

    @Test
    void migratesIndexedLegacyDockerComposeInterpreterInPlace() {
        final var manager = PhpInterpretersManagerImpl.getInstance(getProject());
        final String composePath = getProject().getBasePath() + "/.ddev/.ddev-docker-compose-full.yaml";
        final PhpInterpreter legacyCompose = deserializeDockerComposeInterpreter(
                "legacy-12x-id", "acol", composePath, "web", true, false);
        manager.setInterpreters(new ArrayList<>(List.of(legacyCompose)));
        ManagedConfigurationIndex.getInstance(getProject()).set(
                legacyCompose.getId(), DdevInterpreterConfig.class, 12345);
        PhpProjectConfigurationFacade.getInstance(getProject()).getProjectConfiguration().setInterpreterName("acol");
        ComposerDataService.getInstance(getProject()).setComposerExecution(
                new UnknownComposerExecution(new Element("ddev")));

        new PhpInterpreterProviderImpl(getProject()).registerInterpreter(new DdevInterpreterConfig("acol", "php8.3"));

        Assertions.assertEquals(1, manager.getInterpreters().size());
        final PhpInterpreter migrated = manager.getInterpreters().get(0);
        Assertions.assertEquals("legacy-12x-id", migrated.getId());
        Assertions.assertEquals("acol", migrated.getName());
        final var data = (PhpRemoteSdkAdditionalData) migrated.getPhpSdkAdditionalData();
        Assertions.assertSame(DdevCredentialsType.getInstance(), data.getRemoteConnectionType());
        Assertions.assertEquals(new DdevCredentialsHolder("acol"), data.connectionCredentials().getCredentials());
        Assertions.assertEquals("acol", PhpProjectConfigurationFacade.getInstance(getProject()).getProjectConfiguration().getInterpreterName());
        final var composer = (ComposerRemoteInterpreterExecution) ComposerDataService.getInstance(getProject()).getComposerExecution();
        Assertions.assertEquals("acol", composer.getInterpreterName());
    }

    @Test
    void migratesUnindexedLegacyDdevDockerComposeInterpreterAndPreservesOverrides() {
        final var manager = PhpInterpretersManagerImpl.getInstance(getProject());
        final String composePath = getProject().getBasePath() + "/.ddev/.ddev-docker-compose-full.yaml";
        final PhpInterpreter legacyCompose = deserializeDockerComposeInterpreter(
                "legacy-11x-id", "DDEV", composePath, "web", true, false);
        manager.setInterpreters(new ArrayList<>(List.of(legacyCompose)));
        PhpProjectConfigurationFacade.getInstance(getProject()).getProjectConfiguration().setInterpreterName("Local PHP 8.3");
        final ExecutableComposerExecution customComposer = new ExecutableComposerExecution("/opt/custom/composer");
        ComposerDataService.getInstance(getProject()).setComposerExecution(customComposer);

        new PhpInterpreterProviderImpl(getProject()).registerInterpreter(new DdevInterpreterConfig("acol", "php8.3"));

        Assertions.assertEquals(1, manager.getInterpreters().size());
        final PhpInterpreter migrated = manager.getInterpreters().get(0);
        Assertions.assertEquals("legacy-11x-id", migrated.getId());
        Assertions.assertEquals("acol", migrated.getName());
        Assertions.assertSame(
                DdevCredentialsType.getInstance(),
                ((PhpRemoteSdkAdditionalData) migrated.getPhpSdkAdditionalData()).getRemoteConnectionType()
        );
        Assertions.assertEquals("Local PHP 8.3", PhpProjectConfigurationFacade.getInstance(getProject()).getProjectConfiguration().getInterpreterName());
        Assertions.assertSame(customComposer, ComposerDataService.getInstance(getProject()).getComposerExecution());
    }

    @Test
    void migratesUnindexedLegacyDdevDockerComposeViaSymlinkedProjectPath() throws IOException {
        final Path baseDir = Path.of(getProject().getBasePath());
        Files.createDirectories(baseDir);
        final Path tempDir = Files.createTempDirectory("ddev-symlink-test");
        final Path symlink = tempDir.resolve("project-link");
        try {
            try {
                Files.createSymbolicLink(symlink, baseDir);
            } catch (UnsupportedOperationException | IOException e) {
                Assumptions.assumeTrue(false, "Symbolic links not supported in this environment: " + e.getMessage());
            }

            final var manager = PhpInterpretersManagerImpl.getInstance(getProject());
            final String symlinkComposePath = symlink.resolve(".ddev/.ddev-docker-compose-full.yaml").toString();

            // 1. Matches via Files.isSameFile on the project root even before the compose file exists.
            final PhpInterpreter rootMatch = deserializeDockerComposeInterpreter(
                    "symlink-root-id", "DDEV", symlinkComposePath, "web", true, false);
            manager.setInterpreters(new ArrayList<>(List.of(rootMatch)));
            PhpProjectConfigurationFacade.getInstance(getProject()).getProjectConfiguration().setInterpreterName("Local PHP 8.3");
            final ExecutableComposerExecution customComposer = new ExecutableComposerExecution("/opt/custom/composer");
            ComposerDataService.getInstance(getProject()).setComposerExecution(customComposer);

            new PhpInterpreterProviderImpl(getProject()).registerInterpreter(new DdevInterpreterConfig("acol", "php8.3"));

            Assertions.assertEquals(1, manager.getInterpreters().size());
            Assertions.assertEquals("symlink-root-id", manager.getInterpreters().get(0).getId());
            Assertions.assertEquals("Local PHP 8.3", PhpProjectConfigurationFacade.getInstance(getProject()).getProjectConfiguration().getInterpreterName());
            Assertions.assertSame(customComposer, ComposerDataService.getInstance(getProject()).getComposerExecution());

            // 2. Also matches via Files.isSameFile on the compose file itself when it exists on disk.
            final Path ddevDir = baseDir.resolve(".ddev");
            final Path composeFile = ddevDir.resolve(".ddev-docker-compose-full.yaml");
            Files.createDirectories(ddevDir);
            Files.writeString(composeFile, "services: {}\n");
            try {
                this.restoreQualityToolSettings();
                ManagedConfigurationIndex.getInstance(getProject()).remove(DdevInterpreterConfig.class);
                final PhpInterpreter fileMatch = deserializeDockerComposeInterpreter(
                        "symlink-file-id", "DDEV", symlinkComposePath, "web", true, false);
                manager.setInterpreters(new ArrayList<>(List.of(fileMatch)));

                new PhpInterpreterProviderImpl(getProject()).registerInterpreter(new DdevInterpreterConfig("acol", "php8.3"));

                Assertions.assertEquals(1, manager.getInterpreters().size());
                Assertions.assertEquals("symlink-file-id", manager.getInterpreters().get(0).getId());
                Assertions.assertEquals("Local PHP 8.3", PhpProjectConfigurationFacade.getInstance(getProject()).getProjectConfiguration().getInterpreterName());
                Assertions.assertSame(customComposer, ComposerDataService.getInstance(getProject()).getComposerExecution());
            } finally {
                Files.deleteIfExists(composeFile);
                Files.deleteIfExists(ddevDir);
            }
        } finally {
            Files.deleteIfExists(symlink);
            Files.deleteIfExists(tempDir);
        }
    }

    @Test
    void migratesLegacyDockerComposeWithSingleFileAttributeAndWindowsSeparators() {
        final var manager = PhpInterpretersManagerImpl.getInstance(getProject());
        final String windowsComposePath = "C:\\Users\\dev\\site\\.ddev\\.ddev-docker-compose-full.yaml";
        final PhpInterpreter legacyCompose = deserializeDockerComposeInterpreter(
                "win-legacy-id", "site", windowsComposePath, "web", true, true);
        manager.setInterpreters(new ArrayList<>(List.of(legacyCompose)));
        ManagedConfigurationIndex.getInstance(getProject()).set(
                legacyCompose.getId(), DdevInterpreterConfig.class, 999);

        new PhpInterpreterProviderImpl(getProject()).registerInterpreter(new DdevInterpreterConfig("site", "php8.3"));

        Assertions.assertEquals(1, manager.getInterpreters().size());
        final PhpInterpreter migrated = manager.getInterpreters().get(0);
        Assertions.assertEquals("win-legacy-id", migrated.getId());
        Assertions.assertSame(
                DdevCredentialsType.getInstance(),
                ((PhpRemoteSdkAdditionalData) migrated.getPhpSdkAdditionalData()).getRemoteConnectionType()
        );
    }

    @Test
    void ignoresUnrelatedOrNonWebDockerComposeInterpreters() {
        final var manager = PhpInterpretersManagerImpl.getInstance(getProject());
        final String projectCompose = getProject().getBasePath() + "/.ddev/.ddev-docker-compose-full.yaml";
        final PhpInterpreter unrelatedProject = deserializeDockerComposeInterpreter(
                "unrelated-id", "other-site", "/unrelated-project/.ddev/.ddev-docker-compose-full.yaml", "web", true, false);
        final PhpInterpreter differentService = deserializeDockerComposeInterpreter(
                "db-service-id", "ddev-db", projectCompose, "db", true, false);
        final PhpInterpreter differentFilename = deserializeDockerComposeInterpreter(
                "custom-compose-id", "custom-compose", getProject().getBasePath() + "/docker-compose.yml", "web", true, false);
        final PhpInterpreter globalCompose = deserializeDockerComposeInterpreter(
                "global-compose-id", "global-ddev", projectCompose, "web", false, false);
        final PhpInterpreter multiFileCompose = deserializeMultiFileDockerComposeInterpreter(
                "multi-compose-id", "multi-ddev", List.of(projectCompose, getProject().getBasePath() + "/docker-compose.override.yml"));
        final PhpInterpreter staleSingleAttrMultiFile = createUnknownDockerComposeInterpreter(
                "stale-single-multi-id", "stale-single-multi",
                List.of(projectCompose, getProject().getBasePath() + "/docker-compose.override.yml"), projectCompose);
        final PhpInterpreter unmatchedRelativeCompose = deserializeDockerComposeInterpreter(
                "relative-path-id", "relative-compose", relativeComposePathToProject(), "web", true, false);
        final PhpInterpreter invalidPathCompose = deserializeDockerComposeInterpreter(
                "invalid-path-id", "invalid-compose", "file:///bad:path/.ddev/.ddev-docker-compose-full.yaml", "web", true, false);
        final PhpInterpreter otherDdevProject = new PhpInterpreter();
        otherDdevProject.setId("other-ddev-id");
        otherDdevProject.setName("other-ddev");
        otherDdevProject.setIsProjectLevel(true);
        final PhpRemoteSdkAdditionalData otherDdevData = new PhpRemoteSdkAdditionalData("php8.3");
        otherDdevData.setInterpreterId(otherDdevProject.getId());
        otherDdevData.setCredentials(DdevCredentialsType.getInstance().getCredentialsKey(), new DdevCredentialsHolder("other-site"));
        otherDdevProject.setPhpSdkAdditionalData(otherDdevData);
        otherDdevProject.setHomePath(otherDdevData.getSdkId());
        manager.setInterpreters(new ArrayList<>(List.of(
                unrelatedProject, differentService, differentFilename, globalCompose, multiFileCompose,
                staleSingleAttrMultiFile, unmatchedRelativeCompose, invalidPathCompose, otherDdevProject)));

        new PhpInterpreterProviderImpl(getProject()).registerInterpreter(new DdevInterpreterConfig("acol", "php8.3"));

        Assertions.assertEquals(10, manager.getInterpreters().size());
        final var index = ManagedConfigurationIndex.getInstance(getProject()).get(DdevInterpreterConfig.class);
        Assertions.assertNotNull(index);
        Assertions.assertNotEquals("unrelated-id", index.id());
        Assertions.assertNotEquals("db-service-id", index.id());
        Assertions.assertNotEquals("custom-compose-id", index.id());
        Assertions.assertNotEquals("global-compose-id", index.id());
        Assertions.assertNotEquals("multi-compose-id", index.id());
        Assertions.assertNotEquals("stale-single-multi-id", index.id());
        Assertions.assertNotEquals("relative-path-id", index.id());
        Assertions.assertNotEquals("invalid-path-id", index.id());
        Assertions.assertNotEquals("other-ddev-id", index.id());
        Assertions.assertFalse(
                ((PhpRemoteSdkAdditionalData) manager.findInterpreterById("unrelated-id").getPhpSdkAdditionalData())
                        .getRemoteConnectionType() instanceof DdevCredentialsType
        );
        Assertions.assertFalse(
                ((PhpRemoteSdkAdditionalData) manager.findInterpreterById("db-service-id").getPhpSdkAdditionalData())
                        .getRemoteConnectionType() instanceof DdevCredentialsType
        );
        Assertions.assertFalse(
                ((PhpRemoteSdkAdditionalData) manager.findInterpreterById("custom-compose-id").getPhpSdkAdditionalData())
                        .getRemoteConnectionType() instanceof DdevCredentialsType
        );
        Assertions.assertFalse(
                ((PhpRemoteSdkAdditionalData) manager.findInterpreterById("global-compose-id").getPhpSdkAdditionalData())
                        .getRemoteConnectionType() instanceof DdevCredentialsType
        );
        Assertions.assertFalse(
                ((PhpRemoteSdkAdditionalData) manager.findInterpreterById("multi-compose-id").getPhpSdkAdditionalData())
                        .getRemoteConnectionType() instanceof DdevCredentialsType
        );
    }

    @Test
    void migratesDockerDisabledUnknownCredentialsComposeInterpreterWithMacroPath() {
        final var manager = PhpInterpretersManagerImpl.getInstance(getProject());
        final Element remoteDataXml = new Element("remote_data")
                .setAttribute("DOCKER_COMPOSE_SERVICE_NAME", "web")
                .setAttribute("DOCKER_COMPOSE_FILE_PATH", "$PROJECT_DIR$/.ddev/.ddev-docker-compose-full.yaml");
        final UnknownCredentialsHolder unknownHolder = new UnknownCredentialsHolder();
        unknownHolder.setSdkId("docker-compose://DATA");
        unknownHolder.load(remoteDataXml);

        final PhpInterpreter unknownCompose = new PhpInterpreter();
        unknownCompose.setId("docker-disabled-id");
        unknownCompose.setName("DDEV");
        unknownCompose.setIsProjectLevel(true);
        final PhpRemoteSdkAdditionalData sdkData = new PhpRemoteSdkAdditionalData("php8.3");
        sdkData.setInterpreterId(unknownCompose.getId());
        sdkData.setCredentials(CredentialsType.UNKNOWN_CREDENTIALS, unknownHolder);
        unknownCompose.setPhpSdkAdditionalData(sdkData);
        unknownCompose.setHomePath("docker-compose://");
        manager.setInterpreters(new ArrayList<>(List.of(unknownCompose)));

        new PhpInterpreterProviderImpl(getProject()).registerInterpreter(new DdevInterpreterConfig("acol", "php8.3"));

        Assertions.assertEquals(1, manager.getInterpreters().size());
        final PhpInterpreter migrated = manager.getInterpreters().get(0);
        Assertions.assertEquals("docker-disabled-id", migrated.getId());
        Assertions.assertEquals("acol", migrated.getName());
        Assertions.assertSame(
                DdevCredentialsType.getInstance(),
                ((PhpRemoteSdkAdditionalData) migrated.getPhpSdkAdditionalData()).getRemoteConnectionType()
        );
    }

    @Test
    void doesNotArbitrarilyAdoptWhenMultipleLegacyDockerComposeCandidatesMatch() {
        final var manager = PhpInterpretersManagerImpl.getInstance(getProject());
        final String composePath = getProject().getBasePath() + "/.ddev/.ddev-docker-compose-full.yaml";
        final PhpInterpreter first = deserializeDockerComposeInterpreter(
                "compose-1", "DDEV 1", composePath, "web", true, false);
        final PhpInterpreter second = deserializeDockerComposeInterpreter(
                "compose-2", "DDEV 2", composePath, "web", true, false);
        final var local = new PhpInterpreter();
        local.setName("Local PHP 8.3");
        local.setHomePath("/usr/bin/php");
        local.setIsProjectLevel(true);
        manager.setInterpreters(new ArrayList<>(List.of(first, second, local)));
        PhpProjectConfigurationFacade.getInstance(getProject()).getProjectConfiguration().setInterpreterName("Local PHP 8.3");

        new PhpInterpreterProviderImpl(getProject()).registerInterpreter(new DdevInterpreterConfig("acol", "php8.3"));

        Assertions.assertEquals(4, manager.getInterpreters().size());
        final var index = ManagedConfigurationIndex.getInstance(getProject()).get(DdevInterpreterConfig.class);
        Assertions.assertNotNull(index);
        Assertions.assertNotEquals("compose-1", index.id());
        Assertions.assertNotEquals("compose-2", index.id());
        Assertions.assertEquals("Local PHP 8.3", PhpProjectConfigurationFacade.getInstance(getProject()).getProjectConfiguration().getInterpreterName());
    }

    @Test
    void repairsBlankManagedInterpreterNameOnUpToDateFastPath() {
        final var manager = PhpInterpretersManagerImpl.getInstance(getProject());
        final var provider = new PhpInterpreterProviderImpl(getProject());
        final var config = new DdevInterpreterConfig("acol", "php8.3");
        provider.registerInterpreter(config);

        final PhpInterpreter managed = manager.findInterpreter("acol");
        managed.setName("   ");
        provider.registerInterpreter(config);

        Assertions.assertEquals("acol", managed.getName());
    }

    @Test
    void adoptsExistingNativeDdevInterpreterWhenIndexIsMissing() {
        final var manager = PhpInterpretersManagerImpl.getInstance(getProject());
        final var provider = new PhpInterpreterProviderImpl(getProject());
        final var config = new DdevInterpreterConfig("acol", "php8.3");
        provider.registerInterpreter(config);

        final Element serialized = PhpInterpretersSerializer.serialize(manager.getInterpreters());
        final List<PhpInterpreter> reloaded = PhpInterpretersSerializer.deserialize(getProject(), serialized);
        reloaded.forEach(interpreter -> interpreter.setIsProjectLevel(true));
        final String originalId = reloaded.get(0).getId();

        this.restoreQualityToolSettings();
        manager.setInterpreters(reloaded);
        ManagedConfigurationIndex.getInstance(getProject()).remove(DdevInterpreterConfig.class);
        PhpProjectConfigurationFacade.getInstance(getProject()).getProjectConfiguration().setInterpreterName("Local PHP 8.3");
        final ExecutableComposerExecution customComposer = new ExecutableComposerExecution("/opt/custom/composer");
        ComposerDataService.getInstance(getProject()).setComposerExecution(customComposer);

        provider.registerInterpreter(config);

        Assertions.assertEquals(1, manager.getInterpreters().size());
        Assertions.assertEquals(originalId, manager.getInterpreters().get(0).getId());
        Assertions.assertEquals("acol", manager.getInterpreters().get(0).getName());
        Assertions.assertEquals(originalId, ManagedConfigurationIndex.getInstance(getProject()).get(DdevInterpreterConfig.class).id());
        Assertions.assertEquals("Local PHP 8.3", PhpProjectConfigurationFacade.getInstance(getProject()).getProjectConfiguration().getInterpreterName());
        Assertions.assertSame(customComposer, ComposerDataService.getInstance(getProject()).getComposerExecution());
    }

    @Test
    void doesNotArbitrarilyAdoptWhenMultipleNativeDdevCandidatesMatch() {
        final var manager = PhpInterpretersManagerImpl.getInstance(getProject());
        final var provider = new PhpInterpreterProviderImpl(getProject());
        final var config = new DdevInterpreterConfig("acol", "php8.3");
        provider.registerInterpreter(config);

        final PhpInterpreter first = manager.getInterpreters().get(0);
        final PhpInterpreter second = first.clone();
        second.setId(PhpInterpreter.getNextId());
        second.setName("acol-copy");
        second.setIsProjectLevel(true);
        final var local = new PhpInterpreter();
        local.setName("Local PHP 8.3");
        local.setHomePath("/usr/bin/php");
        local.setIsProjectLevel(true);
        manager.setInterpreters(new ArrayList<>(List.of(first, second, local)));

        ManagedConfigurationIndex.getInstance(getProject()).remove(DdevInterpreterConfig.class);
        PhpProjectConfigurationFacade.getInstance(getProject()).getProjectConfiguration().setInterpreterName("Local PHP 8.3");
        final ExecutableComposerExecution customComposer = new ExecutableComposerExecution("/opt/custom/composer");
        ComposerDataService.getInstance(getProject()).setComposerExecution(customComposer);

        provider.registerInterpreter(new DdevInterpreterConfig("acol", "php8.4"));

        Assertions.assertEquals(4, manager.getInterpreters().size());
        final var index = ManagedConfigurationIndex.getInstance(getProject()).get(DdevInterpreterConfig.class);
        Assertions.assertNotNull(index);
        Assertions.assertNotEquals(first.getId(), index.id());
        Assertions.assertNotEquals(second.getId(), index.id());
        Assertions.assertNotEquals(local.getId(), index.id());
        Assertions.assertEquals("Local PHP 8.3", PhpProjectConfigurationFacade.getInstance(getProject()).getProjectConfiguration().getInterpreterName());
        Assertions.assertSame(customComposer, ComposerDataService.getInstance(getProject()).getComposerExecution());
    }

    @Test
    void adoptsProjectLevelLegacyDdevWhenGlobalDdevInterpreterExists() {
        final var manager = PhpInterpretersManagerImpl.getInstance(getProject());
        final var globalDdev = new PhpInterpreter();
        globalDdev.setName("DDEV");
        globalDdev.setIsProjectLevel(false);
        globalDdev.setHomePath("/usr/bin/php");
        final String composePath = getProject().getBasePath() + "/.ddev/.ddev-docker-compose-full.yaml";
        final PhpInterpreter projectLegacyCompose = deserializeDockerComposeInterpreter(
                "project-legacy-compose-id", "DDEV", composePath, "web", true, false);
        manager.setInterpreters(new ArrayList<>(List.of(globalDdev, projectLegacyCompose)));
        // PhpStorm renames the colliding project-level interpreter to "DDEV (project level)" on collision.
        Assertions.assertNotEquals("DDEV", projectLegacyCompose.getName());

        new PhpInterpreterProviderImpl(getProject()).registerInterpreter(new DdevInterpreterConfig("acol", "php8.3"));

        Assertions.assertEquals(2, manager.getInterpreters().size());
        Assertions.assertEquals("/usr/bin/php", manager.findInterpreterById(globalDdev.getId()).getHomePath());
        final PhpInterpreter upgraded = manager.findInterpreterById(projectLegacyCompose.getId());
        Assertions.assertEquals("acol", upgraded.getName());
        Assertions.assertSame(
                DdevCredentialsType.getInstance(),
                ((PhpRemoteSdkAdditionalData) upgraded.getPhpSdkAdditionalData()).getRemoteConnectionType()
        );
    }

    @Test
    void adoptsDisambiguatedProjectLevelLegacyDdevPlaceholderWhenGlobalDdevExists() {
        final var manager = PhpInterpretersManagerImpl.getInstance(getProject());
        final var globalDdev = new PhpInterpreter();
        globalDdev.setName("DDEV");
        globalDdev.setIsProjectLevel(false);
        globalDdev.setHomePath("/usr/bin/php");
        final var projectPlaceholder = new PhpInterpreter();
        projectPlaceholder.setName("DDEV");
        projectPlaceholder.setIsProjectLevel(true);
        manager.setInterpreters(new ArrayList<>(List.of(globalDdev, projectPlaceholder)));
        // PhpStorm renames the colliding project-level placeholder to "DDEV (project level)".
        Assertions.assertEquals("DDEV (project level)", projectPlaceholder.getName());

        PhpProjectConfigurationFacade.getInstance(getProject()).getProjectConfiguration().setInterpreterName("Local PHP 8.3");
        final ExecutableComposerExecution customComposer = new ExecutableComposerExecution("/opt/custom/composer");
        ComposerDataService.getInstance(getProject()).setComposerExecution(customComposer);

        new PhpInterpreterProviderImpl(getProject()).registerInterpreter(new DdevInterpreterConfig("acol", "php8.3"));

        Assertions.assertEquals(2, manager.getInterpreters().size());
        Assertions.assertEquals("/usr/bin/php", manager.findInterpreterById(globalDdev.getId()).getHomePath());
        final PhpInterpreter upgraded = manager.findInterpreterById(projectPlaceholder.getId());
        Assertions.assertEquals("acol", upgraded.getName());
        Assertions.assertSame(
                DdevCredentialsType.getInstance(),
                ((PhpRemoteSdkAdditionalData) upgraded.getPhpSdkAdditionalData()).getRemoteConnectionType()
        );
        Assertions.assertEquals("Local PHP 8.3", PhpProjectConfigurationFacade.getInstance(getProject()).getProjectConfiguration().getInterpreterName());
        Assertions.assertSame(customComposer, ComposerDataService.getInstance(getProject()).getComposerExecution());
    }

    @Test
    void adoptsNumberedDisambiguatedProjectLevelLegacyDdevPlaceholder() {
        final var manager = PhpInterpretersManagerImpl.getInstance(getProject());
        final var globalDdev = new PhpInterpreter();
        globalDdev.setName("DDEV");
        globalDdev.setIsProjectLevel(false);
        globalDdev.setHomePath("/usr/bin/php");
        final var occupiedProjectLevelName = new PhpInterpreter();
        occupiedProjectLevelName.setName("DDEV (project level)");
        occupiedProjectLevelName.setIsProjectLevel(false);
        occupiedProjectLevelName.setHomePath("/opt/php");
        final var projectPlaceholder = new PhpInterpreter();
        projectPlaceholder.setName("DDEV");
        projectPlaceholder.setIsProjectLevel(true);
        manager.setInterpreters(new ArrayList<>(List.of(globalDdev, occupiedProjectLevelName, projectPlaceholder)));
        Assertions.assertEquals("DDEV (project level) (1)", projectPlaceholder.getName());

        PhpProjectConfigurationFacade.getInstance(getProject()).getProjectConfiguration().setInterpreterName("Local PHP 8.3");
        final ExecutableComposerExecution customComposer = new ExecutableComposerExecution("/opt/custom/composer");
        ComposerDataService.getInstance(getProject()).setComposerExecution(customComposer);

        new PhpInterpreterProviderImpl(getProject()).registerInterpreter(new DdevInterpreterConfig("acol", "php8.3"));

        Assertions.assertEquals(3, manager.getInterpreters().size());
        Assertions.assertEquals("/usr/bin/php", manager.findInterpreterById(globalDdev.getId()).getHomePath());
        Assertions.assertEquals("/opt/php", manager.findInterpreterById(occupiedProjectLevelName.getId()).getHomePath());
        final PhpInterpreter upgraded = manager.findInterpreterById(projectPlaceholder.getId());
        Assertions.assertEquals("acol", upgraded.getName());
        Assertions.assertSame(
                DdevCredentialsType.getInstance(),
                ((PhpRemoteSdkAdditionalData) upgraded.getPhpSdkAdditionalData()).getRemoteConnectionType()
        );
        Assertions.assertEquals("Local PHP 8.3", PhpProjectConfigurationFacade.getInstance(getProject()).getProjectConfiguration().getInterpreterName());
        Assertions.assertSame(customComposer, ComposerDataService.getInstance(getProject()).getComposerExecution());
    }

    @Test
    void adoptsProjectLevelLegacyDdevPlaceholderEvenIfGlobalDdevSharesTheName() {
        final var manager = PhpInterpretersManagerImpl.getInstance(getProject());
        final var globalDdev = new PhpInterpreter();
        globalDdev.setName("DDEV");
        globalDdev.setIsProjectLevel(false);
        globalDdev.setHomePath("/usr/bin/php");
        final var projectPlaceholder = new PhpInterpreter();
        projectPlaceholder.setName("placeholder");
        projectPlaceholder.setIsProjectLevel(true);
        manager.setInterpreters(new ArrayList<>(List.of(globalDdev, projectPlaceholder)));
        // Simulate an un-disambiguated project-level "DDEV" placeholder shadowed by the global "DDEV".
        projectPlaceholder.setName("DDEV");
        Assertions.assertEquals(globalDdev.getId(), manager.findInterpreter("DDEV").getId());
        PhpProjectConfigurationFacade.getInstance(getProject()).getProjectConfiguration().setInterpreterName("DDEV");
        ComposerDataService.getInstance(getProject()).setComposerExecution(
                new ComposerRemoteInterpreterExecution("DDEV", "/custom/composer"));

        new PhpInterpreterProviderImpl(getProject()).registerInterpreter(new DdevInterpreterConfig("acol", "php8.3"));

        Assertions.assertEquals(2, manager.getInterpreters().size());
        Assertions.assertEquals("/usr/bin/php", manager.findInterpreterById(globalDdev.getId()).getHomePath());
        final PhpInterpreter upgraded = manager.findInterpreterById(projectPlaceholder.getId());
        Assertions.assertEquals("acol", upgraded.getName());
        Assertions.assertSame(
                DdevCredentialsType.getInstance(),
                ((PhpRemoteSdkAdditionalData) upgraded.getPhpSdkAdditionalData()).getRemoteConnectionType()
        );
        Assertions.assertEquals("DDEV", PhpProjectConfigurationFacade.getInstance(getProject()).getProjectConfiguration().getInterpreterName());
        Assertions.assertEquals(globalDdev.getId(), manager.findInterpreter("DDEV").getId());
        final var composer = (ComposerRemoteInterpreterExecution) ComposerDataService.getInstance(getProject()).getComposerExecution();
        Assertions.assertEquals("DDEV", composer.getInterpreterName());
        Assertions.assertEquals("/custom/composer", composer.getComposerPath());
    }

    @Test
    void preservesExplicitNoInterpreterSelectionWhenConfigurationIsUnchanged() {
        final var provider = new PhpInterpreterProviderImpl(getProject());
        final var config = new DdevInterpreterConfig("acol", "php8.3");
        provider.registerInterpreter(config);

        PhpProjectConfigurationFacade.getInstance(getProject()).getProjectConfiguration().setInterpreterName(null);
        provider.registerInterpreter(config);

        Assertions.assertNull(PhpProjectConfigurationFacade.getInstance(getProject()).getProjectConfiguration().getInterpreterName());
    }

    @Test
    void registersFullyConfiguredInterpreterBeforeNotifyingListeners() {
        final var manager = PhpInterpretersManagerImpl.getInstance(getProject());
        final AtomicReference<String> observedName = new AtomicReference<>();
        final AtomicReference<String> observedHome = new AtomicReference<>();
        final AtomicReference<Boolean> observedRemote = new AtomicReference<>();
        final PhpInterpretersStateListener listener = project -> {
            final List<PhpInterpreter> current = manager.getInterpreters();
            if (!current.isEmpty()) {
                final PhpInterpreter added = current.get(current.size() - 1);
                observedName.set(added.getName());
                observedHome.set(added.getHomePath());
                observedRemote.set(added.isRemote());
            }
        };
        manager.addListener(getProject(), listener);
        try {
            new PhpInterpreterProviderImpl(getProject()).registerInterpreter(new DdevInterpreterConfig("acol", "php8.3"));
        } finally {
            manager.removeListener(getProject(), listener);
        }

        Assertions.assertEquals("acol", observedName.get());
        Assertions.assertNotNull(observedHome.get());
        Assertions.assertFalse(observedHome.get().isBlank());
        Assertions.assertEquals(Boolean.TRUE, observedRemote.get());
    }

    @Test
    void normalizesGeneratedDdevSuffixWithoutDoublingOnFastPathCollision() {
        final var manager = PhpInterpretersManagerImpl.getInstance(getProject());
        final var provider = new PhpInterpreterProviderImpl(getProject());
        final var config = new DdevInterpreterConfig("acol", "php8.3");
        provider.registerInterpreter(config);

        final PhpInterpreter managed = manager.findInterpreter("acol");
        final var selection = PhpProjectConfigurationFacade.getInstance(getProject()).getProjectConfiguration();
        final var localDdevSuffix = new PhpInterpreter();
        localDdevSuffix.setName("acol (DDEV)");
        localDdevSuffix.setHomePath("/usr/bin/php");
        localDdevSuffix.setIsProjectLevel(true);
        this.restoreQualityToolSettings();
        manager.setInterpreters(new ArrayList<>(List.of(localDdevSuffix, managed)));
        managed.setName("acol (DDEV)");
        selection.setInterpreterName("acol (DDEV)");

        provider.registerInterpreter(config);
        Assertions.assertEquals("acol (DDEV) 2", managed.getName());
        Assertions.assertEquals("acol (DDEV) 2", selection.getInterpreterName());

        final var localNumbered = new PhpInterpreter();
        localNumbered.setName("acol (DDEV) 2");
        localNumbered.setHomePath("/opt/php");
        localNumbered.setIsProjectLevel(true);
        this.restoreQualityToolSettings();
        manager.setInterpreters(new ArrayList<>(List.of(localDdevSuffix, localNumbered, managed)));
        managed.setName("acol (DDEV) 2");
        selection.setInterpreterName("acol (DDEV) 2");

        provider.registerInterpreter(config);
        Assertions.assertEquals("acol (DDEV) 3", managed.getName());
        Assertions.assertEquals("acol (DDEV) 3", selection.getInterpreterName());

        final var localCustom = new PhpInterpreter();
        localCustom.setName("My Custom");
        localCustom.setHomePath("/opt/php2");
        localCustom.setIsProjectLevel(true);
        this.restoreQualityToolSettings();
        manager.setInterpreters(new ArrayList<>(List.of(localCustom, managed)));
        managed.setName("My Custom");
        selection.setInterpreterName("My Custom");

        provider.registerInterpreter(config);
        Assertions.assertEquals("My Custom (DDEV)", managed.getName());
        Assertions.assertEquals("My Custom (DDEV)", selection.getInterpreterName());
    }

    @Test
    void ignoresDockerComposeInterpreterWithConflictingComposeProjectName() {
        final var manager = PhpInterpretersManagerImpl.getInstance(getProject());
        final String composePath = getProject().getBasePath() + "/.ddev/.ddev-docker-compose-full.yaml";
        final PhpInterpreter customProject = deserializeDockerComposeInterpreter(
                "custom-project-id", "Custom Compose", composePath, "web", true, false, "custom-compose");
        final PhpInterpreter otherDdevProject = deserializeDockerComposeInterpreter(
                "other-ddev-compose-id", "Other DDEV", composePath, "web", true, false, "ddev-other-site");

        final Element unknownRemoteData = new Element("remote_data")
                .setAttribute("DOCKER_COMPOSE_SERVICE_NAME", "web")
                .setAttribute("DOCKER_COMPOSE_FILE_PATH", "$PROJECT_DIR$/.ddev/.ddev-docker-compose-full.yaml");
        EnvironmentVariablesData.create(Map.of("COMPOSE_PROJECT_NAME", "custom-compose"), true)
                .writeExternal(unknownRemoteData);
        final UnknownCredentialsHolder unknownHolder = new UnknownCredentialsHolder();
        unknownHolder.setSdkId("docker-compose://DATA");
        unknownHolder.load(unknownRemoteData);
        final PhpInterpreter unknownConflicting = new PhpInterpreter();
        unknownConflicting.setId("unknown-conflict-id");
        unknownConflicting.setName("Unknown Custom Compose");
        unknownConflicting.setIsProjectLevel(true);
        final PhpRemoteSdkAdditionalData unknownSdkData = new PhpRemoteSdkAdditionalData("php8.3");
        unknownSdkData.setInterpreterId(unknownConflicting.getId());
        unknownSdkData.setCredentials(CredentialsType.UNKNOWN_CREDENTIALS, unknownHolder);
        unknownConflicting.setPhpSdkAdditionalData(unknownSdkData);
        unknownConflicting.setHomePath("docker-compose://");

        manager.setInterpreters(new ArrayList<>(List.of(customProject, otherDdevProject, unknownConflicting)));

        new PhpInterpreterProviderImpl(getProject()).registerInterpreter(new DdevInterpreterConfig("acol", "php8.3"));

        Assertions.assertEquals(4, manager.getInterpreters().size());
        final var index = ManagedConfigurationIndex.getInstance(getProject()).get(DdevInterpreterConfig.class);
        Assertions.assertNotNull(index);
        Assertions.assertNotEquals("custom-project-id", index.id());
        Assertions.assertNotEquals("other-ddev-compose-id", index.id());
        Assertions.assertNotEquals("unknown-conflict-id", index.id());
        Assertions.assertFalse(
                ((PhpRemoteSdkAdditionalData) manager.findInterpreterById("custom-project-id").getPhpSdkAdditionalData())
                        .getRemoteConnectionType() instanceof DdevCredentialsType
        );
        Assertions.assertFalse(
                ((PhpRemoteSdkAdditionalData) manager.findInterpreterById("other-ddev-compose-id").getPhpSdkAdditionalData())
                        .getRemoteConnectionType() instanceof DdevCredentialsType
        );
        Assertions.assertFalse(
                ((PhpRemoteSdkAdditionalData) manager.findInterpreterById("unknown-conflict-id").getPhpSdkAdditionalData())
                        .getRemoteConnectionType() instanceof DdevCredentialsType
        );
    }

    @Test
    void migratesUnindexedLegacyDockerComposeWithMatchingLegacyComposeProjectNames() {
        final var manager = PhpInterpretersManagerImpl.getInstance(getProject());
        final var provider = new PhpInterpreterProviderImpl(getProject());
        final String composePath = getProject().getBasePath() + "/.ddev/.ddev-docker-compose-full.yaml";

        // 1.1.x format: "ddev-" + projectName (retains dots and case)
        final PhpInterpreter legacyRaw = deserializeDockerComposeInterpreter(
                "legacy-raw-env-id", "DDEV", composePath, "web", true, false, "ddev-My.Site");
        manager.setInterpreters(new ArrayList<>(List.of(legacyRaw)));
        provider.registerInterpreter(new DdevInterpreterConfig("My.Site", "php8.3"));
        Assertions.assertEquals(1, manager.getInterpreters().size());
        Assertions.assertEquals("legacy-raw-env-id", manager.getInterpreters().get(0).getId());
        Assertions.assertSame(
                DdevCredentialsType.getInstance(),
                ((PhpRemoteSdkAdditionalData) manager.getInterpreters().get(0).getPhpSdkAdditionalData()).getRemoteConnectionType()
        );

        // 1.2.x format: "ddev-" + projectName.replace(".", "").toLowerCase()
        this.restoreQualityToolSettings();
        ManagedConfigurationIndex.getInstance(getProject()).remove(DdevInterpreterConfig.class);
        final PhpInterpreter legacyNormalized = deserializeDockerComposeInterpreter(
                "legacy-normalized-env-id", "My.Site", composePath, "web", true, false, "ddev-mysite");
        manager.setInterpreters(new ArrayList<>(List.of(legacyNormalized)));
        provider.registerInterpreter(new DdevInterpreterConfig("My.Site", "php8.3"));
        Assertions.assertEquals(1, manager.getInterpreters().size());
        Assertions.assertEquals("legacy-normalized-env-id", manager.getInterpreters().get(0).getId());
        Assertions.assertSame(
                DdevCredentialsType.getInstance(),
                ((PhpRemoteSdkAdditionalData) manager.getInterpreters().get(0).getPhpSdkAdditionalData()).getRemoteConnectionType()
        );
    }

    @Test
    void preservesIndexedDockerComposeWithNonDdevComposeProjectNameAndMigratesRenamedDdevProject() {
        final var manager = PhpInterpretersManagerImpl.getInstance(getProject());
        final var provider = new PhpInterpreterProviderImpl(getProject());
        final String composePath = getProject().getBasePath() + "/.ddev/.ddev-docker-compose-full.yaml";

        final PhpInterpreter manualCompose = deserializeDockerComposeInterpreter(
                "reused-manual-compose-id", "Manual Compose", composePath, "web", true, false, "custom-compose");
        manager.setInterpreters(new ArrayList<>(List.of(manualCompose)));
        ManagedConfigurationIndex.getInstance(getProject()).set(
                manualCompose.getId(), DdevInterpreterConfig.class, 12345);
        PhpProjectConfigurationFacade.getInstance(getProject()).getProjectConfiguration().setInterpreterName("Manual Compose");

        provider.registerInterpreter(new DdevInterpreterConfig("new-site", "php8.3"));

        Assertions.assertEquals(2, manager.getInterpreters().size());
        Assertions.assertFalse(
                ((PhpRemoteSdkAdditionalData) manager.findInterpreterById("reused-manual-compose-id").getPhpSdkAdditionalData())
                        .getRemoteConnectionType() instanceof DdevCredentialsType
        );
        Assertions.assertEquals("Manual Compose", PhpProjectConfigurationFacade.getInstance(getProject()).getProjectConfiguration().getInterpreterName());

        // Indexed legacy DDEV interpreter from a renamed project still migrates in place.
        this.restoreQualityToolSettings();
        final PhpInterpreter renamedLegacy = deserializeDockerComposeInterpreter(
                "indexed-renamed-ddev-id", "old-site", composePath, "web", true, false, "ddev-old-site");
        manager.setInterpreters(new ArrayList<>(List.of(renamedLegacy)));
        ManagedConfigurationIndex.getInstance(getProject()).set(
                renamedLegacy.getId(), DdevInterpreterConfig.class, 12345);
        PhpProjectConfigurationFacade.getInstance(getProject()).getProjectConfiguration().setInterpreterName("old-site");

        provider.registerInterpreter(new DdevInterpreterConfig("new-site", "php8.3"));

        Assertions.assertEquals(1, manager.getInterpreters().size());
        final PhpInterpreter migrated = manager.getInterpreters().get(0);
        Assertions.assertEquals("indexed-renamed-ddev-id", migrated.getId());
        Assertions.assertEquals("new-site", migrated.getName());
        Assertions.assertSame(
                DdevCredentialsType.getInstance(),
                ((PhpRemoteSdkAdditionalData) migrated.getPhpSdkAdditionalData()).getRemoteConnectionType()
        );
        Assertions.assertEquals("new-site", PhpProjectConfigurationFacade.getInstance(getProject()).getProjectConfiguration().getInterpreterName());
    }

    private PhpInterpreter deserializeDockerComposeInterpreter(
            String id,
            String name,
            String composePath,
            String serviceName,
            boolean projectLevel,
            boolean useLegacySingleAttribute
    ) {
        return deserializeDockerComposeInterpreter(
                id, name, composePath, serviceName, projectLevel, useLegacySingleAttribute, null);
    }

    private PhpInterpreter deserializeDockerComposeInterpreter(
            String id,
            String name,
            String composePath,
            String serviceName,
            boolean projectLevel,
            boolean useLegacySingleAttribute,
            String composeProjectName
    ) {
        final Element remoteData = new Element("remote_data")
                .setAttribute("INTERPRETER_PATH", "php8.3")
                .setAttribute("HELPERS_PATH", "/opt/.phpstorm_helpers")
                .setAttribute("DOCKER_ACCOUNT_NAME", "Docker")
                .setAttribute("DOCKER_COMPOSE_SERVICE_NAME", serviceName);
        if (useLegacySingleAttribute) {
            remoteData.setAttribute("DOCKER_COMPOSE_FILE_PATH", composePath);
        } else {
            remoteData.addContent(
                    new Element("dockerComposeConfigurationPaths")
                            .addContent(new Element("item").setAttribute("value", composePath))
            );
        }
        if (composeProjectName != null) {
            EnvironmentVariablesData.create(Map.of("COMPOSE_PROJECT_NAME", composeProjectName), true)
                    .writeExternal(remoteData);
        }
        final Element interpreterElement = new Element("interpreter")
                .setAttribute("id", id)
                .setAttribute("name", name)
                .setAttribute("home", "docker-compose://")
                .addContent(remoteData);
        final Element root = new Element("component")
                .addContent(new Element("interpreters").addContent(interpreterElement));
        final List<PhpInterpreter> loaded = PhpInterpretersSerializer.deserialize(getProject(), root);
        Assertions.assertEquals(1, loaded.size());
        final PhpInterpreter interpreter = loaded.get(0);
        interpreter.setIsProjectLevel(projectLevel);
        return interpreter;
    }

    private String relativeComposePathToProject() {
        try {
            final Path cwd = Path.of("").toAbsolutePath().normalize();
            final Path projectRoot = Path.of(getProject().getBasePath()).toAbsolutePath().normalize();
            final Path relative = cwd.relativize(projectRoot).resolve(".ddev/.ddev-docker-compose-full.yaml");
            if (!relative.equals(Path.of(".ddev", ".ddev-docker-compose-full.yaml"))) {
                return relative.toString();
            }
        } catch (IllegalArgumentException ignored) {
            // Different filesystem roots (e.g. Windows drives).
        }
        return "other-site/.ddev/.ddev-docker-compose-full.yaml";
    }

    private PhpInterpreter createUnknownDockerComposeInterpreter(
            String id,
            String name,
            List<String> composePaths,
            String staleLegacySinglePath
    ) {
        final Element pathsElement = new Element("dockerComposeConfigurationPaths");
        for (String path : composePaths) {
            pathsElement.addContent(new Element("item").setAttribute("value", path));
        }
        final Element remoteDataXml = new Element("remote_data")
                .setAttribute("DOCKER_COMPOSE_SERVICE_NAME", "web")
                .setAttribute("DOCKER_COMPOSE_FILE_PATH", staleLegacySinglePath)
                .addContent(pathsElement);
        final UnknownCredentialsHolder unknownHolder = new UnknownCredentialsHolder();
        unknownHolder.setSdkId("docker-compose://DATA");
        unknownHolder.load(remoteDataXml);

        final PhpInterpreter interpreter = new PhpInterpreter();
        interpreter.setId(id);
        interpreter.setName(name);
        interpreter.setIsProjectLevel(true);
        final PhpRemoteSdkAdditionalData sdkData = new PhpRemoteSdkAdditionalData("php8.3");
        sdkData.setInterpreterId(id);
        sdkData.setCredentials(CredentialsType.UNKNOWN_CREDENTIALS, unknownHolder);
        interpreter.setPhpSdkAdditionalData(sdkData);
        interpreter.setHomePath("docker-compose://");
        return interpreter;
    }

    private PhpInterpreter deserializeMultiFileDockerComposeInterpreter(String id, String name, List<String> composePaths) {
        final Element pathsElement = new Element("dockerComposeConfigurationPaths");
        for (String path : composePaths) {
            pathsElement.addContent(new Element("item").setAttribute("value", path));
        }
        final Element remoteData = new Element("remote_data")
                .setAttribute("INTERPRETER_PATH", "php8.3")
                .setAttribute("HELPERS_PATH", "/opt/.phpstorm_helpers")
                .setAttribute("DOCKER_ACCOUNT_NAME", "Docker")
                .setAttribute("DOCKER_COMPOSE_SERVICE_NAME", "web")
                .addContent(pathsElement);
        final Element interpreterElement = new Element("interpreter")
                .setAttribute("id", id)
                .setAttribute("name", name)
                .setAttribute("home", "docker-compose://")
                .addContent(remoteData);
        final Element root = new Element("component")
                .addContent(new Element("interpreters").addContent(interpreterElement));
        final List<PhpInterpreter> loaded = PhpInterpretersSerializer.deserialize(getProject(), root);
        Assertions.assertEquals(1, loaded.size());
        final PhpInterpreter interpreter = loaded.get(0);
        interpreter.setIsProjectLevel(true);
        return interpreter;
    }
}
