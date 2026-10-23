package com.pramaan.backend.evidence;

import com.pramaan.backend.common.ApiException;
import com.pramaan.backend.evidence.domain.EvidenceRecord;
import com.pramaan.backend.evidence.domain.EvidenceVersion;
import com.pramaan.backend.evidence.domain.IntegrityState;
import com.pramaan.backend.evidence.repo.EvidenceRecordRepository;
import com.pramaan.backend.security.SecurityEvent.Type;
import com.pramaan.backend.security.SecurityEventService;
import com.pramaan.backend.storage.ObjectStore;
import com.pramaan.backend.util.Hashing;
import java.time.Clock;
import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.locks.ReentrantLock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Persisted hash-integrity verification: recompute SHA-256 from the stored content and compare it with the hash
 * recorded at ingestion. The result (state, time, actor) is stored on the version. A MISMATCH writes a security
 * event and flags the record. Content and the recorded hash are never changed here, whatever the outcome.
 */
@Service
public class IntegrityVerificationService {

    /** What one verification found. */
    public record Verification(String evidenceId, int version, IntegrityState state, String expectedSha256,
                               String actualSha256, Instant checkedAt, String checkedBy, String detail,
                               boolean recordFlagged) {}

    /** Result of verifying the current version of many records. Counts are per state of this run. */
    public record VerifyAllResult(int scanned, Map<String, Integer> byState, boolean truncated, int limit,
                                  Instant checkedAt, String checkedBy) {}

    private final EvidenceRecordRepository records;
    private final ObjectStore objectStore;
    private final SecurityEventService security;
    private final Clock clock;
    private final int verifyAllLimit;
    private final ReentrantLock verifyAllLock = new ReentrantLock();

    public IntegrityVerificationService(EvidenceRecordRepository records, ObjectStore objectStore,
                                        SecurityEventService security, Clock clock,
                                        @Value("${pramaan.integrity.verify-all-limit:500}") int verifyAllLimit) {
        this.records = records;
        this.objectStore = objectStore;
        this.security = security;
        this.clock = clock;
        this.verifyAllLimit = Math.max(1, verifyAllLimit);
    }

    /** Verify one version (the current one when {@code versionNumber} is null). */
    @Transactional
    public Verification verify(UUID evidenceId, Integer versionNumber, String actor) {
        EvidenceRecord r = records.findById(evidenceId)
                .orElseThrow(() -> ApiException.notFound("Unknown evidence: " + evidenceId));
        EvidenceVersion v = versionNumber == null ? r.latestVersion()
                : r.getVersions().stream().filter(x -> x.getVersionNumber() == versionNumber).findFirst()
                        .orElseThrow(() -> ApiException.notFound("no such version"));
        if (v == null) {
            throw ApiException.notFound("Evidence has no versions");
        }
        return check(r, v, actor == null || actor.isBlank() ? "anonymous" : actor.trim());
    }

    private Verification check(EvidenceRecord r, EvidenceVersion v, String actor) {
        Instant now = clock.instant();
        byte[] bytes = readQuietly(v.getObjectKey());
        IntegrityState state;
        String actual = null;
        String detail;
        if (bytes == null) {
            state = IntegrityState.CONTENT_UNAVAILABLE;
            detail = "stored content could not be read: " + v.getObjectKey();
        } else {
            actual = Hashing.sha256Hex(bytes);
            if (actual.equalsIgnoreCase(v.getSha256())) {
                state = IntegrityState.VERIFIED;
                detail = "sha-256 matches the hash recorded at ingestion";
            } else {
                state = IntegrityState.MISMATCH;
                detail = "sha-256 of the stored content differs from the hash recorded at ingestion";
            }
        }
        v.recordIntegrity(state, now, actor);
        // the record stays flagged while any of its versions mismatches; verifying never edits content or hash
        boolean flagged = r.getVersions().stream().anyMatch(x -> x.getIntegrityState() == IntegrityState.MISMATCH);
        r.setIntegrityFlagged(flagged);
        records.save(r);
        if (state == IntegrityState.MISMATCH) {
            security.record(Type.INTEGRITY_MISMATCH, "evidence " + r.getId() + " v" + v.getVersionNumber()
                    + " (" + r.getApplicationSlug() + "/" + r.getControlId() + ") stored content does not match its "
                    + "recorded SHA-256; checked by " + actor);
        }
        return new Verification(r.getId().toString(), v.getVersionNumber(), state, v.getSha256(), actual, now, actor,
                detail, flagged);
    }

    private byte[] readQuietly(String key) {
        try {
            return objectStore.get(key).orElse(null);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /**
     * Verify the current version of up to {@code pramaan.integrity.verify-all-limit} records. Only one run at a
     * time: a second call while one is running gets 409.
     */
    @Transactional
    public VerifyAllResult verifyAll(String actor) {
        if (!verifyAllLock.tryLock()) {
            throw ApiException.conflict("an integrity verification of all evidence is already running");
        }
        try {
            String by = actor == null || actor.isBlank() ? "anonymous" : actor.trim();
            long total = records.count();
            List<EvidenceRecord> batch = records.findAll(PageRequest.of(0, verifyAllLimit, Sort.by("id"))).getContent();
            Map<IntegrityState, Integer> counts = new EnumMap<>(IntegrityState.class);
            for (IntegrityState s : IntegrityState.values()) {
                counts.put(s, 0);
            }
            int scanned = 0;
            for (EvidenceRecord r : batch) {
                EvidenceVersion v = r.latestVersion();
                if (v == null) {
                    continue;
                }
                counts.merge(check(r, v, by).state(), 1, Integer::sum);
                scanned++;
            }
            Map<String, Integer> byState = new java.util.LinkedHashMap<>();
            counts.forEach((k, n) -> byState.put(k.name(), n));
            return new VerifyAllResult(scanned, byState, total > batch.size(), verifyAllLimit, clock.instant(), by);
        } finally {
            verifyAllLock.unlock();
        }
    }

    /** Persisted state of every record's current version: how many are VERIFIED / MISMATCH / NOT_VERIFIED / ... */
    @Transactional(readOnly = true)
    public Map<String, Integer> stateCounts() {
        Map<String, Integer> out = new java.util.LinkedHashMap<>();
        for (IntegrityState s : IntegrityState.values()) {
            out.put(s.name(), 0);
        }
        for (EvidenceRecord r : records.findAll()) {
            EvidenceVersion v = r.latestVersion();
            if (v != null) {
                out.merge(v.getIntegrityState().name(), 1, Integer::sum);
            }
        }
        return out;
    }
}
