package com.pramaan.backend.integrations.sharepoint;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pramaan.backend.evidence.EvidenceFileNaming;
import com.pramaan.backend.application.ApplicationRepository;
import com.pramaan.backend.application.OnboardingService;
import com.pramaan.backend.evidence.BulkUploadService;
import com.pramaan.backend.evidence.EvidenceQueryService;
import com.pramaan.backend.evidence.EvidenceQueryService.EvidenceFilter;
import com.pramaan.backend.evidence.domain.EvidenceRecord;
import com.pramaan.backend.rc.RcCatalogue;
import com.pramaan.backend.scheduler.RunInProgressException;
import com.pramaan.backend.scheduler.SchedulerDtos.RunView;
import com.pramaan.backend.scheduler.SchedulerRunExecutor;
import com.pramaan.backend.scheduler.SchedulerService;
import com.pramaan.backend.scheduler.domain.SchedulerRun.Trigger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

/** Folder-driven SHAREPOINT source: listing, naming, accept / reject / duplicate, RC assessment, scheduler. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class SharePointLibraryTest {

    private static final Path SAMPLE = Path.of("src/test/resources/sharepoint-library");

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired ApplicationContext ctx;
    @Autowired OnboardingService onboarding;
    @Autowired SharePointRunService runs;
    @Autowired SchedulerService scheduler;
    @Autowired SchedulerRunExecutor executor;
    @Autowired EvidenceQueryService queries;
    @Autowired ApplicationRepository applications;
    @Autowired RcCatalogue rcs;
    @Autowired BulkUploadService bulk;

    private RunView runOnce() {
        RunView started = runs.trigger(Trigger.MANUAL, "tester");
        executor.execute(UUID.fromString(started.runId()));
        return scheduler.get(UUID.fromString(started.runId()));
    }

    private List<EvidenceRecord> sharePointEvidence() {
        return queries.recordsMatching(new EvidenceFilter(null, null, null, "SHAREPOINT", null, null, null, 0, 1000))
                .stream().filter(r -> r.getControlId().startsWith("RC-")).toList();
    }

    private JsonNode dashboard(String query) throws Exception {
        return json.readTree(mvc.perform(get("/api/v1/evidence/dashboard/reusable-controls" + query))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    // ---- naming + listing (no Spring state) ---------------------------------------------------------------

    @Test
    void parsesTheDraftNamingConvention() {
        var ok = EvidenceFileNaming.parse("NetBanking_UAT_RC-009_20261022_audit-logging.json");
        assertThat(ok.ok()).isTrue();
        assertThat(ok.parsed().applicationToken()).isEqualTo("NetBanking");
        assertThat(ok.parsed().environment()).isEqualTo("UAT");
        assertThat(ok.parsed().rcId()).isEqualTo("RC-009");
        assertThat(ok.parsed().date().toString()).isEqualTo("2026-10-22");
        assertThat(ok.parsed().description()).isEqualTo("audit-logging");
        assertThat(ok.parsed().extension()).isEqualTo("json");
        assertThat(EvidenceFileNaming.parse("random-notes.txt").problem()).contains("DRAFT naming convention");
        assertThat(EvidenceFileNaming.parse("NetBanking_UAT_RC-009_20261340_x.json").problem())
                .contains("not a valid YYYYMMDD date");
        assertThat(EvidenceFileNaming.normalize("Net Banking")).isEqualTo(EvidenceFileNaming.normalize("net-banking"));
    }

    @Test
    void folderClientListsTheSampleLibraryRecursivelyAndGraphModeIsNotConfigured() {
        var client = new FolderSharePointLibraryClient(SAMPLE);
        assertThat(client.notReadyReason()).isNull();
        var files = client.listFiles("");
        assertThat(files).extracting(f -> f.path()).containsExactly(
                "MobileBanking_UAT_RC-005_20261022_access-review.pdf",
                "NetBanking_UAT_RC-009_20261022_audit-logging.json",
                "Payments_UAT_RC-003_20261022_tls-config.json",
                "random-notes.txt",
                "redrop/NetBanking_UAT_RC-009_20261022_audit-logging.json");
        assertThat(new String(client.read(files.get(1)))).isEqualTo("{\"audit_logging\":\"ENABLED\"}");
        assertThat(files.get(1).modified()).isNotNull();
        assertThat(client.listFiles("redrop")).hasSize(1);
        assertThatThrownBy(() -> client.listFiles("../..")).isInstanceOf(IllegalArgumentException.class);

        var graph = new GraphSharePointLibraryClient();
        assertThat(graph.mode()).isEqualTo("GRAPH");
        assertThat(graph.notReadyReason()).isEqualTo("SharePoint GRAPH mode not configured");
        assertThatThrownBy(() -> graph.listFiles("")).hasMessageContaining("GRAPH mode not configured");
    }

    @Test
    void seederWritesTheFiveDemoFilesOnceAndNeverOverwrites(@TempDir Path tmp) throws Exception {
        var seeder = new SharePointDemoLibrarySeeder(new FolderSharePointLibraryClient(tmp), true, true);
        seeder.seed(tmp);
        assertThat(new FolderSharePointLibraryClient(tmp).listFiles("")).hasSize(5);
        Path edited = tmp.resolve("random-notes.txt");
        Files.writeString(edited, "edited by a person");
        seeder.seed(tmp);
        assertThat(Files.readString(edited)).isEqualTo("edited by a person");
        assertThat(new FolderSharePointLibraryClient(tmp).listFiles("")).hasSize(5);
    }

    // ---- reject paths ---------------------------------------------------------------------------------------

    @Test
    void everyKindOfBadFileIsRejectedWithAReasonAndNothingIsCollected(@TempDir Path tmp) throws Exception {
        onboarding.apply(false);
        String ok = "{\"audit_logging\":\"ENABLED\"}";
        Files.writeString(tmp.resolve("Ghost_UAT_RC-009_20261022_x.json"), ok);
        Files.writeString(tmp.resolve("NetBanking_UAT_RC-777_20261022_x.json"), ok);
        Files.writeString(tmp.resolve("NetBanking_XYZ_RC-009_20261022_x.json"), ok);
        Files.writeString(tmp.resolve("NetBanking_UAT_RC-009_20260230_x.json"), ok);
        Files.writeString(tmp.resolve("NetBanking_UAT_RC-009_20261022_x.exe"), ok);
        Files.writeString(tmp.resolve("NetBanking_UAT_RC-009_20261022_empty.json"), "");
        var sp = new SharePointIntegration(new FolderSharePointLibraryClient(tmp), applications, rcs, bulk, "", "x");

        List<String> notes = sp.sourceNotes(List.of("net-banking"));
        assertThat(notes).hasSize(6);
        assertThat(String.join("\n", notes))
                .contains("application 'Ghost' is not in the application catalogue")
                .contains("RC-777 is not a known reusable control")
                .contains("environment 'XYZ' is not valid")
                .contains("not a valid YYYYMMDD date")
                .contains("TYPE_NOT_ALLOWED")
                .contains("EMPTY_FILE");
        assertThat(sp.collect(new com.pramaan.backend.integrations.EnterpriseIntegration.CollectionRequest(
                "net-banking", List.of(), java.time.Instant.now()))).isEmpty();
    }

    // ---- scheduler -> ingestion -> rule engine ----------------------------------------------------------------

    @Test
    void oneRunAcceptsRejectsAndDedupsThenAssessesThroughTheRcRules() throws Exception {
        onboarding.apply(false);
        RunView done = runOnce();

        assertThat(done.status()).isEqualTo("COMPLETED");
        assertThat(done.received()).isEqualTo(4);   // a, b, c and the re-drop of a (d never leaves the library check)
        assertThat(done.ingested()).isEqualTo(3);
        assertThat(done.duplicates()).isEqualTo(1);
        assertThat(done.failed()).isZero();
        String summary = done.perSource().get("SHAREPOINT").toString();
        assertThat(summary).contains("rejected=1").contains("random-notes.txt").contains("DRAFT naming convention");

        List<EvidenceRecord> evidence = sharePointEvidence();
        assertThat(evidence).hasSize(3);
        assertThat(evidence).allSatisfy(r -> {
            assertThat(r.getLatestSha256()).matches("[0-9a-f]{64}");
            assertThat(r.getCurrentVersion()).isEqualTo(1);
            var meta = r.getVersions().get(0).getMetadata();
            assertThat(meta).containsEntry("environment", "UAT").containsEntry("mock", "true")
                    .containsEntry("productionEvidence", "false").containsEntry("source", "SHAREPOINT_MOCK")
                    .containsKeys("rcId", "fileDate", "sharepoint.path");
        });

        JsonNode all = dashboard("");
        assertThat(all.get("total").asInt()).isEqualTo(3);
        for (JsonNode row : all.get("rows")) {
            assertThat(row.get("source").asText()).isEqualTo("SHAREPOINT_MOCK");
            assertThat(row.get("environment").asText()).isEqualTo("UAT");
            assertThat(row.get("mock").asBoolean()).isTrue();
            assertThat(row.get("auditorStatus").asText()).isNotEqualTo("APPROVED");
        }
        assertThat(rowStatus(all, "net-banking", "RC-009")).isEqualTo("IMPLEMENTED");
        assertThat(rowStatus(all, "payments", "RC-003")).isEqualTo("NOT_IMPLEMENTED");
        assertThat(rowStatus(all, "mobile-banking", "RC-005")).isEqualTo("UNABLE_TO_DETERMINE");
        assertThat(rowReason(all, "mobile-banking", "RC-005")).isEqualTo("document evidence requires auditor review");
        assertThat(dashboard("?status=UNABLE_TO_DETERMINE").get("total").asInt()).isEqualTo(1);
    }

    @Test
    void aSecondIdenticalRunCreatesNothingNew() throws Exception {
        onboarding.apply(false);
        runOnce();
        long assessmentsBefore = dashboard("").get("total").asInt();

        RunView second = runOnce();
        assertThat(second.ingested()).isZero();
        assertThat(second.duplicates()).isEqualTo(4);
        assertThat(sharePointEvidence()).hasSize(3).allSatisfy(r -> assertThat(r.getCurrentVersion()).isEqualTo(1));
        assertThat(dashboard("").get("total").asInt()).isEqualTo(assessmentsBefore);
    }

    @Test
    void sharePointAndDemoEvidenceForTheSameRcDoNotOverwriteEachOther() throws Exception {
        onboarding.apply(false);
        runOnce();
        // same application + RC, different environment (UAT document vs DEMO mock): two separate assessments
        RunView demo = scheduler.trigger(new com.pramaan.backend.scheduler.SchedulerDtos.RunRequest(
                List.of("net-banking"), null, List.of("RC_DEMO_MOCK"), "tester"), Trigger.MANUAL);
        executor.execute(UUID.fromString(demo.runId()));
        JsonNode rc009 = dashboard("?application=net-banking&rcId=RC-009");
        assertThat(rc009.get("total").asInt()).isEqualTo(2);
        assertThat(rc009.get("rows").findValuesAsText("source")).containsExactlyInAnyOrder("SHAREPOINT_MOCK", "RC_DEMO_MOCK");
    }

    // ---- scheduler wiring -------------------------------------------------------------------------------------

    @Test
    void secondTriggerWhileOneIsInProgressIsBlockedAndSchedulerIsOffByDefault() {
        onboarding.apply(false);
        RunView first = runs.trigger(Trigger.MANUAL, "tester");
        assertThatThrownBy(() -> runs.trigger(Trigger.SCHEDULED, "system")).isInstanceOf(RunInProgressException.class);
        executor.execute(UUID.fromString(first.runId()));
        runs.trigger(Trigger.SCHEDULED, "system"); // allowed once the first run has finished

        assertThat(ctx.getBeanNamesForType(SharePointScheduler.class)).isEmpty();
    }

    private static String rowStatus(JsonNode dash, String app, String rc) {
        return field(dash, app, rc, "implementationStatus");
    }

    private static String rowReason(JsonNode dash, String app, String rc) {
        return field(dash, app, rc, "assessmentReason");
    }

    private static String field(JsonNode dash, String app, String rc, String name) {
        for (JsonNode r : dash.get("rows")) {
            if (app.equals(r.get("applicationSlug").asText()) && rc.equals(r.get("rcId").asText())) {
                return r.get(name).asText();
            }
        }
        return null;
    }
}
