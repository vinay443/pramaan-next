package com.pramaan.backend.rc;

import com.pramaan.backend.evidence.domain.EvidenceRecord;
import com.pramaan.backend.evidence.repo.EvidenceRecordRepository;
import com.pramaan.backend.rc.RcCatalogue.RcDef;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Reusable-control rows for the Evidence Dashboard: persisted evidence + persisted assessments only. */
@Service
public class RcDashboardService {

    public record FrameworkTag(String code, String mappingStrength, boolean authoritative, String mappingSource,
                               String validationStatus) {}

    public record Row(String evidenceId, String evidenceName, String source, String applicationSlug, String environment,
                      List<FrameworkTag> frameworks, String rcId, String reusableControl, String expectedResult,
                      String actualResult, String implementationStatus, String assessmentReason, String ruleId,
                      Instant collectionTime, Instant assessedAt, String auditorStatus, String sha256, int version,
                      boolean mock, boolean productionEvidence, String integrityState, Instant integrityCheckedAt,
                      boolean integrityFlagged, boolean metadataComplete, List<String> missingMetadata) {}

    public record Dashboard(int total, List<Row> rows, List<String> applications, List<String> frameworks,
                            List<String> reusableControls, List<String> statuses, boolean mock,
                            boolean productionEvidence, String demoLabel, String mappingLabel) {}

    private final AssessmentRepository assessments;
    private final MappingRepository mappings;
    private final EvidenceRecordRepository records;
    private final RcCatalogue catalogue;

    public RcDashboardService(AssessmentRepository assessments, MappingRepository mappings,
                              EvidenceRecordRepository records, RcCatalogue catalogue) {
        this.assessments = assessments;
        this.mappings = mappings;
        this.records = records;
        this.catalogue = catalogue;
    }

    @Transactional(readOnly = true)
    public Dashboard dashboard(String application, String framework, String rcId, String status) {
        Map<String, RcDef> rcs = catalogue.reusableControls().stream()
                .collect(Collectors.toMap(RcDef::rcId, r -> r, (a, b) -> a, LinkedHashMap::new));
        Map<String, List<FrameworkTag>> tags = new LinkedHashMap<>();
        for (FrameworkRcMapping m : mappings.findAll()) {
            tags.computeIfAbsent(m.getRcId(), k -> new ArrayList<>()).add(new FrameworkTag(m.getFrameworkCode(),
                    m.getMappingStrength(), m.isAuthoritative(), m.getMappingSource(), m.getValidationStatus()));
        }
        tags.values().forEach(l -> l.sort((a, b) -> a.code().compareTo(b.code())));

        List<Row> rows = new ArrayList<>();
        for (RcAssessment a : assessments.findAllByOrderByApplicationSlugAscRcIdAscRequirementKeyAsc()) {
            List<FrameworkTag> fws = tags.getOrDefault(a.getRcId(), List.of());
            if (!matches(application, a.getApplicationSlug()) || !matches(rcId, a.getRcId())
                    || !matches(status, a.getResult().name())
                    || (framework != null && !framework.isBlank()
                            && fws.stream().noneMatch(f -> f.code().equalsIgnoreCase(framework.trim())))) {
                continue;
            }
            EvidenceRecord ev = a.getEvidenceIds() == null || a.getEvidenceIds().isBlank() ? null
                    : records.findById(UUID.fromString(a.getEvidenceIds().split(",")[0].trim())).orElse(null);
            RcDef rc = rcs.get(a.getRcId());
            rows.add(new Row(ev == null ? null : ev.getId().toString(), ev == null ? null : ev.getTitle(), sourceOf(ev),
                    a.getApplicationSlug(), a.getEnvironment(), fws, a.getRcId(), rc == null ? null : rc.name(),
                    a.getExpectedCriteria(), a.getActualValue(), a.getResult().name(), a.getReason(), a.getRuleId(),
                    ev == null ? null : ev.getLatestCollectedAt(), a.getEvaluatedAt(),
                    ev == null ? "NO_EVIDENCE" : ev.getLifecycleState().name(), ev == null ? null : ev.getLatestSha256(),
                    ev == null ? 0 : ev.getCurrentVersion(), a.isMock(), a.isProductionEvidence(),
                    ev == null || ev.latestVersion() == null ? "NOT_VERIFIED" : ev.latestVersion().getIntegrityState().name(),
                    ev == null || ev.latestVersion() == null ? null : ev.latestVersion().getIntegrityCheckedAt(),
                    ev != null && ev.isIntegrityFlagged(),
                    ev != null && com.pramaan.backend.evidence.MetadataCompleteness.evaluate(ev).complete(),
                    ev == null ? List.of("evidence") : com.pramaan.backend.evidence.MetadataCompleteness.evaluate(ev).missing()));
        }
        return new Dashboard(rows.size(), rows,
                new TreeSet<>(assessments.findAll().stream().map(RcAssessment::getApplicationSlug).toList())
                        .stream().toList(),
                new TreeSet<>(mappings.findAll().stream().map(FrameworkRcMapping::getFrameworkCode).toList())
                        .stream().toList(),
                rcs.keySet().stream().toList(),
                java.util.Arrays.stream(RcAssessment.Result.values()).map(Enum::name).toList(),
                true, false, RcCatalogue.DEMO_LABEL,
                "DEMO mapping – UNASSESSED, not authoritative, pending internal validation");
    }

    /** The evidence source label: the item's own source tag (SHAREPOINT_MOCK) or else its source system. */
    private static String sourceOf(EvidenceRecord ev) {
        if (ev == null) {
            return null;
        }
        return ev.getTags().stream().filter(t -> "source".equals(t.getTagKey()))
                .map(t -> t.getTagValue()).filter(v -> v != null && !v.isBlank()).findFirst()
                .orElse(ev.getSourceSystem());
    }

    private static boolean matches(String filter, String value) {
        return filter == null || filter.isBlank() || filter.trim().equalsIgnoreCase(value);
    }
}
