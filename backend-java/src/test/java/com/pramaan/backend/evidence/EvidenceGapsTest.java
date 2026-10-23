package com.pramaan.backend.evidence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pramaan.backend.application.OnboardingService;
import com.pramaan.backend.common.ApiException;
import com.pramaan.backend.evidence.EvidenceDtos.IngestRequest;
import com.pramaan.backend.evidence.EvidenceDtos.IngestResult;
import com.pramaan.backend.evidence.EvidenceDtos.EvidenceView;
import com.pramaan.backend.evidence.EvidenceQueryService.EvidenceFilter;
import com.pramaan.backend.evidence.domain.EvidenceRecord;
import com.pramaan.backend.evidence.domain.IntegrityState;
import com.pramaan.backend.evidence.repo.EvidenceRecordRepository;
import com.pramaan.backend.integrations.SourceConnectionService;
import com.pramaan.backend.integrations.SourceConnectionService.SetConnectionRequest;
import com.pramaan.backend.scheduler.SchedulerDtos.RunRequest;
import com.pramaan.backend.scheduler.SchedulerDtos.RunView;
import com.pramaan.backend.scheduler.SchedulerRunExecutor;
import com.pramaan.backend.scheduler.SchedulerService;
import com.pramaan.backend.scheduler.domain.SchedulerRun.Trigger;
import com.pramaan.backend.security.SecurityEventService;
import com.pramaan.backend.storage.ObjectStore;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

