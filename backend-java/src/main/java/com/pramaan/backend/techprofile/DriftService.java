package com.pramaan.backend.techprofile;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pramaan.backend.application.ApplicationEntity;
import com.pramaan.backend.application.ApplicationRepository;
import com.pramaan.backend.common.ApiException;
import com.pramaan.backend.onboarding.OnboardingScanDtos.ScanRequest;
import com.pramaan.backend.onboarding.OnboardingScanService;
import com.pramaan.backend.rc.MappingRepository;
import com.pramaan.backend.techprofile.DriftEvent.Status;
import com.pramaan.backend.techprofile.TechDtos.CheckResult;
import com.pramaan.backend.techprofile.TechDtos.CheckSummary;
import com.pramaan.backend.techprofile.TechDtos.DriftEventView;
import com.pramaan.backend.techprofile.TechDtos.DriftItemView;
import com.pramaan.backend.techprofile.TechModels.DriftItemSpec;
import com.pramaan.backend.techprofile.TechModels.Impact;
import com.pramaan.backend.techprofile.TechModels.ObservedProfile;
import com.pramaan.backend.techprofile.TechModels.Revalidation;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Drift detection and the re-onboarding lifecycle. A check compares each application's observed profile
 * ({@link TechnologyProfileSource}) with its latest baseline; a difference becomes ONE drift event (idempotent on
 * application + environment + baseline version + diff hash), is impact-assessed immediately, and then waits for a
 * person: plan, complete (runs the existing onboarding scan, writes baseline N+1 and closes the event) or dismiss.
 * Nothing re-onboards automatically and no existing assessment is edited.
 */
@Service
public class DriftService {

    private final TechnologyBaselineService baselines;
    private final TechnologyProfileSource source;
    private final DriftDetector detector;
    private final ImpactAssessmentService impactService;
    private final DriftEventRepository events;
    private final DriftItemRepository itemRepo;
    private final ApplicationRepository applications;
    private final OnboardingScanService scans;
    private final MappingRepository mappings;
    private final ObjectMapper mapper;
    private final Clock clock;

    public DriftService(TechnologyBaselineService baselines, TechnologyProfileSource source, DriftDetector detector,
                        ImpactAssessmentService impactService, DriftEventRepository events,
                        DriftItemRepository itemRepo, ApplicationRepository applications,
                        OnboardingScanService scans, MappingRepository mappings, ObjectMapper mapper, Clock clock) {
        this.baselines = baselines;
        this.source = source;
        this.detector = detector;
        this.impactService = impactService;
        this.events = events;
        this.itemRepo = itemRepo;
        this.applications = applications;
        this.scans = scans;
        this.mappings = mappings;
        this.mapper = mapper;
        this.clock = clock;
    }

    // ---- check ------------------------------------------------------------------------------------------------

    @Transactional
    public CheckSummary check(String applicationSlug) {
        baselines.backfill();
        List<ApplicationEntity> apps;
        if (applicationSlug == null || applicationSlug.isBlank()) {
            apps = applications.findByActiveTrueOrderBySlugAsc();
        } else {
            apps = List.of(applications.findBySlug(applicationSlug.trim())
                    .orElseThrow(() -> ApiException.notFound("unknown application: " + applicationSlug)));
        }
        List<CheckResult> results = new ArrayList<>();
        for (ApplicationEntity app : apps) {
            results.add(checkOne(app));
        }
        return new CheckSummary(results.size(), count(results, "DRIFT_DETECTED"), count(results, "ALREADY_OPEN"),
                count(results, "NO_DRIFT"), count(results, "NO_BASELINE") + count(results, "NO_OBSERVATION"),
                results, true, TechModels.MOCK_LABEL);
    }

    private static int count(List<CheckResult> r, String outcome) {
        return (int) r.stream().filter(x -> x.outcome().equals(outcome)).count();
    }

    private CheckResult checkOne(ApplicationEntity app) {
        String slug = app.getSlug();
        String env = baselines.environmentOf(app);
        TechBaseline base = baselines.latest(slug, env).orElse(null);
        if (base == null) {
            return new CheckResult(slug, env, null, "NO_BASELINE", null, 0, null);
        }
        Optional<ObservedProfile> observed = source.observe(slug, env);
        if (observed.isEmpty()) {
            return new CheckResult(slug, env, base.getVersion(), "NO_OBSERVATION", null, 0, null);
        }
        return detect(slug, env, base, observed.get());
    }

