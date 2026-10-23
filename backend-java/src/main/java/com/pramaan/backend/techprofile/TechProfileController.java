package com.pramaan.backend.techprofile;

import com.pramaan.backend.common.ApiException;
import com.pramaan.backend.techprofile.TechDtos.BaselineView;
import com.pramaan.backend.techprofile.TechDtos.CheckSummary;
import com.pramaan.backend.techprofile.TechDtos.DriftEventView;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Technology baselines, drift checks and the user-triggered re-onboarding lifecycle (DEMO / MOCK profile source). */
@RestController
@RequestMapping("/api/v1/tech-profile")
public class TechProfileController {

    private final TechnologyBaselineService baselines;
    private final DriftService drift;

    public TechProfileController(TechnologyBaselineService baselines, DriftService drift) {
        this.baselines = baselines;
        this.drift = drift;
    }

    @GetMapping("/baselines")
    public List<BaselineView> baselines(@RequestParam(required = false) String application) {
        baselines.backfill();
        return baselines.list(application).stream().map(this::view).toList();
    }

    @GetMapping("/baselines/{application}/latest")
    public List<BaselineView> latest(@PathVariable String application) {
        List<BaselineView> all = baselines.list(application).stream().map(this::view).toList();
        if (all.isEmpty()) {
            throw ApiException.notFound("no technology baseline for application: " + application);
        }
        return all.stream().collect(java.util.stream.Collectors.groupingBy(BaselineView::environment,
                        java.util.TreeMap::new, java.util.stream.Collectors.maxBy(
                                java.util.Comparator.comparingInt(BaselineView::version))))
                .values().stream().map(java.util.Optional::orElseThrow).toList();
    }

    /** Compare observed vs baseline for one application, or for every active one when none is named. */
    @PostMapping("/drift/check")
    public CheckSummary check(@RequestParam(required = false) String application) {
        return drift.check(application);
    }

    @GetMapping("/drift/events")
    public List<DriftEventView> events(@RequestParam(required = false) String application,
                                       @RequestParam(required = false) String status) {
        return drift.list(application, status);
    }

    @GetMapping("/drift/events/{id}")
    public DriftEventView event(@PathVariable UUID id) {
        return drift.get(id);
    }

    @PostMapping("/drift/events/{id}/reonboarding/plan")
    public DriftEventView plan(@PathVariable UUID id) {
        return drift.plan(id);
    }

    @PostMapping("/drift/events/{id}/reonboarding/complete")
    public DriftEventView complete(@PathVariable UUID id,
                                   @RequestHeader(value = "X-Pramaan-User", required = false) String user) {
        return drift.complete(id, user);
    }

    @PostMapping("/drift/events/{id}/dismiss")
    public DriftEventView dismiss(@PathVariable UUID id) {
        return drift.dismiss(id);
    }

    private BaselineView view(TechBaseline b) {
        return new BaselineView(b.getId().toString(), b.getApplicationSlug(), b.getEnvironment(), b.getVersion(),
                baselines.components(b), baselines.platform(b), b.getSource(), b.getReason(), b.getCapturedAt(),
                b.isMock(), TechModels.MOCK_LABEL);
    }
}