/** Collection cycle, metadata completeness, shared naming, failed-only retry and persisted integrity verification. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class EvidenceGapsTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired OnboardingService onboarding;
    @Autowired EvidenceIngestionService ingestion;
    @Autowired EvidenceQueryService queries;
    @Autowired EvidenceRecordRepository records;
    @Autowired IntegrityVerificationService integrity;
    @Autowired SecurityEventService security;
    @Autowired ObjectStore store;
    @Autowired BulkUploadService bulk;
    @Autowired SchedulerService scheduler;
    @Autowired SchedulerRunExecutor executor;
    @Autowired SourceConnectionService connections;

    private static final String THIS_MONTH =
            DateTimeFormatter.ofPattern("uuuu-MM").withZone(ZoneOffset.UTC).format(Instant.now());

    @BeforeEach
    void onboardApps() {
        onboarding.apply(false);
    }

    private IngestResult ingest(String control, String text, Map<String, String> metadata, Map<String, String> tags) {
        return ingestion.ingest(new IngestRequest("net-banking", control, "ITPP", "TEST_SOURCE", control, null,
                "text/plain", null, text, null, "tester", metadata, tags));
    }

    private EvidenceRecord record(IngestResult r) {
        return records.findById(UUID.fromString(r.evidenceId())).orElseThrow();
    }

    @SuppressWarnings("unchecked")
    private Map<String, byte[]> blobs() {
        return (Map<String, byte[]>) ReflectionTestUtils.getField(store, "blobs");
    }

    // ---- collection cycle ----------------------------------------------------------------------------------

    @Test
    void schedulerRunsSetTheCollectionCycleFromTheRunDate() {
        RunView started = scheduler.trigger(new RunRequest(List.of("payments"), List.of(), List.of("MOCK_GITHUB"),
                "tester"), Trigger.MANUAL);
        executor.execute(UUID.fromString(started.runId()));
        var rows = queries.recordsMatching(new EvidenceFilter("payments", null, null, "MOCK_GITHUB", null, null, null,
                0, 100));
        assertThat(rows).isNotEmpty().allSatisfy(r ->
                assertThat(r.latestVersion().getMetadata()).containsEntry("collectionCycle", THIS_MONTH));
    }

    @Test
    void bulkUploadAcceptsAnOptionalCycleAndDefaultsToTheSameLabel() {
        var file = new BulkUploadService.UploadedFile("notes.txt", "text/plain", "plain evidence".getBytes(StandardCharsets.UTF_8));
        var named = bulk.upload(new BulkUploadService.BatchMeta("net-banking", "PCI_DSS", "PCI-C12", null, null, null,
                "tester", null, Map.of(), "2026-Q4"), List.of(file));
        assertThat(named.created()).isEqualTo(1);
        assertThat(cycleOf(named.results().get(0).evidenceId())).isEqualTo("2026-Q4");

        var other = new BulkUploadService.UploadedFile("other.txt", "text/plain", "second file".getBytes(StandardCharsets.UTF_8));
        var dflt = bulk.upload(new BulkUploadService.BatchMeta("net-banking", "PCI_DSS", "PCI-C12", null, null, null,
                "tester", null, Map.of()), List.of(other));
        assertThat(cycleOf(dflt.results().get(0).evidenceId())).isEqualTo(THIS_MONTH);

        assertThatThrownBy(() -> bulk.upload(new BulkUploadService.BatchMeta("net-banking", "PCI_DSS", "PCI-C12", null,
                null, null, "tester", null, Map.of(), "bad cycle!"), List.of(file))).isInstanceOf(ApiException.class);
    }

    @Test
    void bulkUploadReadsExtraMetadataFromConventionNamesAndStillAcceptsAnyOtherName() {
        var conventional = new BulkUploadService.UploadedFile("NetBanking_UAT_RC-009_20261022_audit.txt", "text/plain",
                "audit".getBytes(StandardCharsets.UTF_8));
        var plain = new BulkUploadService.UploadedFile("whatever name.txt", "text/plain",
                "other".getBytes(StandardCharsets.UTF_8));
        var res = bulk.upload(new BulkUploadService.BatchMeta("net-banking", "PCI_DSS", "PCI-C12", null, null, null,
                "tester", null, Map.of()), List.of(conventional, plain));
        assertThat(res.created()).isEqualTo(2);
        var first = record(res.results().get(0)).latestVersion().getMetadata();
        assertThat(first).containsEntry("naming.rcId", "RC-009").containsEntry("naming.environment", "UAT")
                .containsEntry("naming.fileDate", "2026-10-22");
        assertThat(record(res.results().get(1)).latestVersion().getMetadata()).doesNotContainKey("naming.rcId");
    }

    private String cycleOf(String evidenceId) {
        return records.findById(UUID.fromString(evidenceId)).orElseThrow().latestVersion().getMetadata()
                .get("collectionCycle");
    }

    // ---- shared naming (same names accepted / rejected as before) ---------------------------------------------

    @Test
    void sharedNamingAcceptsAndRejectsTheSameNamesAsBefore() {
        assertThat(EvidenceFileNaming.parse("NetBanking_UAT_RC-009_20261022_audit-logging.json").ok()).isTrue();
        assertThat(EvidenceFileNaming.parse("MobileBanking_UAT_RC-005_20261022_access review.pdf").ok()).isTrue();
        assertThat(EvidenceFileNaming.parse("random-notes.txt").ok()).isFalse();
        assertThat(EvidenceFileNaming.parse("NetBanking_UAT_RC-9_20261022_x.json").ok()).isFalse();
        assertThat(EvidenceFileNaming.parse("NetBanking_UAT_RC-009_20260230_x.json").problem())
                .contains("not a valid YYYYMMDD date");
        assertThat(EvidenceFileNaming.parse("NetBanking_UAT_RC-009_20261022_noext").ok()).isFalse();
        assertThat(EvidenceFileNaming.CONVENTION).isEqualTo("{Application}_{Env}_{RC-ID}_{YYYYMMDD}_{description}.{ext}");
    }

    // ---- metadata completeness --------------------------------------------------------------------------------

    @Test
    void metadataIsCompleteOnlyWhenEveryRequiredFieldIsPresentAndNamesTheMissingOne() {
        var complete = ingest("MC-1", "complete", Map.of("asset", "node-01"),
                Map.of("environment", "UAT", "technology", "oracle"));
        EvidenceView ok = queries.get(UUID.fromString(complete.evidenceId()));
        assertThat(ok.metadataComplete()).isTrue();
        assertThat(ok.missingMetadata()).isEmpty();

        var noEnv = ingest("MC-2", "no environment", Map.of("asset", "node-01"), Map.of("technology", "oracle"));
        EvidenceView e = queries.get(UUID.fromString(noEnv.evidenceId()));
        assertThat(e.metadataComplete()).isFalse();
        assertThat(e.missingMetadata()).containsExactly("environment");

        var noAsset = ingest("MC-3", "no asset", Map.of(), Map.of("environment", "UAT", "technology", "oracle"));
        assertThat(queries.get(UUID.fromString(noAsset.evidenceId())).missingMetadata()).containsExactly("asset");

        // a document source needs no asset
        var doc = ingest("MC-4", "doc", Map.of(), Map.of("environment", "UAT", "technology", "sharepoint"));
        assertThat(queries.get(UUID.fromString(doc.evidenceId())).metadataComplete()).isTrue();
    }

    // ---- failed-only retry ------------------------------------------------------------------------------------

    @Test
    void retryRecollectsOnlyTheFailedSource() {
        connections.set("MOCK_JIRA", new SetConnectionRequest("INVALID", "tester"));
        RunView started = scheduler.trigger(new RunRequest(List.of("payments"), List.of(),
                List.of("MOCK_JIRA", "MOCK_GITHUB"), "tester"), Trigger.MANUAL);
        executor.execute(UUID.fromString(started.runId()));
        RunView done = scheduler.get(UUID.fromString(started.runId()));
        assertThat(done.status()).isEqualTo("PARTIAL");

        RunView retry = scheduler.retry(UUID.fromString(started.runId()));
        assertThat(retry.sources()).containsExactly("MOCK_JIRA");
        assertThat(retry.retryOfRunId()).isEqualTo(started.runId());
    }

    // ---- integrity verification -------------------------------------------------------------------------------

    @Test
    void anUnverifiedVersionIsNotVerifiedUntilCheckedThenVerifiedWithTimeAndActor() {
        IngestResult r = ingest("IV-1", "untouched content", Map.of(), Map.of());
        assertThat(queries.get(UUID.fromString(r.evidenceId())).integrityState()).isEqualTo("NOT_VERIFIED");

        var v = integrity.verify(UUID.fromString(r.evidenceId()), null, "auditor1");
        assertThat(v.state()).isEqualTo(IntegrityState.VERIFIED);
        assertThat(v.checkedBy()).isEqualTo("auditor1");
        assertThat(v.recordFlagged()).isFalse();
        EvidenceView view = queries.get(UUID.fromString(r.evidenceId()));
        assertThat(view.integrityState()).isEqualTo("VERIFIED");
        assertThat(view.integrityCheckedBy()).isEqualTo("auditor1");
        assertThat(view.integrityCheckedAt()).isNotNull();
    }

    @Test
    void alteredStoredBytesAreAMismatchWithAuditEventAndFlagAndTheHashIsNeverChanged() {
        IngestResult r = ingest("IV-2", "original content", Map.of(), Map.of());
        EvidenceRecord rec = record(r);
        String key = rec.latestVersion().getObjectKey();
        String recordedHash = rec.latestVersion().getSha256();

        blobs().put(key, "tampered content".getBytes(StandardCharsets.UTF_8)); // test only: alter the stored bytes
        var v = integrity.verify(rec.getId(), null, "auditor1");

        assertThat(v.state()).isEqualTo(IntegrityState.MISMATCH);
        assertThat(v.recordFlagged()).isTrue();
        assertThat(rec.isIntegrityFlagged()).isTrue();
        assertThat(rec.latestVersion().getSha256()).isEqualTo(recordedHash); // never auto-corrected
        assertThat(new String(blobs().get(key), StandardCharsets.UTF_8)).isEqualTo("tampered content");
        assertThat(security.list("INTEGRITY_MISMATCH", 50).toString()).contains(rec.getId().toString());
        assertThat(queries.get(rec.getId()).integrityFlagged()).isTrue();
    }

    @Test
    void missingContentIsContentUnavailable() {
        IngestResult r = ingest("IV-3", "will vanish", Map.of(), Map.of());
        EvidenceRecord rec = record(r);
        blobs().remove(rec.latestVersion().getObjectKey());

        var v = integrity.verify(rec.getId(), null, "auditor1");
        assertThat(v.state()).isEqualTo(IntegrityState.CONTENT_UNAVAILABLE);
        assertThat(v.actualSha256()).isNull();
        assertThat(rec.isIntegrityFlagged()).isFalse(); // unavailable is reported, not flagged as tampering
    }

    @Test
    void verifyAllCountsEachStateAndPersistsThem() throws Exception {
        IngestResult good = ingest("IV-4", "good", Map.of(), Map.of());
        IngestResult bad = ingest("IV-5", "bad", Map.of(), Map.of());
        IngestResult gone = ingest("IV-6", "gone", Map.of(), Map.of());
        blobs().put(record(bad).latestVersion().getObjectKey(), "changed".getBytes(StandardCharsets.UTF_8));
        blobs().remove(record(gone).latestVersion().getObjectKey());

        var res = integrity.verifyAll("auditor1");
        assertThat(res.byState().get("MISMATCH")).isEqualTo(1);
        assertThat(res.byState().get("CONTENT_UNAVAILABLE")).isEqualTo(1);
        assertThat(res.byState().get("VERIFIED")).isGreaterThanOrEqualTo(1);
        assertThat(res.byState().get("NOT_VERIFIED")).isZero();
        assertThat(res.scanned()).isEqualTo(res.byState().values().stream().mapToInt(i -> i).sum());
        assertThat(queries.get(UUID.fromString(good.evidenceId())).integrityState()).isEqualTo("VERIFIED");

        JsonNode dash = json.readTree(mvc.perform(get("/api/v1/evidence/dashboard")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        assertThat(dash.get("integrityStates").get("MISMATCH").asInt()).isEqualTo(1);
        assertThat(dash.get("integrityStates").get("CONTENT_UNAVAILABLE").asInt()).isEqualTo(1);
    }

    @Test
    void verifyAllCannotOverlapAndTheApiExposesBothActions() throws Exception {
        IngestResult r = ingest("IV-7", "api", Map.of(), Map.of());
        mvc.perform(post("/api/v1/evidence/" + r.evidenceId() + "/integrity/verify").header("X-Pramaan-User", "auditor1"))
                .andExpect(status().isOk());
        mvc.perform(post("/api/v1/evidence/integrity/verify-all")).andExpect(status().isOk());

        java.util.concurrent.locks.ReentrantLock lock = (java.util.concurrent.locks.ReentrantLock)
                ReflectionTestUtils.getField(integrity, "verifyAllLock");
        lock.lock();
        try {
            var pool = Executors.newSingleThreadExecutor();
            try {
                Callable<Object> other = () -> integrity.verifyAll("someone-else");
                assertThatThrownBy(() -> pool.submit(other).get()).hasRootCauseInstanceOf(ApiException.class)
                        .hasMessageContaining("already running");
            } finally {
                pool.shutdownNow();
            }
        } finally {
            lock.unlock();
        }
    }
}
