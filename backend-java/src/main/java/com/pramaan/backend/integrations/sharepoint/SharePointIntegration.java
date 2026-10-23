package com.pramaan.backend.integrations.sharepoint;

import com.pramaan.backend.evidence.EvidenceFileNaming;
import com.pramaan.backend.application.ApplicationEntity;
import com.pramaan.backend.application.ApplicationRepository;
import com.pramaan.backend.evidence.BulkUploadService;
import com.pramaan.backend.integrations.EnterpriseIntegration;
import com.pramaan.backend.evidence.EvidenceFileNaming.Parsed;
import com.pramaan.backend.integrations.sharepoint.SharePointLibraryClient.LibraryFile;
import com.pramaan.backend.rc.RcCatalogue;
import com.pramaan.backend.rc.RcCatalogue.Rule;
import com.pramaan.backend.util.Hashing;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * SHAREPOINT evidence source, driven by a document library ({@link SharePointLibraryClient}; FOLDER mode today).
 * Registered under the unchanged source name {@code SHAREPOINT}, so the scheduler, the source-connection status
 * handling and every existing caller are untouched; the evidence is labelled {@code source=SHAREPOINT_MOCK} and
 * mock / not-production because the library is simulated.
 *
 * <p>Each library file is checked, in order: DRAFT naming convention, application resolves in the application
 * catalogue, RC id is a known reusable control, then the bulk-upload content checks (type, size, empty,
 * executable, malware signature, magic bytes). A file that fails any check is not ingested; it is reported as
 * rejected-with-reason in the run's source summary ({@link #sourceNotes}). Accepted files go through the normal
 * ingestion path (SHA-256 dedup, immutable versions) via the scheduler executor.
 */
public class SharePointIntegration implements EnterpriseIntegration {

    public static final String SOURCE_SYSTEM = "SHAREPOINT";
    public static final String SOURCE_LABEL = "SHAREPOINT_MOCK";

    private final SharePointLibraryClient library;
    private final ApplicationRepository applications;
    private final RcCatalogue rcs;
    private final BulkUploadService validation;
    private final String folder;
    private final String baseUrl;

    public SharePointIntegration(SharePointLibraryClient library, ApplicationRepository applications,
                                 RcCatalogue rcs, BulkUploadService validation, String folder, String baseUrl) {
        this.library = library;
        this.applications = applications;
        this.rcs = rcs;
        this.validation = validation;
        this.folder = folder;
        this.baseUrl = baseUrl;
    }

    @Override
    public String sourceSystem() {
        return SOURCE_SYSTEM;
    }

    @Override
    public boolean mock() {
        return true;
    }

    /** RC-tagged documents are not xlsx bank-catalogue controls, so the scheduler's xlsx guard does not apply. */
    @Override
    public boolean catalogGuarded() {
        return false;
    }

    @Override
    public List<String> frameworkOverride(CollectedEvidence item) {
        return rcs.ruleForRc(item.controlId()).map(r -> r.rc().frameworks()).orElse(null);
    }

    /** A checked library file: either accepted (with its parsed name and bytes) or rejected with a reason. */
    record Inspected(LibraryFile file, Parsed parsed, String applicationSlug, Rule rule, byte[] bytes,
                     String rejection) {
        boolean accepted() {
            return rejection == null;
        }
    }

    Inspected inspect(LibraryFile f) {
        var named = EvidenceFileNaming.parse(f.name());
        if (!named.ok()) {
            return rejected(f, named.problem());
        }
        Parsed p = named.parsed();
        if (!BulkUploadService.ENVIRONMENTS.contains(p.environment())) {
            return rejected(f, "environment '" + p.environment() + "' is not valid; choose one of "
                    + BulkUploadService.ENVIRONMENTS);
        }
        Optional<ApplicationEntity> app = resolve(p.applicationToken());
        if (app.isEmpty()) {
            return rejected(f, "application '" + p.applicationToken() + "' is not in the application catalogue");
        }
        Optional<Rule> rule = rcs.ruleForRc(p.rcId());
        if (rule.isEmpty()) {
            return rejected(f, p.rcId() + " is not a known reusable control");
        }
        byte[] bytes = library.read(f);
        String problem = validation.validateFile(f.name(), bytes);
        if (problem != null) {
            return rejected(f, problem);
        }
        return new Inspected(f, p, app.get().getSlug(), rule.get(), bytes, null);
    }