    /** Compare a given observed profile with a baseline and record the event; also the seam used by unit tests. */
    @Transactional
    public CheckResult detect(String slug, String env, TechBaseline base, ObservedProfile observed) {
        List<DriftItemSpec> items = detector.diff(baselines.components(base), baselines.platform(base),
                observed.components(), observed.platform());
        if (items.isEmpty()) {
            return new CheckResult(slug, env, base.getVersion(), "NO_DRIFT", null, 0, null);
        }
        String hash = detector.hash(items);
        Optional<DriftEvent> existing = events.findByApplicationSlugAndEnvironmentAndBaselineVersionAndDiffHash(
                slug, env, base.getVersion(), hash);
        if (existing.isPresent()) {
            DriftEvent e = existing.get();
            return new CheckResult(slug, env, base.getVersion(), "ALREADY_OPEN", e.getId().toString(), items.size(),
                    e.getRecommendation());
        }
        DriftEvent event = new DriftEvent(slug, env, base.getVersion(), hash, write(observed), observed.source(),
                observed.mock(), clock.instant());
        events.save(event);
        items.forEach(i -> itemRepo.save(new DriftItem(event.getId(), i)));
        Impact impact = impactService.assess(slug, env, items);
        event.impactAssessed(impact.recommendation(), write(impact), clock.instant());
        events.save(event);
        return new CheckResult(slug, env, base.getVersion(), "DRIFT_DETECTED", event.getId().toString(), items.size(),
                impact.recommendation());
    }

    // ---- lifecycle --------------------------------------------------------------------------------------------

    /** Record the re-onboarding plan: PARTIAL is scoped to the frameworks of the revalidated RCs, FULL is unscoped. */
    @Transactional
    public DriftEventView plan(UUID id) {
        DriftEvent e = require(id);
        Impact impact = read(e.getImpactJson(), new TypeReference<Impact>() {});
        boolean full = "FULL".equals(e.getRecommendation());
        Set<String> frameworks = new LinkedHashSet<>();
        if (!full) {
            for (Revalidation r : impact.revalidation()) {
                mappings.findByRcIdOrderByFrameworkCodeAsc(r.rcId()).forEach(m -> frameworks.add(m.getFrameworkCode()));
            }
        }
        Map<String, Object> plan = new LinkedHashMap<>();
        plan.put("mode", e.getRecommendation());
        plan.put("frameworks", new ArrayList<>(frameworks));
        plan.put("scope", full ? "all frameworks and controls" : "frameworks of the revalidated reusable controls");
        plan.put("revalidation", impact.revalidation());
        e.planned(write(plan), clock.instant());
        events.save(e);
        return view(e);
    }

    /**
     * Run the re-onboarding: start the existing onboarding scan for the application with the planned scope, write
     * baseline N+1 from the observed profile and close the event.
     */
    @Transactional
    public DriftEventView complete(UUID id, String actor) {
        DriftEvent e = require(id);
        if (e.getStatus() != Status.REONBOARDING_PLANNED) {
            throw ApiException.conflict("drift event is " + e.getStatus() + "; plan the re-onboarding first");
        }
        ApplicationEntity app = applications.findBySlug(e.getApplicationSlug())
                .orElseThrow(() -> ApiException.notFound("unknown application: " + e.getApplicationSlug()));
        ObservedProfile observed = read(e.getObservedJson(), new TypeReference<ObservedProfile>() {});
        Map<String, Object> plan = read(e.getPlanJson(), new TypeReference<Map<String, Object>>() {});
        List<String> frameworks = new ArrayList<>();
        Object fw = plan.get("frameworks");
        if (fw instanceof List<?> l) {
            l.forEach(x -> frameworks.add(String.valueOf(x)));
        }
        var scan = scans.trigger(scanRequest(app, observed, frameworks, actor));
        TechBaseline next = baselines.writeNext(e.getApplicationSlug(), e.getEnvironment(), observed.components(),
                observed.platform(), TechnologyBaselineService.SOURCE_OBSERVED);
        plan.put("scanId", scan.scanId());
        plan.put("newBaselineVersion", next.getVersion());
        e.completed(scan.scanId(), write(plan), clock.instant());
        events.save(e);
        return view(e);
    }

