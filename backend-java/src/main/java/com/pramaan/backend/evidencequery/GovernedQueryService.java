package com.pramaan.backend.evidencequery;

import com.pramaan.backend.common.ApiException;
import com.pramaan.backend.evidence.EvidenceQueryService;
import com.pramaan.backend.evidence.EvidenceQueryService.EvidenceFilter;
import com.pramaan.backend.evidence.domain.EvidenceRecord;
import com.pramaan.backend.evidence.domain.EvidenceTag;
import com.pramaan.backend.evidence.domain.EvidenceVersion;
import com.pramaan.backend.evidence.repo.EvidenceRecordRepository;
import com.pramaan.backend.evidencequery.EvidenceQueryDtos.AskResponse;
import com.pramaan.backend.evidencequery.EvidenceQueryDtos.Example;
import com.pramaan.backend.evidencequery.EvidenceQueryDtos.QueryRow;
import com.pramaan.backend.evidencequery.IntentCatalogue.IntentDef;
import com.pramaan.backend.evidencequery.IntentExtractor.Extraction;
import com.pramaan.backend.evidencequery.IntentExtractor.Period;
import com.pramaan.backend.rc.AssessmentRepository;
import com.pramaan.backend.rc.FrameworkRcMapping;
import com.pramaan.backend.rc.MappingRepository;
import com.pramaan.backend.rc.RcAssessment;
import com.pramaan.backend.rc.RcCatalogue;
import com.pramaan.backend.rc.ReusableControl;
import com.pramaan.backend.rc.ReusableControlRepository;
import com.pramaan.backend.security.SecurityEvent.Type;
import com.pramaan.backend.security.SecurityEventService;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Governed evidence querying. A question is turned into a catalogue intent + slots by an {@link IntentExtractor}; the
 * intent then runs a FIXED read over persisted ECS data (evidence, versions, tags, RC mappings, rc_assessment,
 * lifecycle state) through repository / specification queries. It never runs predefined queries, collectors, shell
 * or SQL, and nothing a model could say reaches a query. The answer is a template over the rows found.
 */
@Service
@Transactional(readOnly = true)
public class GovernedQueryService {

    static final String BASIC_GAP_NOTE = "Basic gap check — full completeness detection is a later capability.";

    private final IntentExtractor extractor;
    private final IntentCatalogue catalogue;
    private final EvidenceQueryService evidenceQueries;
    private final EvidenceRecordRepository records;
    private final AssessmentRepository assessments;
    private final MappingRepository mappings;
    private final ReusableControlRepository controls;
    private final RcCatalogue rcCatalogue;
    private final SecurityEventService security;
    private final int maxRows;

    public GovernedQueryService(IntentExtractor extractor, IntentCatalogue catalogue,
                                EvidenceQueryService evidenceQueries, EvidenceRecordRepository records,
                                AssessmentRepository assessments, MappingRepository mappings,
                                ReusableControlRepository controls, RcCatalogue rcCatalogue,
                                SecurityEventService security,
                                @Value("${pramaan.evidence-query.max-rows:50}") int maxRows) {
        this.extractor = extractor;
        this.catalogue = catalogue;
        this.evidenceQueries = evidenceQueries;
        this.records = records;
        this.assessments = assessments;
        this.mappings = mappings;
        this.controls = controls;
        this.rcCatalogue = rcCatalogue;
        this.security = security;
        this.maxRows = Math.max(1, maxRows);
    }

    public List<Example> examples() {
        List<Example> out = new ArrayList<>();
        for (IntentDef i : catalogue.intents()) {
            for (String q : i.examples()) {
                out.add(new Example(i.id(), i.title(), q));
            }
        }
        return out;
    }