    private static Inspected rejected(LibraryFile f, String reason) {
        return new Inspected(f, null, null, null, null, reason);
    }

    private Optional<ApplicationEntity> resolve(String token) {
        String want = EvidenceFileNaming.normalize(token);
        return applications.findAll().stream()
                .filter(a -> EvidenceFileNaming.normalize(a.getSlug()).equals(want)
                        || EvidenceFileNaming.normalize(a.getName()).equals(want))
                .findFirst();
    }

    @Override
    public List<CollectedEvidence> collect(CollectionRequest request) {
        List<CollectedEvidence> out = new ArrayList<>();
        for (LibraryFile f : library.listFiles(folder)) {
            Inspected in = inspect(f);
            if (!in.accepted() || !in.applicationSlug().equals(request.applicationSlug())) {
                continue;
            }
            if (request.frameworks() != null && !request.frameworks().isEmpty()
                    && request.frameworks().stream().noneMatch(
                            fw -> in.rule().rc().frameworks().stream().anyMatch(x -> x.equalsIgnoreCase(fw)))) {
                continue;
            }
            out.add(toEvidence(in));
        }
        return out;
    }

    @Override
    public List<String> sourceNotes(List<String> applicationSlugs) {
        if (library.notReadyReason() != null) {
            return List.of(); // collect() already failed the source with the reason
        }
        List<String> notes = new ArrayList<>();
        for (LibraryFile f : library.listFiles(folder)) {
            Inspected in = inspect(f);
            if (!in.accepted()) {
                notes.add(f.path() + ": " + in.rejection());
            }
        }
        return notes;
    }

    private CollectedEvidence toEvidence(Inspected in) {
        Parsed p = in.parsed();
        String ext = p.extension();
        boolean json = "json".equals(ext);
        String contentType = json ? "application/json" : "pdf".equals(ext) ? "application/pdf"
                : "txt".equals(ext) ? "text/plain" : "application/octet-stream";
        Map<String, String> metadata = new LinkedHashMap<>();
        metadata.put("mock", "true");
        metadata.put("productionEvidence", "false");
        metadata.put("label", RcCatalogue.DEMO_LABEL);
        metadata.put("source", SOURCE_LABEL);
        metadata.put("collector", SOURCE_SYSTEM);
        metadata.put("sharepoint.mode", library.mode());
        metadata.put("sharepoint.path", in.file().path());
        metadata.put("sharepoint.fileName", in.file().name());
        metadata.put("sharepoint.modified", in.file().modified().toString());
        metadata.put("system.baseUrl", baseUrl);
        metadata.put("environment", p.environment());
        metadata.put("rcId", p.rcId());
        metadata.put("fileDate", p.date().toString());
        metadata.put("description", p.description());
        metadata.put("namingConvention", "DRAFT (unconfirmed) " + EvidenceFileNaming.CONVENTION);
        metadata.put("digest.short", Hashing.sha256Hex(in.bytes()).substring(0, 12));
        Map<String, String> tags = new LinkedHashMap<>();
        tags.put("source", SOURCE_LABEL);
        tags.put("environment", p.environment());
        tags.put("technology", "sharepoint");
        tags.put("evidenceType", json ? "structured-evidence" : "document");
        tags.put("mock", "true");
        tags.put("productionEvidence", "false");
        return new CollectedEvidence(p.rcId(), in.rule().rc().frameworks().get(0).toUpperCase(Locale.ROOT),
                in.file().name(), p.description(), contentType, in.bytes(),
                in.file().modified().truncatedTo(ChronoUnit.SECONDS), metadata, tags);
    }
}
