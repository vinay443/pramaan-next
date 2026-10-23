package com.pramaan.backend;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.EnumerablePropertySource;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;

/** The 'demo' profile only sets properties that already exist, and the normal profile still has every job off. */
class DemoProfileTest {

    /** Read through @Value / @ConditionalOnProperty with an in-code default, so the base file does not list them. */
    private static final Set<String> READ_WITH_CODE_DEFAULT = Set.of(
            "pramaan.demo.evidence.scheduler.initial-delay",
            "pramaan.tech-profile.backfill-enabled");

    private static Map<String, Object> load(String file) throws IOException {
        List<PropertySource<?>> sources = new YamlPropertySourceLoader().load(file, new ClassPathResource(file));
        Map<String, Object> out = new TreeMap<>();
        for (PropertySource<?> s : sources) {
            EnumerablePropertySource<?> e = (EnumerablePropertySource<?>) s;
            for (String name : e.getPropertyNames()) {
                out.put(name, e.getProperty(name));
            }
        }
        return out;
    }

    @Test
    void theDemoProfileSetsOnlyPropertiesThatAlreadyExist() throws IOException {
        Map<String, Object> base = load("application.yml");
        Map<String, Object> demo = load("application-demo.yml");
        assertThat(demo).isNotEmpty();
        for (String key : demo.keySet()) {
            assertThat(base.containsKey(key) || READ_WITH_CODE_DEFAULT.contains(key))
                    .as("demo property '%s' must already exist in application.yml or be read by code", key).isTrue();
        }
    }

    @Test
    void theDemoProfileHoldsNoSecretsAndNoMinioOrPgvectorWiring() throws IOException {
        Map<String, Object> demo = load("application-demo.yml");
        assertThat(demo.keySet()).noneMatch(k -> k.contains("password") || k.contains("secret") || k.contains("api-key")
                || k.contains("access-key"));
        assertThat(demo.get("pramaan.object-store.driver")).isEqualTo("filesystem");
        assertThat(demo.get("pramaan.ai.vector-store")).isEqualTo("memory");
        assertThat(demo.keySet()).noneMatch(k -> k.startsWith("pramaan.object-store.minio") || k.startsWith("pramaan.ai.pgvector"));
    }

    @Test
    void theDemoProfileSwitchesOnTheDemoEvidenceRunAndSharePointFolderModeButNotTheSharePointTick() throws IOException {
        Map<String, Object> demo = load("application-demo.yml");
        assertThat(demo.get("pramaan.demo.evidence.scheduler.enabled")).isEqualTo(true);
        assertThat(demo.get("pramaan.demo.evidence.scheduler.interval")).isEqualTo("PT10M");
        assertThat(demo.get("pramaan.sharepoint.mode")).isEqualTo("FOLDER");
        assertThat(demo.get("pramaan.sharepoint.mock.seed-enabled")).isEqualTo(true);
        assertThat(demo.get("pramaan.sharepoint.enabled")).isEqualTo(false);
        assertThat(demo.get("pramaan.seed.applications-enabled")).isEqualTo(true);
        assertThat(demo.get("pramaan.scheduler.auto-enabled")).isEqualTo(false);
    }

    @Test
    void outsideTheDemoProfileTheScheduledJobsStayOffByDefault() throws IOException {
        Map<String, Object> base = load("application.yml");
        for (String key : List.of("pramaan.demo.evidence.scheduler.enabled", "pramaan.sharepoint.enabled",
                "pramaan.scheduler.auto-enabled")) {
            assertThat(String.valueOf(base.get(key))).as(key).endsWith(":false}").doesNotContain(":true}");
        }
        assertThat(String.valueOf(base.get("pramaan.sharepoint.mode"))).contains(":FOLDER}");
    }
}
