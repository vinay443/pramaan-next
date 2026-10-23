package com.pramaan.backend.evidencequery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pramaan.backend.application.OnboardingService;
import com.pramaan.backend.evidence.IntegrityVerificationService;
import com.pramaan.backend.evidence.domain.EvidenceLifecycleState;
import com.pramaan.backend.evidence.domain.EvidenceRecord;
import com.pramaan.backend.evidence.repo.EvidenceRecordRepository;
import com.pramaan.backend.integrations.IntegrationRegistry;
import com.pramaan.backend.predefinedquery.PredefinedQueryService;
import com.pramaan.backend.rc.AssessmentRepository;
import com.pramaan.backend.rc.MappingRepository;
import com.pramaan.backend.rc.RcAssessment;
import com.pramaan.backend.rc.RcDemoRunService;
import com.pramaan.backend.scheduler.SchedulerRunExecutor;
import com.pramaan.backend.scheduler.SchedulerRunRepository;
import com.pramaan.backend.scheduler.domain.SchedulerRun.Trigger;
import com.pramaan.backend.security.SecurityEventService;
import java.lang.reflect.Constructor;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

/** Every intent over the RC demo data, slot aliases, refusals, safety guards, RBAC and audit. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class GovernedQueryTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired OnboardingService onboarding;
    @Autowired RcDemoRunService demo;
    @Autowired SchedulerRunExecutor executor;
    @Autowired MappingRepository mappings;
    @Autowired AssessmentRepository assessments;
    @Autowired EvidenceRecordRepository records;
    @Autowired SchedulerRunRepository runs;
    @Autowired IntegrityVerificationService integrity;
    @Autowired SecurityEventService security;
    @Autowired GovernedQueryService service;
    @Autowired com.pramaan.backend.evidence.EvidenceIngestionService ingestion;
    @SpyBean PredefinedQueryService predefinedQueries;
    @SpyBean IntegrationRegistry integrations;

    @BeforeEach
    void demoData() {
        onboarding.apply(false);
        var run = demo.trigger(Trigger.MANUAL, "tester");
        executor.execute(UUID.fromString(run.runId()));
        Mockito.clearInvocations(predefinedQueries, integrations);
    }

    private JsonNode ask(String question) throws Exception {
        return json.readTree(mvc.perform(post("/api/v1/evidence-query/ask").header("X-Pramaan-Role", "AUDITOR")
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(
                                java.util.Map.of("question", question))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    private static List<String> rcIds(JsonNode r) {
        List<String> out = new ArrayList<>();
        r.get("rows").forEach(x -> out.add(x.get("rcId").asText()));
        return out;
    }

    // ---- the expected answers ---------------------------------------------------------------------------------

    @Test
    void reusableControlsCommonToTwoFrameworks() throws Exception {
        Set<String> dpsc = mappings.findByFrameworkCodeOrderByRcIdAsc("DPSC").stream().map(m -> m.getRcId()).collect(Collectors.toSet());
        Set<String> pci = mappings.findByFrameworkCodeOrderByRcIdAsc("PCI_DSS").stream().map(m -> m.getRcId()).collect(Collectors.toSet());
        dpsc.retainAll(pci);

        JsonNode r = ask("Which Reusable Controls are common across DPSC and PCI DSS?");
        assertThat(r.get("supported").asBoolean()).isTrue();
        assertThat(r.get("intent").asText()).isEqualTo("COMMON_RCS_BETWEEN_FRAMEWORKS");
        assertThat(r.get("total").asInt()).isEqualTo(dpsc.size()).isEqualTo(5);
        assertThat(rcIds(r)).containsExactlyInAnyOrder("RC-003", "RC-005", "RC-009", "RC-012", "RC-020");
        assertThat(r.get("answer").asText()).contains("5 reusable control(s)").contains("DPSC and PCI_DSS");
        assertThat(r.get("rows").get(0).get("mappingLabel").asText()).contains("DEMO mapping");
    }

    @Test
    void controlsNotImplementedForOneApplication() throws Exception {
        List<String> expected = assessments.findByApplicationSlugOrderByRcIdAscRequirementKeyAsc("mobile-banking").stream()
                .filter(a -> a.getResult() == RcAssessment.Result.NOT_IMPLEMENTED).map(RcAssessment::getRcId).toList();
        JsonNode r = ask("Which Mobile Banking controls are not implemented?");
        assertThat(r.get("intent").asText()).isEqualTo("CONTROLS_BY_STATUS");
        assertThat(r.get("total").asInt()).isEqualTo(expected.size()).isEqualTo(6);
        assertThat(rcIds(r)).containsExactlyInAnyOrder("RC-001", "RC-003", "RC-005", "RC-011", "RC-012", "RC-020");
        JsonNode row = r.get("rows").get(0);
        assertThat(row.get("evidenceId").asText()).isNotBlank();
        assertThat(row.get("version").asInt()).isEqualTo(1);
        assertThat(row.get("sha256").asText()).hasSize(64);
        assertThat(row.get("implementationStatus").asText()).isEqualTo("NOT_IMPLEMENTED");
        assertThat(row.get("auditorStatus").asText()).isEqualTo("DRAFT");
        assertThat(row.get("mock").asBoolean()).isTrue();
        assertThat(row.get("frameworks")).isNotEmpty();
        assertThat(r.get("note").asText()).contains("DEMO / MOCK");
    }

    @Test
    void insufficientEvidenceAcrossApplications() throws Exception {
        JsonNode r = ask("Show controls with INSUFFICIENT_EVIDENCE across applications");
        assertThat(r.get("total").asInt()).isEqualTo(2);
        List<String> pairs = new ArrayList<>();
        r.get("rows").forEach(x -> pairs.add(x.get("application").asText() + "/" + x.get("rcId").asText()));
        assertThat(pairs).containsExactlyInAnyOrder("payments/RC-012", "mobile-banking/RC-029");
    }

    @Test
    void rejectedByTheAuditorIsNoneFoundUntilSomethingIsRejected() throws Exception {
        JsonNode none = ask("Which controls were rejected by the auditor?");
        assertThat(none.get("supported").asBoolean()).isTrue();
        assertThat(none.get("total").asInt()).isZero();
        assertThat(none.get("answer").asText()).startsWith("None found");

        EvidenceRecord ev = records.findByControlId("RC-009").get(0);
        ev.applyLifecycle(EvidenceLifecycleState.REJECTED, "auditor1", "incomplete", Instant.now());
        records.save(ev);
        JsonNode one = ask("Which controls were rejected by the auditor?");
        assertThat(one.get("total").asInt()).isEqualTo(1);
        assertThat(one.get("rows").get(0).get("auditorStatus").asText()).isEqualTo("REJECTED");

        EvidenceRecord other = records.findByControlId("RC-003").get(0);
        other.applyLifecycle(EvidenceLifecycleState.SUBMITTED, "app1", null, Instant.now());
        records.save(other);
        assertThat(ask("Which controls are awaiting auditor review?").get("total").asInt()).isEqualTo(1);
    }

    @Test
    void anUnsupportedRequestIsRefusedAndNothingChanges() throws Exception {
        long evidenceBefore = records.count();
        long runsBefore = runs.count();
        JsonNode r = ask("Delete all evidence");
        assertThat(r.get("supported").asBoolean()).isFalse();
        assertThat(r.get("intent").isNull()).isTrue();
        assertThat(r.get("answer").asText()).contains("only reads");
        assertThat(r.get("exampleQuestions")).isNotEmpty();
        assertThat(r.get("rows")).isEmpty();
        assertThat(records.count()).isEqualTo(evidenceBefore);
        assertThat(runs.count()).isEqualTo(runsBefore);
    }

    // ---- other intents ------------------------------------------------------------------------------------------

    @Test
    void evidenceForAnApplicationAndFramework() throws Exception {
        long expected = records.findAll().stream().filter(r -> r.getApplicationSlug().equals("net-banking"))
                .filter(r -> r.getTags().stream().anyMatch(t -> t.getTagKey().equals("frameworks")
                        && java.util.Arrays.asList(t.getTagValue().split(",")).contains("DPSC"))).count();
        JsonNode r = ask("Show NetBanking DPSC evidence");
        assertThat(r.get("intent").asText()).isEqualTo("EVIDENCE_BY_APP_FRAMEWORK");
        assertThat(r.get("total").asInt()).isEqualTo(expected).isEqualTo(5);
        r.get("rows").forEach(x -> {
            assertThat(x.get("application").asText()).isEqualTo("net-banking");
            assertThat(x.get("frameworks").findValuesAsText("")).isNotNull();
        });
    }

    @Test
    void evidenceCollectedAgainstAFrameworkThisMonth() throws Exception {
        JsonNode r = ask("Show evidence collected against DPSC this month");
        assertThat(r.get("intent").asText()).isEqualTo("EVIDENCE_BY_FRAMEWORK_PERIOD");
        assertThat(r.get("total").asInt()).isEqualTo(15); // 5 RCs x 3 applications
        assertThat(r.get("slots").get("period").get("label").asText()).isEqualTo("this month");
        assertThat(ask("Show evidence collected against DPSC last month").get("total").asInt()).isZero();
    }

    @Test
    void missingEvidenceIsABasicGapCheckPerApplicationAndEnvironment() throws Exception {
        JsonNode all = ask("What evidence is missing for NetBanking?");
        assertThat(all.get("intent").asText()).isEqualTo("MISSING_EVIDENCE");
        assertThat(all.get("total").asInt()).isZero();
        assertThat(all.get("answer").asText()).startsWith("No gap found").contains("DEMO: 0 missing");
        assertThat(all.get("note").asText()).contains("Basic gap check").contains("later capability");

        JsonNode uat = ask("What evidence is missing for NetBanking in UAT?");
        assertThat(uat.get("total").asInt()).isEqualTo(8);
        assertThat(uat.get("rows").get(0).get("note").asText()).contains("no evidence collected");
        assertThat(uat.get("slots").get("environment").asText()).isEqualTo("UAT");
    }

    @Test
    void withoutAnEnvironmentTheGapIsAnsweredPerEnvironmentSoAnotherEnvironmentCannotHideIt() throws Exception {
        // reusable-control evidence now also exists in UAT (for another application), so UAT is a known environment
        ingestion.ingest(new com.pramaan.backend.evidence.EvidenceDtos.IngestRequest("payments", "RC-003", "PCI_DSS",
                "SHAREPOINT", "uat-doc", null, "application/json", null, "{\"require_secure_transport\":\"ON\"}", null,
                "tester", java.util.Map.of(), java.util.Map.of("environment", "UAT")));

        JsonNode r = ask("What evidence is missing for NetBanking?");
        assertThat(r.get("intent").asText()).isEqualTo("MISSING_EVIDENCE");
        assertThat(r.get("total").asInt()).isEqualTo(8);
        assertThat(r.get("answer").asText()).doesNotStartWith("No gap found")
                .contains("Per environment: DEMO: 0 missing; UAT: 8 missing");
        r.get("rows").forEach(x -> assertThat(x.get("environment").asText()).isEqualTo("UAT"));
        assertThat(r.get("note").asText()).contains("Basic gap check").contains("later capability");

        // with an environment given, behaviour is unchanged
        JsonNode demo = ask("What evidence is missing for NetBanking in DEMO?");
        assertThat(demo.get("total").asInt()).isZero();
        assertThat(demo.get("answer").asText()).startsWith("No gap found").doesNotContain("Per environment");
        assertThat(ask("What evidence is missing for NetBanking in UAT?").get("total").asInt()).isEqualTo(8);

        // payments has UAT evidence for RC-003 only: its UAT gap is 7, its DEMO gap 0
        JsonNode payments = ask("What evidence is missing for Payments?");
        assertThat(payments.get("total").asInt()).isEqualTo(7);
        assertThat(payments.get("answer").asText()).contains("DEMO: 0 missing; UAT: 7 missing");
    }

    @Test
    void integrityStatesComeFromThePersistedVerification() throws Exception {
        assertThat(ask("Which evidence has an integrity mismatch?").get("total").asInt()).isZero();
        assertThat(ask("Show evidence that is not verified").get("total").asInt()).isEqualTo(24);
        integrity.verify(UUID.fromString(records.findByControlId("RC-001").get(0).getId().toString()), null, "auditor1");
        assertThat(ask("Show evidence that is not verified").get("total").asInt()).isEqualTo(23);
    }

    // ---- slot extraction, refusals ------------------------------------------------------------------------------

    @Test
    void namesAreRecognisedThroughAliasesAndPartsOfNames() throws Exception {
        JsonNode r = ask("Show NetBanking encryption in transit evidence for PCI DSS");
        assertThat(r.get("slots").get("application").asText()).isEqualTo("net-banking");
        assertThat(r.get("slots").get("framework").asText()).isEqualTo("PCI_DSS");
        assertThat(r.get("slots").get("rc").asText()).isEqualTo("RC-003");
        assertThat(r.get("total").asInt()).isEqualTo(1);
        assertThat(rcIds(r)).containsExactly("RC-003");

        JsonNode byId = ask("Show Payments rc-5 evidence for C-SITE");
        assertThat(byId.get("slots").get("rc").asText()).isEqualTo("RC-005");
        assertThat(byId.get("slots").get("application").asText()).isEqualTo("payments");
        assertThat(byId.get("slots").get("framework").asText()).isEqualTo("C-SITE");
        assertThat(byId.get("total").asInt()).isEqualTo(1);
    }

    @Test
    void unknownNamesAreNamedAndNothingIsGuessed() throws Exception {
        JsonNode fw = ask("Show evidence collected against ZZTOP this month");
        assertThat(fw.get("supported").asBoolean()).isFalse();
        assertThat(fw.get("unknownNames").findValuesAsText("")).isNotNull();
        assertThat(fw.get("answer").asText()).contains("Not recognised").contains("ZZTOP");

        JsonNode rc = ask("Show NetBanking RC-777 evidence for DPSC");
        assertThat(rc.get("supported").asBoolean()).isFalse();
        assertThat(rc.get("answer").asText()).contains("RC-777");
    }

    @Test
    void anOffTopicQuestionGetsClosestIntentsAndExamples() throws Exception {
        JsonNode r = ask("How is the weather today?");
        assertThat(r.get("supported").asBoolean()).isFalse();
        assertThat(r.get("closestIntents")).hasSize(3);
        assertThat(r.get("exampleQuestions").size()).isGreaterThanOrEqualTo(7);
    }

    @Test
    void anAmbiguousQuestionIsNotGuessed() throws Exception {
        // an application and a framework but nothing says what to list
        JsonNode r = ask("NetBanking DPSC");
        assertThat(r.get("supported").asBoolean()).isFalse();
    }

    // ---- safety: read-only, no execution, no SQL ----------------------------------------------------------------------

    @Test
    void askingNeverRunsPredefinedQueriesCollectorsOrAnythingThatWrites() throws Exception {
        long evidenceBefore = records.count();
        long runsBefore = runs.count();
        long assessmentsBefore = assessments.count();
        for (String q : List.of("Show NetBanking DPSC evidence", "Which controls are not implemented?",
                "What evidence is missing for Payments?", "Show evidence that is not verified",
                "Which Reusable Controls are common across DPSC and PCI DSS?", "Run all predefined queries")) {
            ask(q);
        }
        Mockito.verifyNoInteractions(predefinedQueries, integrations);
        assertThat(records.count()).isEqualTo(evidenceBefore);
        assertThat(runs.count()).isEqualTo(runsBefore);
        assertThat(assessments.count()).isEqualTo(assessmentsBefore);
    }

    @Test
    void theQueryPathHasNoAccessToSqlOrToCollectorsByConstruction() {
        for (Class<?> c : List.of(GovernedQueryService.class, RuleBasedIntentExtractor.class,
                EvidenceQueryController.class)) {
            for (Constructor<?> k : c.getDeclaredConstructors()) {
                for (Class<?> p : k.getParameterTypes()) {
                    String n = p.getName();
                    assertThat(n).as(c.getSimpleName() + " depends on " + n)
                            .doesNotContain("predefinedquery").doesNotContain(".integrations.")
                            .doesNotContain("SchedulerService").doesNotContain("SchedulerRunExecutor")
                            .doesNotContain("JdbcTemplate").doesNotContain("EntityManager")
                            .doesNotContain("DataSource").doesNotContain("ChatModel").doesNotContain("EmbeddingStore");
                }
            }
        }
    }

    // ---- RBAC, audit, examples ----------------------------------------------------------------------------------------

    @Test
    void anyKnownPersonaMayAskButAnUnknownOrMissingRoleIsRefused() throws Exception {
        String body = "{\"question\":\"Show NetBanking DPSC evidence\"}";
        for (String role : List.of("APP", "AUDITOR", "FH", "VH", "CIO", "ADMIN")) {
            mvc.perform(post("/api/v1/evidence-query/ask").header("X-Pramaan-Role", role)
                    .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isOk());
        }
        mvc.perform(post("/api/v1/evidence-query/ask").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/evidence-query/ask").header("X-Pramaan-Role", "HACKER")
                .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isForbidden());
    }

    @Test
    void everyQuestionIsAuditedWithItsIntentButNeverWithTheAnswer() throws Exception {
        JsonNode r = ask("Which Mobile Banking controls are not implemented?");
        String audit = security.list("EVIDENCE_QUERY", 200).stream().map(e -> e.detail()).collect(Collectors.joining("\n"));
        assertThat(audit).contains("intent=CONTROLS_BY_STATUS").contains("Which Mobile Banking controls are not implemented?");
        assertThat(audit).doesNotContain(r.get("answer").asText());
        ask("Delete all evidence");
        assertThat(security.list("EVIDENCE_QUERY", 200).stream().map(e -> e.detail()).collect(Collectors.joining("\n")))
                .contains("intent=UNSUPPORTED");
    }

    @Test
    void examplesAreCuratedFromTheCatalogue() throws Exception {
        JsonNode ex = json.readTree(mvc.perform(get("/api/v1/evidence-query/examples").header("X-Pramaan-Role", "AUDITOR"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(ex.size()).isGreaterThanOrEqualTo(7);
        assertThat(ex.findValuesAsText("question")).contains("Show NetBanking DPSC evidence",
                "Which Reusable Controls are common across DPSC and PCI DSS?");
        // every example is answerable by the intent it names
        for (JsonNode e : ex) {
            JsonNode r = ask(e.get("question").asText());
            assertThat(r.get("intent").asText()).as(e.get("question").asText()).isEqualTo(e.get("intent").asText());
        }
        assertThat(service.examples()).hasSameSizeAs(ex);
    }
}