    public AskResponse ask(String question) {
        if (question == null || question.isBlank()) {
            throw ApiException.badRequest("question is required");
        }
        if (question.length() > 500) {
            throw ApiException.badRequest("question is limited to 500 characters");
        }
        Extraction x = extractor.extract(question);
        // the audit trail keeps the question and the chosen intent, never any answer content
        security.record(Type.EVIDENCE_QUERY, "intent=" + (x.intent() == null ? "UNSUPPORTED" : x.intent())
                + "; question=" + question.trim());
        if (x.intent() == null) {
            return unsupported(question, x);
        }
        IntentDef intent = catalogue.require(x.intent());
        Ctx ctx = new Ctx();
        List<QueryRow> all = switch (intent.id()) {
            case "COMMON_RCS_BETWEEN_FRAMEWORKS" -> commonControls(x.slots(), ctx);
            case "INTEGRITY_ISSUES" -> integrity(x.slots(), ctx);
            case "CONTROLS_BY_AUDITOR_STATUS" -> controlsByAssessment(x.slots(), ctx, false);
            case "CONTROLS_BY_STATUS" -> controlsByAssessment(x.slots(), ctx, true);
            case "MISSING_EVIDENCE" -> missingEvidence(x.slots(), ctx);
            case "EVIDENCE_BY_APP_FRAMEWORK", "EVIDENCE_BY_FRAMEWORK_PERIOD" -> evidence(x.slots(), ctx);
            default -> throw new IllegalStateException("intent without a handler: " + intent.id());
        };
        all.sort(Comparator.comparing((QueryRow r) -> nz(r.application())).thenComparing(r -> nz(r.rcId()))
                .thenComparing(r -> nz(r.evidenceId())));
        boolean truncated = all.size() > maxRows;
        List<QueryRow> rows = truncated ? new ArrayList<>(all.subList(0, maxRows)) : all;
        String answer = answer(intent, x.slots(), all, ctx);
        StringBuilder note = new StringBuilder(intent.note() == null ? "" : intent.note());
        if (all.stream().anyMatch(QueryRow::mock)) {
            append(note, "Includes " + RcCatalogue.DEMO_LABEL + ".");
        }
        if (rows.stream().anyMatch(r -> r.mappingLabel() != null)) {
            append(note, "Framework mappings shown are DEMO mappings, pending internal validation.");
        }
        return new AskResponse(question.trim(), true, intent.id(), intent.title(), x.slots(), answer, all.size(),
                truncated, rows, List.of(), List.of(), List.of(), note.toString(), true, RcCatalogue.DEMO_LABEL);
    }

    private AskResponse unsupported(String question, Extraction x) {
        StringBuilder text = new StringBuilder(x.reason() == null ? "That question is not supported." : x.reason());
        if (!x.unknownNames().isEmpty() && (x.reason() == null || !x.reason().startsWith("Not recognised"))) {
            text.append(" Not recognised: ").append(String.join(", ", x.unknownNames())).append('.');
        }
        text.append(" Try one of the example questions.");
        List<String> examples = catalogue.intents().stream().flatMap(i -> i.examples().stream().limit(1)).toList();
        return new AskResponse(question.trim(), false, null, null, x.slots(), text.toString(), 0, false, List.of(),
                x.unknownNames(), x.candidates(), examples, "", true, RcCatalogue.DEMO_LABEL);
    }

    // ---- per-request lookups (loaded once per question) -----------------------------------------------------------

    private final class Ctx {
        /** Missing-evidence check without an environment: environment -> number of reusable controls with no evidence. */
        final Map<String, Integer> missingByEnvironment = new LinkedHashMap<>();
        final Map<String, ReusableControl> rcs = controls.findAllByOrderByRcIdAsc().stream()
                .collect(Collectors.toMap(ReusableControl::getRcId, r -> r, (a, b) -> a, LinkedHashMap::new));
        final Map<String, List<FrameworkRcMapping>> byRc = mappings.findAll().stream()
                .collect(Collectors.groupingBy(FrameworkRcMapping::getRcId, LinkedHashMap::new, Collectors.toList()));

        List<String> frameworksOf(String rcId) {
            return byRc.getOrDefault(rcId, List.of()).stream().map(FrameworkRcMapping::getFrameworkCode).sorted().toList();
        }

        String mappingLabel(String rcId) {
            return byRc.getOrDefault(rcId, List.of()).stream()
                    .anyMatch(m -> FrameworkRcMapping.SOURCE_DEMO.equals(m.getMappingSource()))
                    ? "DEMO mapping – UNASSESSED, not authoritative, pending internal validation" : null;
        }
    }

    // ---- intents --------------------------------------------------------------------------------------------------

    private List<QueryRow> evidence(Map<String, Object> s, Ctx ctx) {
        String fw = str(s, "framework");
        return candidates(s, true).stream()
                .filter(r -> fw == null || frameworksOf(r, ctx).contains(fw))
                .filter(r -> matchesEnv(r, str(s, "environment")))
                .filter(r -> str(s, "rc") == null || str(s, "rc").equals(r.getControlId()))
                .map(r -> row(r, null, ctx)).collect(Collectors.toCollection(ArrayList::new));
    }

