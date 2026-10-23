package com.pramaan.backend.rc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pramaan.backend.application.OnboardingService;
import com.pramaan.backend.evidence.EvidenceQueryService;
import com.pramaan.backend.evidence.EvidenceQueryService.EvidenceFilter;
import com.pramaan.backend.evidence.domain.EvidenceRecord;
import com.pramaan.backend.evidence.domain.EvidenceTag;
import com.pramaan.backend.scheduler.RunInProgressException;
import com.pramaan.backend.scheduler.SchedulerDtos.RunView;
import com.pramaan.backend.scheduler.SchedulerRunExecutor;
import com.pramaan.backend.scheduler.domain.SchedulerRun.Trigger;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

/** Seed, collector -> scheduler -> ingestion (SHA-256) -> assessment -> dashboard, overlap guard. Tests only. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class RcDemoEndToEndTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired OnboardingService onboarding;
    @Autowired RcSeedService seeder;
    @Autowired FrameworkRepository frameworks;
    @Autowired ReusableControlRepository controls;
    @Autowired MappingRepository mappings;
    @Autowired RequirementRepository requirements;
    @Autowired RcDemoRunService demo;
    @Autowired SchedulerRunExecutor executor;
    @Autowired EvidenceQueryService queries;

    private RunView runOnce() {
        RunView started = demo.trigger(Trigger.MANUAL, "tester");
        executor.execute(UUID.fromString(started.runId()));
        return started;
    }

    private JsonNode fetch(String url) throws Exception {
        return json.readTree(mvc.perform(get(url)).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString());
    }

    @Test
    void seedingIsIdempotentAndLeavesExactlyTheDemoSet() {
        seeder.seed();
        seeder.seed();
        assertThat(frameworks.count()).isEqualTo(7);
        assertThat(controls.count()).isEqualTo(8);
        assertThat(mappings.count()).isEqualTo(35);
        assertThat(requirements.count()).isEqualTo(8);
        assertThat(controls.findAllByOrderByRcIdAsc()).extracting(ReusableControl::getRcId)
                .containsExactly("RC-001", "RC-003", "RC-005", "RC-009", "RC-011", "RC-012", "RC-020", "RC-029");
        assertThat(mappings.findAll()).allSatisfy(m -> {
            assertThat(m.getMappingStrength()).isEqualTo("UNASSESSED");
            assertThat(m.isAuthoritative()).isFalse();
            assertThat(m.getMappingSource()).isEqualTo("DEMO");
            assertThat(m.getValidationStatus()).isEqualTo("PENDING_INTERNAL_VALIDATION");
        });
    }

    @Test
    void seedRemovesRowsOutsideTheCatalogue() {
        controls.saveAndFlush(new ReusableControl("RC-099", "stale", "x", null, java.time.Instant.now()));
        mappings.saveAndFlush(new FrameworkRcMapping("VAPT", "RC-099", java.time.Instant.now()));
        seeder.seed();
        assertThat(controls.findByRcId("RC-099")).isEmpty();
        assertThat(mappings.count()).isEqualTo(35);
    }

    @Test
    void mappingsAreExposedPerFrameworkWithDemoLabels() throws Exception {
        JsonNode vapt = fetch("/api/v1/frameworks/VAPT/reusable-controls");
        assertThat(vapt).hasSize(3);
        JsonNode m = vapt.get(0).get("mappings").get(0);
        assertThat(m.get("mappingStrength").asText()).isEqualTo("UNASSESSED");
        assertThat(m.get("authoritative").asBoolean()).isFalse();
        assertThat(m.get("demo").asBoolean()).isTrue();
        assertThat(fetch("/api/v1/frameworks")).hasSize(7);
    }

    @Test
    void collectorGoesThroughSchedulerAndIngestionWithSha256AndMockLabels() {
        onboarding.apply(false);
        runOnce();
        List<EvidenceRecord> all = queries.recordsMatching(new EvidenceFilter(null, null, null,
                RcMockIntegration.SOURCE_SYSTEM, null, null, null, 0, 1000));
        assertThat(all).hasSize(24);
        EvidenceRecord r = all.get(0);
        assertThat(r.getLatestSha256()).matches("[0-9a-f]{64}");
        assertThat(r.getCurrentVersion()).isEqualTo(1);
        assertThat(r.getTags()).extracting(EvidenceTag::getTagKey).contains("mock", "productionEvidence", "frameworks");
        assertThat(r.getVersions().get(0).getMetadata()).containsEntry("mock", "true")
                .containsEntry("productionEvidence", "false");

        RunView second = runOnce();
        // same day, byte-identical content: SHA-256 dedup, no new versions
        assertThat(all).allSatisfy(x -> assertThat(x.getCurrentVersion()).isEqualTo(1));
        assertThat(second.runId()).isNotNull();
    }

    @Test
    void rulesProduceTheExpectedOutcomesAndDashboardFilters() throws Exception {
        onboarding.apply(false);
        runOnce();

        JsonNode all = fetch("/api/v1/evidence/dashboard/reusable-controls");
        assertThat(all.get("total").asInt()).isEqualTo(24);
        assertThat(all.get("mock").asBoolean()).isTrue();
        assertThat(all.get("productionEvidence").asBoolean()).isFalse();
        assertThat(count(all, "IMPLEMENTED")).isEqualTo(15);
        assertThat(count(all, "NOT_IMPLEMENTED")).isEqualTo(7);
        assertThat(count(all, "INSUFFICIENT_EVIDENCE")).isEqualTo(2);
        assertThat(count(all, "UNABLE_TO_DETERMINE")).isZero();

        // stale scan and owner-less inventory are real evidence the rule judged, not special-cased
        assertThat(statusOf(all, "payments", "RC-012")).isEqualTo("INSUFFICIENT_EVIDENCE");
        assertThat(statusOf(all, "mobile-banking", "RC-029")).isEqualTo("INSUFFICIENT_EVIDENCE");
        assertThat(statusOf(all, "payments", "RC-009")).isEqualTo("NOT_IMPLEMENTED");
        assertThat(statusOf(all, "net-banking", "RC-001")).isEqualTo("IMPLEMENTED");

        // auditor status comes from the evidence lifecycle and is never auto-accepted
        for (JsonNode row : all.get("rows")) {
            assertThat(row.get("auditorStatus").asText()).isNotEqualTo("APPROVED");
            assertThat(row.get("evidenceId").asText()).isNotBlank();
            assertThat(row.get("mock").asBoolean()).isTrue();
        }

        assertThat(fetch("/api/v1/evidence/dashboard/reusable-controls?application=payments").get("total").asInt())
                .isEqualTo(8);
        assertThat(fetch("/api/v1/evidence/dashboard/reusable-controls?framework=VAPT").get("total").asInt())
                .isEqualTo(9);
        assertThat(fetch("/api/v1/evidence/dashboard/reusable-controls?rcId=RC-012").get("total").asInt()).isEqualTo(3);
        assertThat(fetch("/api/v1/evidence/dashboard/reusable-controls?status=INSUFFICIENT_EVIDENCE").get("total")
                .asInt()).isEqualTo(2);
        assertThat(fetch("/api/v1/evidence/dashboard/reusable-controls?application=mobile-banking&status=NOT_IMPLEMENTED"
                + "&framework=PCI_DSS").get("total").asInt()).isEqualTo(5);

        // dashboard rows per framework = RCs per framework x 3 applications
        int[] expected = {18, 15, 24, 21, 15, 9, 3};
        String[] codes = {"PCI_DSS", "DPSC", "C-SITE", "ITPP", "IS", "VAPT", "ITDRM"};
        for (int i = 0; i < codes.length; i++) {
            assertThat(fetch("/api/v1/evidence/dashboard/reusable-controls?framework=" + codes[i]).get("total").asInt())
                    .as(codes[i]).isEqualTo(expected[i]);
        }

        // a reused RC result never asserts compliance for the mapped frameworks
        JsonNode rc = fetch("/api/v1/rc-assessments?application=net-banking&rcId=RC-001").get(0);
        assertThat(rc.get("result").asText()).isEqualTo("IMPLEMENTED");
        assertThat(rc.get("frameworkImplications")).hasSize(3).allSatisfy(f -> {
            assertThat(f.get("complianceAsserted").asBoolean()).isFalse();
            assertThat(f.get("validationStatus").asText()).isEqualTo("PENDING_INTERNAL_VALIDATION");
        });
    }

    @Test
    void secondRunCannotOverlapTheFirst() {
        onboarding.apply(false);
        RunView first = demo.trigger(Trigger.MANUAL, "tester");
        assertThat(demo.status().running()).isTrue();
        assertThatThrownBy(() -> demo.trigger(Trigger.SCHEDULED, "system"))
                .isInstanceOf(RunInProgressException.class);
        executor.execute(UUID.fromString(first.runId()));
        assertThat(demo.status().running()).isFalse();
        assertThat(demo.status().lastRun().status()).isEqualTo("COMPLETED");
        assertThat(demo.status().lastRun().received()).isEqualTo(24);
        demo.trigger(Trigger.SCHEDULED, "system"); // allowed again once the first run finished
    }

    private static long count(JsonNode dash, String st) {
        long n = 0;
        for (JsonNode r : dash.get("rows")) {
            if (st.equals(r.get("implementationStatus").asText())) {
                n++;
            }
        }
        return n;
    }

    private static String statusOf(JsonNode dash, String app, String rc) {
        for (JsonNode r : dash.get("rows")) {
            if (app.equals(r.get("applicationSlug").asText()) && rc.equals(r.get("rcId").asText())) {
                return r.get("implementationStatus").asText();
            }
        }
        return null;
    }
}
