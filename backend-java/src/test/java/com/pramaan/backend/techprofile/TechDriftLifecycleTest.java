package com.pramaan.backend.techprofile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pramaan.backend.application.OnboardingService;
import com.pramaan.backend.common.ApiException;
import com.pramaan.backend.techprofile.TechDtos.CheckResult;
import com.pramaan.backend.techprofile.TechDtos.CheckSummary;
import com.pramaan.backend.techprofile.TechDtos.DriftEventView;
import com.pramaan.backend.techprofile.TechModels.DriftType;
import com.pramaan.backend.techprofile.TechModels.ObservedProfile;
import com.pramaan.backend.techprofile.TechModels.TechComponent;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

/** Baseline backfill / versioning, drift check, impact, policy and the re-onboarding lifecycle (DEMO / MOCK profile). */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class TechDriftLifecycleTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired OnboardingService onboarding;
    @Autowired TechnologyBaselineService baselines;
    @Autowired TechBaselineRepository baselineRepo;
    @Autowired DriftService drift;
    @Autowired DriftEventRepository eventRepo;
    @Autowired TechCoverageLookup coverage;
    @Autowired TechProfileCatalogue catalogue;
    @Autowired ImpactAssessmentService impact;

    @BeforeEach
    void onboardApps() {
        onboarding.apply(false);
    }

    private static CheckResult of(CheckSummary s, String app) {
        return s.results().stream().filter(r -> r.applicationSlug().equals(app)).findFirst().orElseThrow();
    }

    // ---- baselines ----------------------------------------------------------------------------------------------

    @Test
    void applyCapturesBaselineV1ForEachAppAndBackfillFillsGaps() {
        var all = baselines.list(null);
        assertThat(all).hasSize(3).allSatisfy(b -> {
            assertThat(b.getVersion()).isEqualTo(1);
            assertThat(b.getEnvironment()).isEqualTo("PROD");
            assertThat(b.isMock()).isTrue();
            assertThat(b.getReason()).isEqualTo("APPLY");
        });
        var net = baselines.components(all.stream().filter(b -> b.getApplicationSlug().equals("net-banking"))
                .findFirst().orElseThrow());
        assertThat(net).extracting(TechComponent::name, TechComponent::version, TechComponent::role).containsExactly(
                org.assertj.core.groups.Tuple.tuple("Java", "DEMO-1.0", "RUNTIME"),
                org.assertj.core.groups.Tuple.tuple("Oracle", "DEMO-1.0", "DATABASE"),
                org.assertj.core.groups.Tuple.tuple("NGINX", "DEMO-1.0", "WEB_SERVER"));

        assertThat(baselines.backfill()).isZero();
        baselines.captureIfAbsent("net-banking", "APPLY");
        assertThat(baselineRepo.count()).isEqualTo(3);

        baselineRepo.deleteAll();
        baselineRepo.flush();
        assertThat(baselines.backfill()).isEqualTo(3);
        assertThat(baselineRepo.findAll()).allSatisfy(b -> {
            assertThat(b.getVersion()).isEqualTo(1);
            assertThat(b.getReason()).isEqualTo("BACKFILL");
        });
    }

    // ---- drift check + impact -------------------------------------------------------------------------------------

    @Test
    void oneCheckFindsTwoDriftsAndOneNoDriftAndASecondCheckAddsNothing() {
        CheckSummary first = drift.check(null);
        assertThat(first.checked()).isEqualTo(3);
        assertThat(first.eventsCreated()).isEqualTo(2);
        assertThat(first.noDrift()).isEqualTo(1);
        assertThat(of(first, "net-banking").outcome()).isEqualTo("NO_DRIFT");
        assertThat(of(first, "mobile-banking").outcome()).isEqualTo("DRIFT_DETECTED");
        assertThat(of(first, "payments").outcome()).isEqualTo("DRIFT_DETECTED");
        assertThat(first.mock()).isTrue();

        CheckSummary second = drift.check(null);
        assertThat(second.eventsCreated()).isZero();
        assertThat(second.alreadyOpen()).isEqualTo(2);
        assertThat(second.noDrift()).isEqualTo(1);
        assertThat(eventRepo.count()).isEqualTo(2);
        assertThat(of(second, "payments").eventId()).isEqualTo(of(first, "payments").eventId());
    }

    @Test
    void mobileAddsATechnologyNoCollectorCoversAndPaymentsChangesOneThatIsCovered() {
        drift.check(null);
        DriftEventView mobile = drift.list("mobile-banking", null).get(0);
        assertThat(mobile.status()).isEqualTo("IMPACT_ASSESSED");
        assertThat(mobile.items()).hasSize(1);
        assertThat(mobile.items().get(0).type()).isEqualTo("TECH_ADDED");
        assertThat(mobile.items().get(0).technology()).isEqualTo("RabbitMQ");
        assertThat(mobile.impact().coverage()).singleElement().satisfies(c ->
                assertThat(c.coverage()).isEqualTo("DEVELOPMENT_REQUIRED"));
        assertThat(mobile.impact().affectedRcs()).extracting(a -> a.rcId()).containsExactly("RC-029");
        assertThat(mobile.recommendation()).isEqualTo("PARTIAL");

        DriftEventView payments = drift.list("payments", null).get(0);
        assertThat(payments.items()).singleElement().satisfies(i -> {
            assertThat(i.type()).isEqualTo("VERSION_CHANGED");
            assertThat(i.technology()).isEqualTo("PostgreSQL");
            assertThat(i.from()).isEqualTo("DEMO-1.0");
            assertThat(i.to()).isEqualTo("DEMO-2.0");
        });
        assertThat(payments.impact().coverage()).singleElement().satisfies(c -> {
            assertThat(c.coverage()).isEqualTo("REUSE");
            assertThat(c.evidence()).contains("predefined-query").contains("SIM_POSTGRES");
        });
        assertThat(payments.impact().affectedRcs()).extracting(a -> a.rcId())
                .containsExactlyInAnyOrder("RC-003", "RC-005", "RC-009", "RC-029");
        // existing assessments are not edited: they are only listed for revalidation
        assertThat(payments.impact().revalidation()).hasSize(4).allSatisfy(r -> {
            assertThat(r.applicationSlug()).isEqualTo("payments");
            assertThat(r.environment()).isEqualTo("PROD");
        });
        assertThat(payments.recommendation()).isEqualTo("PARTIAL");
        assertThat(payments.mock()).isTrue();
        assertThat(payments.demoLabel()).contains("DEMO / MOCK");
    }

    @Test
    void coverageComesFromWhatTheRepoActuallyRegisters() {
        assertThat(coverage.lookup("PostgreSQL").coverage()).isEqualTo("REUSE");
        assertThat(coverage.lookup("NGINX").coverage()).isEqualTo("REUSE");
        assertThat(coverage.lookup("Redis").coverage()).isEqualTo("REUSE");
        assertThat(coverage.lookup("YugabyteDB").coverage()).isEqualTo("REUSE");
        assertThat(coverage.lookup("RabbitMQ").coverage()).isEqualTo("DEVELOPMENT_REQUIRED");
        assertThat(coverage.lookup("Kotlin").coverage()).isEqualTo("DEVELOPMENT_REQUIRED");
    }

    @Test
    void policyIsPartialForTechAndVersionChangesAndFullForPlatformChanges() {
        assertThat(catalogue.recommendationFor(DriftType.VERSION_CHANGED)).isEqualTo("PARTIAL");
        assertThat(catalogue.recommendationFor(DriftType.TECH_ADDED)).isEqualTo("PARTIAL");
        assertThat(catalogue.recommendationFor(DriftType.TECH_REMOVED)).isEqualTo("PARTIAL");
        assertThat(catalogue.recommendationFor(DriftType.PLATFORM_CHANGED)).isEqualTo("FULL");
    }

    @Test
    void aPlatformChangeMakesTheRecommendationFullAndRevalidatesEveryRc() {
        TechBaseline base = baselines.latest("net-banking", "PROD").orElseThrow();
        ObservedProfile synthetic = new ObservedProfile("net-banking", "PROD", baselines.components(base),
                Map.of("hosting", "DEMO-HOSTING-B"), "SYNTHETIC_TEST", true);

        CheckResult result = drift.detect("net-banking", "PROD", base, synthetic);
        assertThat(result.outcome()).isEqualTo("DRIFT_DETECTED");
        assertThat(result.recommendation()).isEqualTo("FULL");

        DriftEventView event = drift.get(UUID.fromString(result.eventId()));
        assertThat(event.items()).singleElement().satisfies(i -> assertThat(i.type()).isEqualTo("PLATFORM_CHANGED"));
        assertThat(event.impact().revalidation()).hasSize(8);
        assertThat(drift.plan(UUID.fromString(result.eventId())).plan()).containsEntry("mode", "FULL")
                .containsEntry("frameworks", List.of());
    }

    @Test
    void mixedItemsAreFullWhenAnyItemIsFull() {
        var items = List.of(
                new TechModels.DriftItemSpec(DriftType.VERSION_CHANGED, "PostgreSQL", "DATABASE", "DEMO-1.0", "DEMO-2.0", "x"),
                new TechModels.DriftItemSpec(DriftType.PLATFORM_CHANGED, "hosting", "PLATFORM", "A", "B", "y"));
        assertThat(impact.assess("payments", "PROD", items).recommendation()).isEqualTo("FULL");
        assertThat(impact.assess("payments", "PROD", items.subList(0, 1)).recommendation()).isEqualTo("PARTIAL");
    }

    // ---- re-onboarding lifecycle ----------------------------------------------------------------------------------

    @Test
    void completingPaymentsPartialReonboardingWritesBaselineV2AndClosesTheEventWhileMobileStaysOpen() {
        drift.check(null);
        UUID payments = UUID.fromString(drift.list("payments", null).get(0).id());
        UUID mobile = UUID.fromString(drift.list("mobile-banking", null).get(0).id());

        assertThatThrownBy(() -> drift.complete(payments, "tester")).isInstanceOf(ApiException.class)
                .hasMessageContaining("plan the re-onboarding first");

        DriftEventView planned = drift.plan(payments);
        assertThat(planned.status()).isEqualTo("REONBOARDING_PLANNED");
        assertThat(planned.plan()).containsEntry("mode", "PARTIAL");
        assertThat((List<?>) planned.plan().get("frameworks")).isNotEmpty();

        DriftEventView done = drift.complete(payments, "tester");
        assertThat(done.status()).isEqualTo("REONBOARDING_COMPLETED");
        assertThat(done.closedAt()).isNotNull();
        assertThat(done.scanId()).isNotBlank();
        assertThat(done.plan()).containsEntry("newBaselineVersion", 2);

        TechBaseline v2 = baselines.latest("payments", "PROD").orElseThrow();
        assertThat(v2.getVersion()).isEqualTo(2);
        assertThat(v2.getReason()).isEqualTo("REONBOARDING");
        assertThat(baselines.components(v2)).anySatisfy(c -> {
            assertThat(c.name()).isEqualTo("PostgreSQL");
            assertThat(c.version()).isEqualTo("DEMO-2.0");
        });
        assertThat(baselineRepo.findByApplicationSlugOrderByEnvironmentAscVersionAsc("payments")).hasSize(2);

        // payments now matches its baseline; mobile is untouched and still waiting for a person
        CheckSummary after = drift.check(null);
        assertThat(of(after, "payments").outcome()).isEqualTo("NO_DRIFT");
        assertThat(of(after, "mobile-banking").outcome()).isEqualTo("ALREADY_OPEN");
        assertThat(drift.get(mobile).status()).isEqualTo("IMPACT_ASSESSED");
        assertThatThrownBy(() -> drift.plan(payments)).isInstanceOf(ApiException.class);
    }

    @Test
    void dismissingAnEventClosesItWithoutTouchingTheBaseline() {
        drift.check("mobile-banking");
        UUID id = UUID.fromString(drift.list("mobile-banking", null).get(0).id());
        assertThat(drift.dismiss(id).status()).isEqualTo("DISMISSED");
        assertThat(baselines.latest("mobile-banking", "PROD").orElseThrow().getVersion()).isEqualTo(1);
        assertThatThrownBy(() -> drift.plan(id)).isInstanceOf(ApiException.class);
        assertThat(drift.check("mobile-banking").results().get(0).outcome()).isEqualTo("ALREADY_OPEN");
    }

    // ---- API ----------------------------------------------------------------------------------------------------

    @Test
    void apiExposesBaselinesDriftAndTheLifecycle() throws Exception {
        assertThat(fetch("/api/v1/tech-profile/baselines")).hasSize(3);
        JsonNode summary = json.readTree(mvc.perform(post("/api/v1/tech-profile/drift/check"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(summary.get("eventsCreated").asInt()).isEqualTo(2);
        assertThat(summary.get("noDrift").asInt()).isEqualTo(1);

        JsonNode events = fetch("/api/v1/tech-profile/drift/events?application=payments");
        assertThat(events).hasSize(1);
        String id = events.get(0).get("id").asText();
        assertThat(fetch("/api/v1/tech-profile/drift/events/" + id).get("status").asText()).isEqualTo("IMPACT_ASSESSED");
        assertThat(fetch("/api/v1/tech-profile/baselines/payments/latest").get(0).get("version").asInt()).isEqualTo(1);

        mvc.perform(post("/api/v1/tech-profile/drift/events/" + id + "/reonboarding/complete"))
                .andExpect(status().isConflict());
        mvc.perform(post("/api/v1/tech-profile/drift/events/" + id + "/reonboarding/plan")).andExpect(status().isOk());
        mvc.perform(post("/api/v1/tech-profile/drift/events/" + id + "/reonboarding/complete"))
                .andExpect(status().isOk());
        assertThat(fetch("/api/v1/tech-profile/baselines/payments/latest").get(0).get("version").asInt()).isEqualTo(2);
        assertThat(fetch("/api/v1/tech-profile/drift/events?status=REONBOARDING_COMPLETED")).hasSize(1);
    }

    private JsonNode fetch(String url) throws Exception {
        return json.readTree(mvc.perform(get(url)).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString());
    }
}
