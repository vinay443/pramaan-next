package com.pramaan.backend.techprofile;

import static org.assertj.core.api.Assertions.assertThat;

import com.pramaan.backend.techprofile.TechModels.DriftItemSpec;
import com.pramaan.backend.techprofile.TechModels.DriftType;
import com.pramaan.backend.techprofile.TechModels.TechComponent;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Pure drift comparison: every drift type, no drift, and a stable hash. No Spring context. */
class DriftDetectorTest {

    private final DriftDetector detector = new DriftDetector();

    private static TechComponent c(String name, String version) {
        return new TechComponent(name, version, "MIDDLEWARE");
    }

    @Test
    void identicalProfilesHaveNoDrift() {
        var base = List.of(c("Java", "DEMO-1.0"), c("Oracle", "DEMO-1.0"));
        assertThat(detector.diff(base, Map.of(), List.of(c("oracle", "DEMO-1.0"), c("JAVA", "DEMO-1.0")), Map.of()))
                .isEmpty();
    }

    @Test
    void addedRemovedAndVersionChangedAreTold() {
        var base = List.of(c("Java", "DEMO-1.0"), c("Oracle", "DEMO-1.0"), c("NGINX", "DEMO-1.0"));
        var observed = List.of(c("Java", "DEMO-1.0"), c("Oracle", "DEMO-2.0"), c("RabbitMQ", "DEMO-1.0"));
        List<DriftItemSpec> items = detector.diff(base, Map.of(), observed, Map.of());
        assertThat(items).extracting(DriftItemSpec::type, DriftItemSpec::technology).containsExactlyInAnyOrder(
                org.assertj.core.groups.Tuple.tuple(DriftType.TECH_ADDED, "RabbitMQ"),
                org.assertj.core.groups.Tuple.tuple(DriftType.TECH_REMOVED, "NGINX"),
                org.assertj.core.groups.Tuple.tuple(DriftType.VERSION_CHANGED, "Oracle"));
        var changed = items.stream().filter(i -> i.type() == DriftType.VERSION_CHANGED).findFirst().orElseThrow();
        assertThat(changed.from()).isEqualTo("DEMO-1.0");
        assertThat(changed.to()).isEqualTo("DEMO-2.0");
    }

    @Test
    void platformChangeIsDetectedIncludingAppearingAndDisappearingKeys() {
        var comps = List.of(c("Java", "DEMO-1.0"));
        var items = detector.diff(comps, Map.of("hosting", "DEMO-A"), comps, Map.of("hosting", "DEMO-B", "orchestration", "DEMO-K"));
        assertThat(items).extracting(DriftItemSpec::type).containsOnly(DriftType.PLATFORM_CHANGED);
        assertThat(items).extracting(DriftItemSpec::technology).containsExactly("hosting", "orchestration");
        assertThat(detector.diff(comps, Map.of("hosting", "DEMO-A"), comps, Map.of())).hasSize(1);
    }

    @Test
    void hashDependsOnTheDifferencesNotOnTheirOrder() {
        var base = List.of(c("Java", "DEMO-1.0"), c("NGINX", "DEMO-1.0"));
        var observed = List.of(c("Java", "DEMO-2.0"), c("RabbitMQ", "DEMO-1.0"));
        List<DriftItemSpec> items = detector.diff(base, Map.of(), observed, Map.of());
        List<DriftItemSpec> shuffled = new ArrayList<>(items);
        Collections.reverse(shuffled);
        assertThat(detector.hash(shuffled)).isEqualTo(detector.hash(items)).hasSize(64);
        var other = detector.diff(base, Map.of(), List.of(c("Java", "DEMO-3.0"), c("RabbitMQ", "DEMO-1.0")), Map.of());
        assertThat(detector.hash(other)).isNotEqualTo(detector.hash(items));
    }
}