    private List<QueryRow> integrity(Map<String, Object> s, Ctx ctx) {
        String state = str(s, "integrityState");
        return candidates(s, false).stream()
                .filter(r -> r.latestVersion() != null && r.latestVersion().getIntegrityState().name().equals(state))
                .filter(r -> matchesEnv(r, str(s, "environment")))
                .map(r -> row(r, null, ctx)).collect(Collectors.toCollection(ArrayList::new));
    }

    /** Controls (RC assessments) by implementation status, or by the auditor status of the evidence behind them. */
    private List<QueryRow> controlsByAssessment(Map<String, Object> s, Ctx ctx, boolean byImplementation) {
        List<QueryRow> out = new ArrayList<>();
        for (RcAssessment a : assessments.findAllByOrderByApplicationSlugAscRcIdAscRequirementKeyAsc()) {
            if (byImplementation && !a.getResult().name().equals(str(s, "implementationStatus"))) continue;
            if (str(s, "application") != null && !str(s, "application").equals(a.getApplicationSlug())) continue;
            if (str(s, "environment") != null && !str(s, "environment").equalsIgnoreCase(a.getEnvironment())) continue;
            if (str(s, "rc") != null && !str(s, "rc").equals(a.getRcId())) continue;
            if (str(s, "framework") != null && !ctx.frameworksOf(a.getRcId()).contains(str(s, "framework"))) continue;
            EvidenceRecord ev = firstEvidence(a);
            if (!byImplementation && (ev == null || !ev.getLifecycleState().name().equals(str(s, "auditorStatus")))) continue;
            if (str(s, "source") != null && (ev == null || !sourceMatches(ev, str(s, "source")))) continue;
            if (!inPeriod(ev, (Period) s.get("period"))) continue;
            out.add(ev != null ? row(ev, a, ctx) : assessmentOnlyRow(a, ctx));
        }
        return out;
    }

    /** Basic gap check: reusable controls with no evidence for the application (and environment, when given). */
    private List<QueryRow> missingEvidence(Map<String, Object> s, Ctx ctx) {
        String app = str(s, "application");
        String requestedEnv = str(s, "environment");
        String fw = str(s, "framework");
        List<ReusableControl> rcsToCheck = ctx.rcs.values().stream()
                .filter(rc -> fw == null || ctx.frameworksOf(rc.getRcId()).contains(fw)).toList();
        Map<String, List<EvidenceRecord>> evidenceByRc = new LinkedHashMap<>();
        for (ReusableControl rc : rcsToCheck) {
            evidenceByRc.put(rc.getRcId(), records.findByControlId(rc.getRcId()));
        }
        // Environment given: check just that one. Not given: check every environment that holds reusable-control
        // evidence, so a gap in UAT is never hidden by a complete DEMO. No environment known at all: one check.
        List<String> envs = new ArrayList<>();
        if (requestedEnv != null) {
            envs.add(requestedEnv);
        } else {
            java.util.TreeSet<String> seen = new java.util.TreeSet<>();
            evidenceByRc.values().forEach(l -> l.forEach(r -> {
                if (envOf(r) != null) seen.add(envOf(r));
            }));
            envs.addAll(seen);
            if (envs.isEmpty()) {
                envs.add(null);
            }
        }
        List<QueryRow> out = new ArrayList<>();
        for (String env : envs) {
            int missing = 0;
            for (ReusableControl rc : rcsToCheck) {
                boolean has = evidenceByRc.get(rc.getRcId()).stream()
                        .anyMatch(r -> r.getApplicationSlug().equals(app) && matchesEnv(r, env));
                if (!has) {
                    missing++;
                    out.add(new QueryRow(null, null, app, env, rc.getRcId(), rc.getName(),
                            ctx.frameworksOf(rc.getRcId()), null, null, null, null, null, null, false, false,
                            ctx.mappingLabel(rc.getRcId()),
                            "no evidence collected for this application" + (env == null ? "" : " in " + env)));
                }
            }
            if (requestedEnv == null && env != null) {
                ctx.missingByEnvironment.put(env, missing);
            }
        }
        return out;
    }

