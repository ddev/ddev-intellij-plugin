package de.php_perfect.intellij.ddev.php;

import com.intellij.notification.Notification;
import com.intellij.notification.NotificationsManager;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.remote.RemoteMappingsManager;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.util.ArrayList;
import java.util.List;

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
            this.restoreQualityTools.forEach(Runnable::run);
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
            this.phpInfoUtil.close();
            super.tearDown();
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
}
