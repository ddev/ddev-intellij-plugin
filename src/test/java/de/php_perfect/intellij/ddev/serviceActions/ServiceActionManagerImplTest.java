package de.php_perfect.intellij.ddev.serviceActions;

import com.intellij.icons.AllIcons;
import com.intellij.openapi.actionSystem.AnAction;
import de.php_perfect.intellij.ddev.actions.OpenServiceAction;
import de.php_perfect.intellij.ddev.cmd.DatabaseInfo;
import de.php_perfect.intellij.ddev.cmd.DatabaseInfo.Type;
import de.php_perfect.intellij.ddev.cmd.Description;
import de.php_perfect.intellij.ddev.cmd.Description.Status;
import de.php_perfect.intellij.ddev.cmd.Service;
import de.php_perfect.intellij.ddev.service_actions.ServiceActionManagerImpl;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

final class ServiceActionManagerImplTest {

    @Test
    @DisplayName("should update actions from given description")
    void testUpdateActionsByDescription() {
        var serviceActionManager = new ServiceActionManagerImpl();
        serviceActionManager.updateActionsByDescription(aDescriptionWithServices(Map.of(
                "existing", new Service("existing", "https://www.existing.com", null)
        )));

        serviceActionManager.updateActionsByDescription(aDescription());

        assertThat(serviceActionManager.getServiceActions()).containsExactlyInAnyOrder(
                aMailhogAction(),
                anAction("Open test", "https://www.test.com", "Open test service in your browser")
        );
        assertThat(serviceActionManager.getServiceActions())
                .extracting(action -> action.getTemplatePresentation().getText())
                .containsExactlyInAnyOrder("Open Mailhog", "Open test");
    }

    @Test
    @DisplayName("should update actions from given description")
    void testUpdateActionsByMailpitDescription() {
        var serviceActionManager = new ServiceActionManagerImpl();
        serviceActionManager.updateActionsByDescription(aDescriptionWithServices(Map.of(
                "existing", new Service("existing", "https://www.existing.com", null)
        )));

        serviceActionManager.updateActionsByDescription(aMailpitDescription());

        assertThat(serviceActionManager.getServiceActions()).containsExactlyInAnyOrder(
                anAction("Open Mailpit", "https://www.test.com", "Open ddev-test-mailpit service in your browser"),
                anAction("Open test", "https://www.test.com", "Open test service in your browser")
        );
        assertThat(serviceActionManager.getServiceActions())
                .extracting(action -> action.getTemplatePresentation().getText())
                .containsExactlyInAnyOrder("Open Mailpit", "Open test");
    }

    @Test
    void missingDescriptionKeepsExistingActions() {
        var serviceActionManager = new ServiceActionManagerImpl();
        serviceActionManager.updateActionsByDescription(aDescriptionWithServices(Map.of(
                "existing", new Service("existing", "https://www.existing.com", null)
        )));

        serviceActionManager.updateActionsByDescription(null);

        assertThat(serviceActionManager.getServiceActions()).containsExactly(
                anAction("Open existing", "https://www.existing.com", "Open existing service in your browser")
        );
    }

    @Test
    void servicesWithoutUsableAbsoluteUrlAreSkipped() {
        var serviceActionManager = new ServiceActionManagerImpl();

        serviceActionManager.updateActionsByDescription(aDescriptionWithServices(Map.of(
                "invalid", new Service("invalid", "https://in valid.ddev.site", null),
                "relative", new Service("relative", "/relative/path", null),
                "internal", new Service("internal", null, null)
        )));

        assertThat(serviceActionManager.getServiceActions()).isEmpty();
    }

    @Test
    void httpUrlIsUsedWithoutHttpsUrl() {
        var serviceActionManager = new ServiceActionManagerImpl();

        serviceActionManager.updateActionsByDescription(aDescriptionWithServices(Map.of(
                "plain", new Service("plain", null, "http://plain.ddev.site")
        )));

        assertThat(serviceActionManager.getServiceActions()).containsExactly(
                anAction("Open plain", "http://plain.ddev.site", "Open plain service in your browser"));
    }

    private Description aDescriptionWithServices(Map<String, Service> services) {
        return Description.builder()
                .name("test")
                .status(Status.RUNNING)
                .services(services)
                .build();
    }

    private AnAction anAction(String displayText, String uri, String description) {
        return new OpenServiceAction(URI.create(uri), displayText, description, AllIcons.General.Web);
    }

    private AnAction aMailhogAction() {
        return anAction("Open Mailhog", "https://www.test.com",
                "Open Mailhog service in your browser");
    }

    private Description aDescription() {
        var dataBaseInfo = new DatabaseInfo(Type.MYSQL, "5.7", 2133, "db", "localhost",
                "root", "root", 2133);

        var httpUrl = "http://www.test.com";
        var httpsUrl = "https://www.test.com";

        return Description.builder()
                .name("test")
                .phpVersion("7.4")
                .status(Status.RUNNING)
                .mailHogHttpsUrl(httpsUrl)
                .mailHogHttpUrl(httpUrl)
                .services(Map.of("test", new Service("test", httpsUrl, httpUrl)))
                .databaseInfo(dataBaseInfo)
                .build();
    }

    private Description aMailpitDescription() {
        var dataBaseInfo = new DatabaseInfo(Type.MYSQL, "5.7", 2133, "db", "localhost",
                "root", "root", 2133);

        var httpUrl = "http://www.test.com";
        var httpsUrl = "https://www.test.com";

        return Description.builder()
                .name("test")
                .phpVersion("7.4")
                .status(Status.RUNNING)
                .mailpitHttpsUrl(httpsUrl)
                .mailpitHttpUrl(httpUrl)
                .services(Map.of("test", new Service("test", httpsUrl, httpUrl)))
                .databaseInfo(dataBaseInfo)
                .build();
    }

    @Test
    void incompleteNamesCannotHideOtherServices() {
        final var manager = new ServiceActionManagerImpl();
        final Map<String, Service> services = new HashMap<>();
        services.put("one", new Service(null, "https://one.ddev.site", null));
        services.put("two", new Service("  ", "https://two.ddev.site", null));
        services.put("other", null);
        manager.updateActionsByDescription(aDescriptionWithServices(services));
        assertThat(manager.getServiceActions())
                .extracting(action -> action.getTemplatePresentation().getText())
                .containsExactlyInAnyOrder("Open one", "Open two");
    }

    @Test
    void duplicateFullNamesKeepTheirDistinctServiceActions() {
        final var manager = new ServiceActionManagerImpl();
        manager.updateActionsByDescription(aDescriptionWithServices(Map.of(
                "one", new Service("shared", "https://one.ddev.site", null),
                "two", new Service("shared", "https://two.ddev.site", null))));
        assertThat(manager.getServiceActions()).containsExactlyInAnyOrder(
                anAction("Open shared", "https://one.ddev.site", "Open shared service in your browser"),
                anAction("Open shared", "https://two.ddev.site", "Open shared service in your browser"));
        assertThat(manager.getServiceActions())
                .extracting(action -> action.getTemplatePresentation().getText())
                .containsExactly("Open shared", "Open shared");
    }
}