    private List<QueryRow> commonControls(Map<String, Object> s, Ctx ctx) {
        @SuppressWarnings("unchecked")
        List<String> pair = (List<String>) s.get("frameworkPair");
        List<String> a = mappings.findByFrameworkCodeOrderByRcIdAsc(pair.get(0)).stream()
                .map(FrameworkRcMapping::getRcId).toList();
        List<String> b = mappings.findByFrameworkCodeOrderByRcIdAsc(pair.get(1)).stream()
                .map(FrameworkRcMapping::getRcId).toList();
        List<QueryRow> out = new ArrayList<>();
        for (String rcId : a) {
            if (b.contains(rcId) && ctx.rcs.containsKey(rcId)) {
                out.add(new QueryRow(null, null, null, null, rcId, ctx.rcs.get(rcId).getName(),
                        ctx.frameworksOf(rcId), null, null, null, null, null, null, false, false,
                        ctx.mappingLabel(rcId), "mapped to both " + pair.get(0) + " and " + pair.get(1)));
            }
        }
        return out;
    }

    // ---- row building ---------------------------------------------------------------------------------------------

    /** Evidence selected by the parameterised evidence specification; the period filter is part of the query. */
    private List<EvidenceRecord> candidates(Map<String, Object> s, boolean usePeriod) {
        Period p = usePeriod ? (Period) s.get("period") : null;
        List<EvidenceRecord> found = evidenceQueries.recordsMatching(new EvidenceFilter(str(s, "application"), null,
                null, null, p == null ? null : p.from(), p == null ? null : p.to(), null, 0, 100_000));
        String source = str(s, "source");
        return source == null ? found : found.stream().filter(r -> sourceMatches(r, source)).toList();
    }

    private EvidenceRecord firstEvidence(RcAssessment a) {
        if (a.getEvidenceIds() == null || a.getEvidenceIds().isBlank()) {
            return null;
        }
        return records.findById(UUID.fromString(a.getEvidenceIds().split(",")[0].trim())).orElse(null);
    }

    private QueryRow row(EvidenceRecord r, RcAssessment assessment, Ctx ctx) {
        String env = envOf(r);
        RcAssessment a = assessment;
        if (a == null && ctx.rcs.containsKey(r.getControlId())) {
            a = rcCatalogue.ruleForRc(r.getControlId())
                    .flatMap(rule -> assessments.findByApplicationSlugAndEnvironmentAndRequirementKey(
                            r.getApplicationSlug(), env == null ? "UNSPECIFIED" : env, rule.requirementKey()))
                    .orElse(null);
        }
        EvidenceVersion v = r.latestVersion();
        boolean rc = ctx.rcs.containsKey(r.getControlId());
        return new QueryRow(r.getId().toString(), r.getCurrentVersion(), r.getApplicationSlug(), env,
                rc ? r.getControlId() : null, rc ? ctx.rcs.get(r.getControlId()).getName() : null,
                frameworksOf(r, ctx), sourceLabel(r), r.getLatestCollectedAt(), r.getLatestSha256(),
                a == null ? null : a.getResult().name(), r.getLifecycleState().name(),
                v == null ? null : v.getIntegrityState().name(), isMock(r), false,
                rc ? ctx.mappingLabel(r.getControlId()) : null, null);
    }

    private QueryRow assessmentOnlyRow(RcAssessment a, Ctx ctx) {
        return new QueryRow(null, null, a.getApplicationSlug(), a.getEnvironment(), a.getRcId(),
                ctx.rcs.containsKey(a.getRcId()) ? ctx.rcs.get(a.getRcId()).getName() : null,
                ctx.frameworksOf(a.getRcId()), null, null, null, a.getResult().name(), null, null, a.isMock(),
                a.isProductionEvidence(), ctx.mappingLabel(a.getRcId()), "assessment without a stored evidence record");
    }

    private List<String> frameworksOf(EvidenceRecord r, Ctx ctx) {
        if (ctx.rcs.containsKey(r.getControlId())) {
            return ctx.frameworksOf(r.getControlId());
        }
        String tag = tag(r, "frameworks");
        List<String> out = new ArrayList<>();
        if (tag != null) {
            for (String f : tag.split(",")) {
                if (!f.isBlank()) out.add(f.trim().toUpperCase(Locale.ROOT));
            }
        }
        if (!out.contains(r.getFramework().toUpperCase(Locale.ROOT))) {
            out.add(0, r.getFramework().toUpperCase(Locale.ROOT));
        }
        return out;
    }

