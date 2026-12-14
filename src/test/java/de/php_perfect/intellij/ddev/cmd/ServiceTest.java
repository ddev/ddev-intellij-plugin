package de.php_perfect.intellij.ddev.cmd;

import de.php_perfect.intellij.ddev.cmd.parser.JsonParserImpl;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

final class ServiceTest {
    @Test
    void prefersHttpsUrl() {
        final Service service = new Service("ddev-example-solr", "https://example.ddev.site:8984", "http://example.ddev.site:8983");

        assertThat(service.getPreferredUrl()).isEqualTo("https://example.ddev.site:8984");
    }

    @Test
    void fallsBackToHttpUrl() {
        final Service service = new Service("ddev-example-solr", null, "http://example.ddev.site:8983");

        assertThat(service.getPreferredUrl()).isEqualTo("http://example.ddev.site:8983");
    }

    @Test
    void hasNoPreferredUrlWithoutExposedUrls() {
        final Service service = new Service("ddev-example-worker", null, null);

        assertThat(service.getPreferredUrl()).isNull();
    }

    @Test
    void ignoresBlankUrls() {
        assertThat(new Service("ddev-example-solr", "", "http://example.ddev.site:8983").getPreferredUrl())
                .isEqualTo("http://example.ddev.site:8983");
        assertThat(new Service("ddev-example-worker", " ", "").getPreferredUrl()).isNull();
    }

    @Test
    void usesHttpsAndPreservesEscapedPaths() {
        final String http = "http://localhost:8765/app?x=a%20b";
        final String https = "https://example.test:9443/app?x=a%20b";
        assertThat(new Service("web", "\t\n", http).getPreferredUrl()).isEqualTo(http);
        assertThat(new Service("web", https, http).getPreferredUrl()).isEqualTo(https);
    }

    @Test
    void fallsBackWhenTheHttpsFieldCannotBeOpenedAsAWebUrl() {
        final String http = "http://[::1]:8025/mail?q=a%20b";
        for (String unusable : List.of("https://", "https://broken host", "//local", "file:///tmp/test", "http://127.0.0.1:-1")) {
            assertThat(new Service("mail", unusable, http).getPreferredUrl()).as(unusable).isEqualTo(http);
        }
        assertThat(new Service("web", "  https://demo.ddev.site/ ", http).getPreferredUrl()).isEqualTo("https://demo.ddev.site/");
    }

    @Test
    void readsHostPortsWhenTheRouterIsDisabled() throws Exception {
        final Description description = new JsonParserImpl().parse("""
                {"raw":{"services":{
                "web":{"host_http_url":"http://127.0.0.1:8080","host_https_url":"https://127.0.0.1:8443"},
                "httpsOnly":{"host_http_url":"http://127.0.0.1:-1","host_https_url":"https://127.0.0.1:8445"},
                "router":{"https_url":"https://site.test","host_http_url":"http://127.0.0.1:8081","host_https_url":"https://127.0.0.1:8444"}}}}
                """.replace("\n", ""), Description.class);
        assertThat(description.getServices().get("web").getPreferredUrl()).isEqualTo("http://127.0.0.1:8080");
        assertThat(description.getServices().get("httpsOnly").getPreferredUrl()).isEqualTo("https://127.0.0.1:8445");
        assertThat(description.getServices().get("router").getPreferredUrl()).isEqualTo("https://site.test");
    }

    @Test
    void mailpitHttpWorksWithEitherFieldNameAndNoServiceMap() throws Exception {
        for (String field : List.of("mailpit_url", "mailpit_http_url")) {
            final Description description = new JsonParserImpl().parse(
                    "{\"raw\":{\"name\":\"demo\",\"" + field + "\":\"http://demo.test:8025\"}}", Description.class);
            assertThat(description.getServices().get("mailpit").getPreferredUrl()).isEqualTo("http://demo.test:8025");
        }
    }

    @Test
    void terminalAvailabilityAndEqualityReflectServiceStatus() throws Exception {
        final Description description = new JsonParserImpl().parse("""
                {"raw":{"services":{
                "running":{"full_name":"ddev-site-web","status":"running"},
                "blank":{"full_name":"ddev-site-web","status":" "},
                "omitted":{"full_name":"ddev-site-web"},
                "stopped":{"full_name":"ddev-site-web","status":"stopped"}}}}
                """.replace("\n", ""), Description.class);
        final var services = description.getServices();
        final Service running = services.get("running");
        final Service blank = services.get("blank");
        final Service omitted = services.get("omitted");
        final Service stopped = services.get("stopped");

        assertThat(running.isTerminalAvailable()).isTrue();
        assertThat(blank.isTerminalAvailable()).isTrue();
        assertThat(omitted.isTerminalAvailable()).isTrue();
        assertThat(stopped.isTerminalAvailable()).isFalse();

        final Service expectedOmitted = new Service("ddev-site-web", null, null);
        assertThat(running).isNotEqualTo(stopped);
        assertThat(omitted)
                .isEqualTo(expectedOmitted)
                .hasSameHashCodeAs(expectedOmitted);
    }
}
