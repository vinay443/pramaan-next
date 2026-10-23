package com.pramaan.backend.rc;

import com.pramaan.backend.evidence.domain.EvidenceRecord;
import com.pramaan.backend.evidence.repo.EvidenceRecordRepository;
import com.pramaan.backend.rc.RcAssessment.Result;
import com.pramaan.backend.rc.RcCatalogue.RcDef;
import com.pramaan.backend.rc.RcCatalogue.Rule;
import com.pramaan.backend.rc.RcDtos.AssessmentOverview;
import com.pramaan.backend.rc.RcDtos.AssessmentRow;
import com.pramaan.backend.rc.RcDtos.AssessmentSummary;
import com.pramaan.backend.rc.RcDtos.EvaluateResult;
import com.pramaan.backend.rc.RcDtos.FrameworkImplication;
import com.pramaan.backend.rc.RcDtos.RcAssessmentView;
import com.pramaan.backend.storage.ObjectStore;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * System assessment of reusable controls. For each (application, requirement) it reads the latest collected
 * evidence, applies the deterministic rule from {@link RcCatalogue} through {@link RcRuleEngine} and upserts one
 * {@link RcAssessment}. The RC result is an aggregate of its requirements. The auditor status is the evidence
 * lifecycle state, read live and never written here, so an auditor decision stays separate from this assessment.
 */
@Service
public class RcAssessmentService {

    /** Worst result wins: a failed requirement fails the RC; then undeterminable; then missing evidence. */
    private static final List<Result> SEVERITY = List.of(Result.NOT_IMPLEMENTED, Result.UNABLE_TO_DETERMINE,
            Result.INSUFFICIENT_EVIDENCE, Result.IMPLEMENTED);

    static final String DOCUMENT_REASON = "document evidence requires auditor review";

    static final String NOT_ASSERTED_NOTE =
            "RC result is not a statement about this framework: the mapping is a demo mapping pending internal "
                    + "validation, so framework compliance is not asserted";

    private final RcCatalogue catalogue;
    private final RcRuleEngine engine;
    private final AssessmentRepository assessments;
    private final MappingRepository mappings;
    private final EvidenceRecordRepository records;
    private final ObjectStore objectStore;
    private final Clock clock;

    public RcAssessmentService(RcCatalogue catalogue, RcRuleEngine engine, AssessmentRepository assessments,
                               MappingRepository mappings, EvidenceRecordRepository records, ObjectStore objectStore,
                               Clock clock) {
        this.catalogue = catalogue;
        this.engine = engine;
        this.assessments = assessments;
        this.mappings = mappings;
        this.records = records;
        this.objectStore = objectStore;
        this.clock = clock;
    }

    /**
     * Assess the evidence record behind an RC requirement. Called from the ingestion path (so a new version is
     * assessed in the same transaction) and by {@link #reassessAll()}. Records that are not RC evidence are ignored.
     */
    @Transactional
    public void assessIfRc(EvidenceRecord record) {
        Rule rule = catalogue.ruleForRc(record.getControlId()).orElse(null);
        if (rule == null) {
            return;
        }
        assess(record, rule, clock.instant());
    }

    /** Deterministically re-evaluate every stored RC evidence record against the current rules. */
    @Transactional
    public EvaluateResult reassessAll() {
        Instant now = clock.instant();
        int written = 0;
        java.util.Set<String> apps = new java.util.TreeSet<>();
        for (Rule rule : catalogue.rules()) {
            for (EvidenceRecord r : records.findByControlId(rule.rc().rcId())) {
                assess(r, rule, now);
                apps.add(r.getApplicationSlug());
                written++;
            }
        }
        return new EvaluateResult(apps.size(), written, now, RcCatalogue.DEMO_LABEL);
    }

    private void assess(EvidenceRecord record, Rule rule, Instant now) {
        var latest = record.latestVersion();
        String contentType = latest == null ? null : latest.getContentType();
        // structured (JSON) evidence goes through the rule engine; a document (pdf, docx, txt...) cannot be judged by a rule
        var verdict = contentType != null && contentType.toLowerCase().contains("json")
                ? engine.evaluate(rule.requirement(), latestContent(record))
                : new RcRuleEngine.Verdict(Result.UNABLE_TO_DETERMINE, "document: " + contentType, DOCUMENT_REASON);
        String slug = record.getApplicationSlug();
        String env = environmentOf(record);
        RcAssessment row = assessments
                .findByApplicationSlugAndEnvironmentAndRequirementKey(slug, env, rule.requirementKey())
                .orElseGet(() -> new RcAssessment(slug, rule.rc().rcId(), rule.requirementKey()));
        row.record(rule.ruleId(), verdict.result(), rule.requirement().expectedText(), verdict.actualValue(),
                verdict.reason(), record.getId().toString(), env, now);
        assessments.save(row);
    }

    private static String environmentOf(EvidenceRecord record) {
        return record.getTags().stream().filter(t -> "environment".equals(t.getTagKey()))
                .map(t -> t.getTagValue()).filter(v -> v != null && !v.isBlank())
                .map(v -> v.trim().toUpperCase()).findFirst().orElse("UNSPECIFIED");
    }

    private String latestContent(EvidenceRecord record) {
        var latest = record.latestVersion();
        if (latest == null) {
            return null;
        }
        return objectStore.get(latest.getObjectKey()).map(b -> new String(b, StandardCharsets.UTF_8)).orElse(null);
    }

