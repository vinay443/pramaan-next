package com.pramaan.backend.evidence;

import com.pramaan.backend.common.PageResponse;
import com.pramaan.backend.evidence.EvidenceDtos.BulkIngestResponse;
import com.pramaan.backend.evidence.EvidenceDtos.DeterministicQueryResult;
import com.pramaan.backend.evidence.EvidenceDtos.EvidenceDashboard;
import com.pramaan.backend.evidence.EvidenceDtos.EvidenceLifecycleView;
import com.pramaan.backend.evidence.EvidenceDtos.EvidenceVersionView;
import com.pramaan.backend.evidence.EvidenceDtos.LifecycleTransitionRequest;
import com.pramaan.backend.evidence.EvidenceDtos.EvidenceView;
import com.pramaan.backend.evidence.EvidenceDtos.IngestRequest;
import com.pramaan.backend.evidence.EvidenceDtos.IngestResult;
import com.pramaan.backend.evidence.EvidenceDtos.IntegrityReport;
import com.pramaan.backend.evidence.EvidenceDtos.MetadataEditRequest;
import com.pramaan.backend.evidence.EvidenceQueryService.EvidenceFilter;
import jakarta.validation.Valid;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/v1/evidence")
public class EvidenceController {

    private final EvidenceIngestionService ingestion;
    private final EvidenceQueryService queries;
    private final EvidenceLifecycleService lifecycle;
    private final BulkUploadService bulkUploads;
    private final IntegrityVerificationService integrity;

    public EvidenceController(EvidenceIngestionService ingestion, EvidenceQueryService queries,
                              EvidenceLifecycleService lifecycle, BulkUploadService bulkUploads,
                              IntegrityVerificationService integrity) {
        this.integrity = integrity;
        this.bulkUploads = bulkUploads;
        this.ingestion = ingestion;
        this.queries = queries;
        this.lifecycle = lifecycle;
    }

    // ---- ingestion ----------------------------------------------------------

    // Deliberately NOT catalog-guarded: this generic single-item JSON endpoint is used
    // for evidence outside the ECS bank catalog too (e.g. the ISG/PCIDSS/DPSC approval
    // RBAC scopes in EvidenceApprovalRbacTest, which exercise arbitrary framework/control
    // combinations that have nothing to do with docs/ECS_Control_Library.xlsx). The
    // App-Owner-facing manual upload UI uses /bulk/upload, which IS guarded below.
    @PostMapping("/ingest")
    @ResponseStatus(HttpStatus.CREATED)
    public IngestResult ingest(@Valid @RequestBody IngestRequest req) {
        return ingestion.ingest(req);
    }

    /**
     * Bulk ingest with documented partial-success semantics: a malformed item is
     * reported as a per-item failure while the rest of the batch is still processed.
     * Deliberately no bean-validation cascade ({@code @Valid}) on the list elements —
     * that fails the whole request at the web layer before the per-item loop runs.
     * Each item is validated inside {@link EvidenceIngestionService#ingestBulk} via
     * the same {@code requireField} checks as a single ingest, with failures collected
     * into the response's {@code errors} list.
     */
    @PostMapping("/bulk")
    public BulkIngestResponse bulk(@RequestBody List<IngestRequest> items) {
        return ingestion.ingestBulk(items);
    }

