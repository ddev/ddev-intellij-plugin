package de.php_perfect.intellij.ddev.cmd;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

final class CommandValueObjectsTest {
    @Test
    void addOnEqualityHashCodeAndToString() {
        final AddOn a = new AddOn("ddev/ddev-redis", "Redis", "official", "v1.0.0");
        final AddOn b = new AddOn("ddev/ddev-redis", "Redis", "official", "v1.0.0");
        final AddOn c = new AddOn("ddev/ddev-solr", "Solr", "official", "v1.0.0");

        assertThat(a.getTitle()).isEqualTo("ddev/ddev-redis");
        assertThat(a.getDescription()).isEqualTo("Redis");
        assertThat(a.getType()).isEqualTo("official");
        assertThat(a.getTagName()).isEqualTo("v1.0.0");
        assertThat(a).isEqualTo(a).isEqualTo(b).isNotEqualTo(c).isNotEqualTo(null).isNotEqualTo("other")
                .hasSameHashCodeAs(b);
        assertThat(a.toString()).contains("ddev/ddev-redis", "official");
    }

    @Test
    void installedAddOnEqualityHashCodeAndToString() {
        final InstalledAddOn a = new InstalledAddOn("redis", "ddev/ddev-redis", "v1.0.0");
        final InstalledAddOn b = new InstalledAddOn("redis", "ddev/ddev-redis", "v1.0.0");
        final InstalledAddOn c = new InstalledAddOn("solr", "ddev/ddev-solr", "v1.0.0");

        assertThat(a.getName()).isEqualTo("redis");
        assertThat(a.getRepository()).isEqualTo("ddev/ddev-redis");
        assertThat(a.getVersion()).isEqualTo("v1.0.0");
        assertThat(a).isEqualTo(a).isEqualTo(b).isNotEqualTo(c).isNotEqualTo(null).isNotEqualTo("other")
                .hasSameHashCodeAs(b);
        assertThat(a.toString()).contains("redis", "ddev/ddev-redis");
    }

    @Test
    void snapshotEqualityHashCodeAndToString() {
        final Snapshot a = new Snapshot("snap-1", "2026-07-06");
        final Snapshot b = new Snapshot("snap-1", "2026-07-06");
        final Snapshot c = new Snapshot("snap-2", "2026-07-06");

        assertThat(a.getName()).isEqualTo("snap-1");
        assertThat(a.getCreated()).isEqualTo("2026-07-06");
        assertThat(a).isEqualTo(a).isEqualTo(b).isNotEqualTo(c).isNotEqualTo(null).isNotEqualTo("other")
                .hasSameHashCodeAs(b);
        assertThat(a.toString()).contains("snap-1", "2026-07-06");
    }

    @Test
    void ddevProjectEqualityWithAppRootAndToString() {
        final DdevProject a = DdevProject.builder()
                .name("site").appRoot("/home/user/site").shortRoot("~/site")
                .status(Description.Status.RUNNING).statusDesc("running")
                .type("laravel").primaryUrl("https://site.ddev.site").docroot("public")
                .build();
        final DdevProject b = DdevProject.builder()
                .name("site").appRoot("/home/user/site").shortRoot("~/site")
                .status(Description.Status.RUNNING).statusDesc("running")
                .type("laravel").primaryUrl("https://site.ddev.site").docroot("public")
                .build();
        final DdevProject moved = a.withAppRoot("\\\\wsl.localhost\\Ubuntu\\home\\user\\site");

        assertThat(a.getName()).isEqualTo("site");
        assertThat(a.getAppRoot()).isEqualTo("/home/user/site");
        assertThat(a.getShortRoot()).isEqualTo("~/site");
        assertThat(a.getStatus()).isEqualTo(Description.Status.RUNNING);
        assertThat(a.getStatusDesc()).isEqualTo("running");
        assertThat(a.getType()).isEqualTo("laravel");
        assertThat(a.getPrimaryUrl()).isEqualTo("https://site.ddev.site");
        assertThat(a.getDocroot()).isEqualTo("public");
        assertThat(a).isEqualTo(a).isEqualTo(b).isNotEqualTo(moved).isNotEqualTo(null).isNotEqualTo("other")
                .hasSameHashCodeAs(b);
        assertThat(moved.getAppRoot()).isEqualTo("\\\\wsl.localhost\\Ubuntu\\home\\user\\site");
        assertThat(a.toString()).contains("site", "laravel");
    }
}