    @Transactional
    public DriftEventView dismiss(UUID id) {
        DriftEvent e = require(id);
        e.dismissed(clock.instant());
        events.save(e);
        return view(e);
    }

    /** The existing onboarding scan re-registers the application, so the request carries its current values. */
    private ScanRequest scanRequest(ApplicationEntity app, ObservedProfile observed, List<String> frameworks,
                                    String actor) {
        Map<String, Object> p = app.getOnboardingProfile() == null ? Map.of() : app.getOnboardingProfile();
        List<String> tech = observed.components().stream().map(TechModels.TechComponent::name).toList();
        return new ScanRequest(app.getSlug(), app.getName(), app.getBusinessUnit(), app.getCriticality(),
                app.getOwner(), tech, strings(p.get("dbTechnology")), strings(p.get("middlewareTechnology")),
                strings(p.get("osTechnology")), frameworks, null, bool(p.get("customerFacing")),
                bool(p.get("internetFacing")), str(p.get("environment")), str(p.get("hostingCloud")),
                str(p.get("dataClassification")), str(p.get("authType")), bool(p.get("drRequired")),
                bool(p.get("backupRequired")), str(p.get("objectStorageLocation")), str(p.get("cmdbIdentifier")),
                actor == null || actor.isBlank() ? "tech-drift" : actor);
    }

    private static List<String> strings(Object o) {
        return o instanceof List<?> l ? l.stream().map(String::valueOf).toList() : List.of();
    }

    private static Boolean bool(Object o) {
        return o instanceof Boolean b ? b : null;
    }

    private static String str(Object o) {
        return o == null ? null : o.toString();
    }

    // ---- reads ------------------------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    public List<DriftEventView> list(String applicationSlug, String status) {
        List<DriftEvent> all = applicationSlug == null || applicationSlug.isBlank()
                ? events.findAllByOrderByCreatedAtDescApplicationSlugAsc()
                : events.findByApplicationSlugOrderByCreatedAtDesc(applicationSlug.trim());
        return all.stream()
                .filter(e -> status == null || status.isBlank() || e.getStatus().name().equalsIgnoreCase(status.trim()))
                .map(this::view).toList();
    }

    @Transactional(readOnly = true)
    public DriftEventView get(UUID id) {
        return view(require(id));
    }

    private DriftEvent require(UUID id) {
        return events.findById(id).orElseThrow(() -> ApiException.notFound("unknown drift event: " + id));
    }

    private DriftEventView view(DriftEvent e) {
        List<DriftItemView> items = itemRepo.findByDriftEventIdOrderByItemTypeAscTechnologyAsc(e.getId()).stream()
                .map(i -> new DriftItemView(i.getItemType(), i.getTechnology(), i.getRole(), i.getFromValue(),
                        i.getToValue(), i.getDetail())).toList();
        Impact impact = e.getImpactJson() == null ? null : read(e.getImpactJson(), new TypeReference<Impact>() {});
        Map<String, Object> plan = e.getPlanJson() == null ? null
                : read(e.getPlanJson(), new TypeReference<Map<String, Object>>() {});
        return new DriftEventView(e.getId().toString(), e.getApplicationSlug(), e.getEnvironment(),
                e.getBaselineVersion(), e.getStatus().name(), e.getRecommendation(), e.getDiffHash(), e.getSource(),
                items, impact, plan, e.getScanId(), e.getCreatedAt(), e.getUpdatedAt(), e.getClosedAt(), e.isMock(),
                TechModels.MOCK_LABEL);
    }

    private String write(Object o) {
        try {
            return mapper.writeValueAsString(o);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private <T> T read(String json, TypeReference<T> type) {
        try {
            return mapper.readValue(json, type);
        } catch (JsonProcessingException ex) {
            throw ApiException.badRequest("stored drift data is unreadable: " + ex.getOriginalMessage());
        }
    }
}