    /**
     * UC02 bulk file upload: one batch (a BULK scheduler run, id returned as {@code batchId}) of files under the
     * given app/framework/control. Role (APP / ADMIN) and header hygiene are enforced by SchedulerAccessPolicy.
     * Batch-level problems (missing or unsafe metadata, no files) are a clear 400; per-file problems (type, size,
     * malware signature, hash mismatch, storage failure) are reported per file while the rest of the batch is
     * still processed. A zip is expanded server-side, each entry becoming its own evidence item.
     *
     * <p>{@code checksums} is an optional JSON object {@code {"file.pdf":"<sha256 hex>"}}: when a client supplies
     * the hash it computed, the server rejects the file if the received bytes hash differently.
     * {@code retryOfBatchId} links a re-submission of failed files to the batch they came from.
     */
    @PostMapping(path = "/bulk/upload", consumes = "multipart/form-data")
    public BulkUploadService.BulkUploadResponse bulkUpload(
            @RequestParam(required = false) String applicationSlug,
            @RequestParam(required = false) String framework,
            @RequestParam(required = false) String controlId,
            @RequestParam(defaultValue = "BULK_UPLOAD") String sourceSystem,
            @RequestParam(required = false) String collectedBy,
            @RequestParam(required = false) String technology,
            @RequestParam(required = false) String environment,
            @RequestParam(required = false) String retryOfBatchId,
            @RequestParam(required = false) String checksums,
            @RequestParam(required = false) String collectionCycle,
            @RequestHeader(value = "X-Pramaan-User", required = false) String user,
            @RequestParam(value = "files", required = false) List<MultipartFile> files) {
        List<BulkUploadService.UploadedFile> parts = new ArrayList<>();
        for (MultipartFile file : files == null ? List.<MultipartFile>of() : files) {
            try {
                parts.add(new BulkUploadService.UploadedFile(file.getOriginalFilename(), file.getContentType(),
                        file.getBytes()));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        String uploader = collectedBy != null && !collectedBy.isBlank() ? collectedBy : user;
        return bulkUploads.upload(new BulkUploadService.BatchMeta(applicationSlug, framework, controlId, sourceSystem,
                technology, environment, uploader, retryOfBatchId, parseChecksums(checksums), collectionCycle), parts);
    }

    private Map<String, String> parseChecksums(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            Map<String, String> out = new java.util.LinkedHashMap<>();
            new com.fasterxml.jackson.databind.ObjectMapper().readTree(json).fields()
                    .forEachRemaining(e -> out.put(e.getKey(), e.getValue().asText()));
            return out;
        } catch (IOException | RuntimeException e) {
            throw com.pramaan.backend.common.ApiException.badRequest("checksums must be a JSON object {\"file\":\"sha256\"}");
        }
    }

    // ---- repository reads --------------------------------------------------

    /** Use Case 4 — consolidated evidence dashboard + repository-wide hash integrity. */
    @GetMapping("/dashboard")
    public EvidenceDashboard dashboard() {
        return queries.dashboard();
    }

    @GetMapping
    public PageResponse<EvidenceView> search(
            @RequestParam(required = false) String applicationSlug,
            @RequestParam(required = false) String framework,
            @RequestParam(required = false) String controlId,
            @RequestParam(required = false) String sourceSystem,
            @RequestParam(required = false) String collectedAfter,
            @RequestParam(required = false) String collectedBefore,
            jakarta.servlet.http.HttpServletRequest request,
            @RequestParam(required = false) String technology,
            @RequestParam(required = false) String collectionMethod,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return queries.search(new EvidenceFilter(applicationSlug, framework, controlId, sourceSystem,
                parseInstant(collectedAfter), parseInstant(collectedBefore), joinTags(request.getParameterValues("tag")), page, size),
                new EvidenceQueryService.TagFacets(technology, collectionMethod));
    }

    /** Repeated {@code tag=key:value} parameters are ANDed (read raw: Spring would comma-split a single value). */
    private static String joinTags(String[] tags) {
        return tags == null || tags.length == 0 ? null : String.join(EvidenceSpecs.TAG_SEPARATOR, tags);
    }

    @GetMapping("/{id}")
    public EvidenceView get(@PathVariable UUID id) {
        return queries.get(id);
    }

    @GetMapping("/{id}/versions")
    public List<EvidenceVersionView> versions(@PathVariable UUID id) {
        return queries.versions(id);
    }

    @GetMapping("/{id}/versions/{version}")
    public EvidenceVersionView version(@PathVariable UUID id, @PathVariable int version) {
        return queries.version(id, version);
    }

    // ---- Use Case 13 — lifecycle -----------------------------------------

    /** Download the stored bytes of the latest (or the given) version. */
    @GetMapping("/{id}/content")
    public org.springframework.http.ResponseEntity<byte[]> content(@PathVariable UUID id,
                                                                   @RequestParam(required = false) Integer version) {
        EvidenceQueryService.EvidenceContent c = queries.content(id, version);
        org.springframework.http.MediaType type;
        try {
            type = org.springframework.http.MediaType.parseMediaType(c.contentType());
        } catch (RuntimeException e) {
            type = org.springframework.http.MediaType.APPLICATION_OCTET_STREAM;
        }
        return org.springframework.http.ResponseEntity.ok()
                .contentType(type)
                .header("Content-Disposition", "attachment; filename=\"" + c.filename() + "\"")
                .header("X-Content-Type-Options", "nosniff")
                .body(c.bytes());
    }

    /**
     * FT006 - edit metadata ({title, environment, technology, evidenceType, frameworks}) with a mandatory reason.
     * APP and ADMIN only (SchedulerAccessPolicy); the edit is audited as a METADATA_EDITED event, readable through
     * GET /{id}/lifecycle. Returns the item in the GET /{id} shape (with the resulting lifecycleState).
     */
    @PatchMapping("/{id}/metadata")
    public EvidenceView editMetadata(@PathVariable UUID id,
                                     @RequestBody(required = false) MetadataEditRequest req,
                                     @RequestHeader(value = "X-Pramaan-User", required = false) String user,
                                     @RequestHeader(value = "X-Pramaan-Role", required = false) String role) {
        if (req == null) {
            throw com.pramaan.backend.common.ApiException.badRequest("body {\"changes\":{...},\"reason\":\"...\"} is required");
        }
        ingestion.updateMetadata(id, req.changes(), req.reason(), user, role);
        return queries.get(id);
    }

    @GetMapping("/{id}/lifecycle")
    public EvidenceLifecycleView lifecycle(@PathVariable UUID id) {
        return lifecycle.get(id);
    }

    /**
     * RBAC — identity is simulated (no login) via {@code X-User-Role}, required for
     * SUBMIT / APPROVE / REJECT; {@code X-User-Framework} is optional, for a scoped
     * role to declare its framework (checked against the role's own scope).
     */
    @PostMapping("/{id}/lifecycle")
    public EvidenceLifecycleView transition(@PathVariable UUID id,
                                            @RequestBody LifecycleTransitionRequest req,
                                            @RequestHeader(value = "X-User-Role", required = false) String userRole,
                                            @RequestHeader(value = "X-User-Framework", required = false)
                                            String userFramework) {
        return lifecycle.transition(id, req, userRole, userFramework);
    }

    @GetMapping("/{id}/verify")
    public IntegrityReport verify(@PathVariable UUID id,
                                  @RequestParam(required = false) Integer version) {
        return queries.verify(id, version);
    }

    /** Persisted integrity verification of one version: state, time and actor are stored; content and hash never change. */
    @PostMapping("/{id}/integrity/verify")
    public IntegrityVerificationService.Verification verifyIntegrity(
            @PathVariable UUID id, @RequestParam(required = false) Integer version,
            @RequestHeader(value = "X-Pramaan-User", required = false) String user) {
        return integrity.verify(id, version, user);
    }

    /** Bounded verification of the current version of every record; one run at a time (409 otherwise). */
    @PostMapping("/integrity/verify-all")
    public IntegrityVerificationService.VerifyAllResult verifyAllIntegrity(
            @RequestHeader(value = "X-Pramaan-User", required = false) String user) {
        return integrity.verifyAll(user);
    }

    // ---- UC03 — associate held evidence with an additional framework (reuse) ----

    @PostMapping("/{id}/frameworks")
    public EvidenceView addFramework(@PathVariable UUID id, @RequestBody Map<String, String> body) {
        return ingestion.addFrameworkMapping(id, body.get("framework"));
    }

    @GetMapping("/query/{name}")
    public DeterministicQueryResult query(
            @PathVariable String name,
            @RequestParam(required = false) String applicationSlug,
            @RequestParam(required = false) String framework,
            @RequestParam(required = false) String controlId,
            @RequestParam(required = false) String sourceSystem) {
        return queries.run(name, new EvidenceFilter(applicationSlug, framework, controlId, sourceSystem,
                null, null, null, 0, 5000));
    }

    private static Instant parseInstant(String v) {
        if (v == null || v.isBlank()) {
            return null;
        }
        try {
            return Instant.parse(v.trim());
        } catch (RuntimeException e) {
            throw com.pramaan.backend.common.ApiException.badRequest(
                    "expected ISO-8601 instant (e.g. 2026-01-31T00:00:00Z), got: " + v);
        }
    }
}