    private static boolean inPeriod(EvidenceRecord r, Period p) {
        if (p == null) return true;
        if (r == null || r.getLatestCollectedAt() == null) return false;
        return (p.from() == null || !r.getLatestCollectedAt().isBefore(p.from()))
                && (p.to() == null || r.getLatestCollectedAt().isBefore(p.to()));
    }

    private static boolean matchesEnv(EvidenceRecord r, String env) {
        return env == null || env.equalsIgnoreCase(envOf(r));
    }

    private static boolean sourceMatches(EvidenceRecord r, String source) {
        return r.getSourceSystem().equalsIgnoreCase(source) || sourceLabel(r).toUpperCase(Locale.ROOT).startsWith(source);
    }

    private static String envOf(EvidenceRecord r) {
        String t = tag(r, "environment");
        if (t != null) return t.trim().toUpperCase(Locale.ROOT);
        EvidenceVersion v = r.latestVersion();
        String m = v == null ? null : v.getMetadata().get("environment");
        return m == null || m.isBlank() ? null : m.trim().toUpperCase(Locale.ROOT);
    }

    private static String sourceLabel(EvidenceRecord r) {
        String t = tag(r, "source");
        return t != null ? t : r.getSourceSystem();
    }

    private static boolean isMock(EvidenceRecord r) {
        EvidenceVersion v = r.latestVersion();
        return "true".equalsIgnoreCase(tag(r, "mock")) || (v != null && "true".equalsIgnoreCase(v.getMetadata().get("mock")));
    }

    private static String tag(EvidenceRecord r, String key) {
        return r.getTags().stream().filter(t -> key.equals(t.getTagKey())).map(EvidenceTag::getTagValue)
                .filter(x -> x != null && !x.isBlank()).findFirst().orElse(null);
    }

    // ---- answer ---------------------------------------------------------------------------------------------------

    private String answer(IntentDef intent, Map<String, Object> s, List<QueryRow> all, Ctx ctx) {
        String template = all.isEmpty() ? intent.empty() : intent.answer();
        @SuppressWarnings("unchecked")
        List<String> pair = (List<String>) s.get("frameworkPair");
        String text = template
                .replace("{count}", String.valueOf(all.size()))
                .replace("{filters}", filters(s))
                .replace("{frameworks}", pair == null ? "" : pair.get(0) + " and " + pair.get(1))
                .replace("{implementationStatus}", String.valueOf(s.getOrDefault("implementationStatus", "")))
                .replace("{auditorStatus}", String.valueOf(s.getOrDefault("auditorStatus", "")))
                .replace("{integrityState}", String.valueOf(s.getOrDefault("integrityState", "")));
        if (!ctx.missingByEnvironment.isEmpty()) {
            text += " Per environment: " + ctx.missingByEnvironment.entrySet().stream()
                    .map(e -> e.getKey() + ": " + e.getValue() + " missing").collect(Collectors.joining("; ")) + ".";
        }
        Map<String, Long> byStatus = all.stream().map(QueryRow::implementationStatus).filter(Objects::nonNull)
                .collect(Collectors.groupingBy(x -> x, java.util.TreeMap::new, Collectors.counting()));
        if (!all.isEmpty() && !byStatus.isEmpty()) {
            text += " Implementation status: " + byStatus.entrySet().stream()
                    .map(e -> e.getKey() + " " + e.getValue()).collect(Collectors.joining(", ")) + ".";
        }
        if (all.size() > maxRows) {
            text += " Showing the first " + maxRows + ".";
        }
        return text;
    }

    private static String filters(Map<String, Object> s) {
        List<String> parts = new ArrayList<>();
        if (s.get("application") != null) parts.add("application " + s.get("application"));
        if (s.get("environment") != null) parts.add("environment " + s.get("environment"));
        if (s.get("framework") != null && s.get("frameworkPair") == null) parts.add("framework " + s.get("framework"));
        if (s.get("rc") != null) parts.add("reusable control " + s.get("rc"));
        if (s.get("source") != null) parts.add("source " + s.get("source"));
        if (s.get("period") instanceof Period p) parts.add("collected " + p.label());
        return parts.isEmpty() ? "" : " (" + String.join(", ", parts) + ")";
    }

    private static String str(Map<String, Object> s, String key) {
        Object v = s.get(key);
        return v instanceof String x ? x : null;
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    private static void append(StringBuilder sb, String more) {
        if (sb.length() > 0) sb.append(' ');
        sb.append(more);
    }
}