    /** RC-level views, optionally narrowed to one application / RC / result. */
    @Transactional(readOnly = true)
    public List<RcAssessmentView> list(String applicationSlug, String rcId, String result) {
        List<RcAssessment> rows = applicationSlug != null && !applicationSlug.isBlank()
                ? assessments.findByApplicationSlugOrderByRcIdAscRequirementKeyAsc(applicationSlug.trim())
                : assessments.findAllByOrderByApplicationSlugAscRcIdAscRequirementKeyAsc();
        Map<String, List<RcAssessment>> grouped = new LinkedHashMap<>();
        for (RcAssessment a : rows) {
            if (rcId != null && !rcId.isBlank() && !a.getRcId().equalsIgnoreCase(rcId.trim())) {
                continue;
            }
            grouped.computeIfAbsent(a.getApplicationSlug() + "|" + a.getRcId() + "|" + a.getEnvironment(),k -> new ArrayList<>()).add(a);
        }
        Map<String, RcDef> rcs = catalogue.reusableControls().stream()
                .collect(Collectors.toMap(RcDef::rcId, r -> r));
        List<RcAssessmentView> out = new ArrayList<>();
        for (List<RcAssessment> group : grouped.values()) {
            RcAssessmentView v = view(group, rcs.get(group.get(0).getRcId()));
            if (result == null || result.isBlank() || v.result().equalsIgnoreCase(result.trim())) {
                out.add(v);
            }
        }
        return out;
    }

    @Transactional(readOnly = true)
    public AssessmentOverview overview() {
        Map<String, Map<String, Integer>> perApp = new LinkedHashMap<>();
        Map<String, Integer> total = emptyCounts();
        for (RcAssessmentView v : list(null, null, null)) {
            perApp.computeIfAbsent(v.applicationSlug(), k -> emptyCounts()).merge(v.result(), 1, Integer::sum);
            total.merge(v.result(), 1, Integer::sum);
        }
        List<AssessmentSummary> apps = perApp.entrySet().stream()
                .map(e -> new AssessmentSummary(e.getKey(), e.getValue().values().stream().mapToInt(i -> i).sum(),
                        e.getValue(), true, false, RcCatalogue.DEMO_LABEL))
                .toList();
        return new AssessmentOverview(apps, total, true, false, RcCatalogue.DEMO_LABEL);
    }

    private static Map<String, Integer> emptyCounts() {
        Map<String, Integer> m = new LinkedHashMap<>();
        for (Result r : Result.values()) {
            m.put(r.name(), 0);
        }
        return m;
    }

    private RcAssessmentView view(List<RcAssessment> group, RcDef rc) {
        RcAssessment first = group.get(0);
        List<AssessmentRow> reqRows = new ArrayList<>();
        Set<String> states = new LinkedHashSet<>();
        EnumMap<Result, Boolean> seen = new EnumMap<>(Result.class);
        Instant latest = null;
        for (RcAssessment a : group) {
            List<String> ids = a.getEvidenceIds() == null || a.getEvidenceIds().isBlank()
                    ? List.of() : Arrays.asList(a.getEvidenceIds().split(","));
            String state = auditorStatus(ids);
            states.add(state);
            seen.put(a.getResult(), true);
            if (latest == null || a.getEvaluatedAt().isAfter(latest)) {
                latest = a.getEvaluatedAt();
            }
            reqRows.add(new AssessmentRow(a.getApplicationSlug(), a.getRcId(), a.getRequirementKey(), a.getRuleId(),
                    a.getResult().name(), a.getExpectedCriteria(), a.getActualValue(), a.getReason(), ids,
                    a.getEvaluatedAt(), state, a.isMock(), a.isProductionEvidence()));
        }
        Result aggregate = SEVERITY.stream().filter(seen::containsKey).findFirst().orElse(Result.IMPLEMENTED);
        String auditor = states.size() == 1 ? states.iterator().next() : "MIXED";
        List<FrameworkImplication> implications = mappings.findByRcIdOrderByFrameworkCodeAsc(first.getRcId()).stream()
                .map(m -> new FrameworkImplication(m.getFrameworkCode(), m.getMappingStrength(), m.isAuthoritative(),
                        m.getMappingSource(), m.getValidationStatus(), false, NOT_ASSERTED_NOTE))
                .toList();
        return new RcAssessmentView(first.getApplicationSlug(), first.getRcId(), rc == null ? null : rc.name(),
                rc == null ? null : rc.domain(), aggregate.name(), auditor, reqRows, implications, latest,
                true, false, RcCatalogue.DEMO_LABEL);
    }

    /** Lifecycle state of the evidence behind a requirement: NO_EVIDENCE, or the state (DRAFT, SUBMITTED, ...). */
    private String auditorStatus(List<String> evidenceIds) {
        if (evidenceIds.isEmpty()) {
            return "NO_EVIDENCE";
        }
        Set<String> states = evidenceIds.stream()
                .map(id -> records.findById(UUID.fromString(id.trim())))
                .flatMap(java.util.Optional::stream)
                .map(r -> r.getLifecycleState().name())
                .collect(Collectors.toCollection(LinkedHashSet::new));
        return states.isEmpty() ? "NO_EVIDENCE" : states.size() == 1 ? states.iterator().next() : "MIXED";
    }

    /** Used by tests / callers that want RC results in a stable order. */
    static Comparator<RcAssessmentView> byAppThenRc() {
        return Comparator.comparing(RcAssessmentView::applicationSlug).thenComparing(RcAssessmentView::rcId);
    }
}
