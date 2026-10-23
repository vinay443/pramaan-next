package com.pramaan.backend.rc;

import com.pramaan.backend.common.ApiException;
import com.pramaan.backend.rc.RcDashboardService.Dashboard;
import com.pramaan.backend.rc.RcDtos.AssessmentOverview;
import com.pramaan.backend.rc.RcDtos.DemoStatus;
import com.pramaan.backend.rc.RcDtos.EvaluateResult;
import com.pramaan.backend.rc.RcDtos.FrameworkView;
import com.pramaan.backend.rc.RcDtos.MappingView;
import com.pramaan.backend.rc.RcDtos.RcAssessmentView;
import com.pramaan.backend.rc.RcDtos.RequirementView;
import com.pramaan.backend.rc.RcDtos.ReusableControlView;
import com.pramaan.backend.scheduler.SchedulerDtos.RunView;
import com.pramaan.backend.scheduler.domain.SchedulerRun.Trigger;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Frameworks, reusable controls, their DEMO mappings, system assessments and the demo evidence run. Every payload
 * carries mock / demoLabel; mappings expose strength, authoritative flag, source and validation status.
 */
@RestController
@RequestMapping("/api/v1")
public class RcController {

    private final FrameworkRepository frameworks;
    private final ReusableControlRepository controls;
    private final MappingRepository mappings;
    private final RequirementRepository requirements;
    private final RcAssessmentService assessments;
    private final RcDashboardService dashboard;
    private final RcDemoRunService demo;

    public RcController(FrameworkRepository frameworks, ReusableControlRepository controls, MappingRepository mappings,
                        RequirementRepository requirements, RcAssessmentService assessments,
                        RcDashboardService dashboard, RcDemoRunService demo) {
        this.frameworks = frameworks;
        this.controls = controls;
        this.mappings = mappings;
        this.requirements = requirements;
        this.assessments = assessments;
        this.dashboard = dashboard;
        this.demo = demo;
    }

    @GetMapping("/frameworks")
    @Transactional(readOnly = true)
    public List<FrameworkView> frameworks() {
        return frameworks.findAllByOrderByDisplayOrderAscCodeAsc().stream()
                .map(f -> new FrameworkView(f.getCode(), f.getLabel(),
                        mappings.findByFrameworkCodeOrderByRcIdAsc(f.getCode()).size(), f.isMock(),
                        RcCatalogue.DEMO_LABEL))
                .toList();
    }

    @GetMapping("/frameworks/{code}/reusable-controls")
    @Transactional(readOnly = true)
    public List<ReusableControlView> controlsOf(@PathVariable String code) {
        if (frameworks.findByCode(code).isEmpty()) {
            throw ApiException.notFound("unknown framework: " + code);
        }
        return mappings.findByFrameworkCodeOrderByRcIdAsc(code).stream()
                .map(m -> controls.findByRcId(m.getRcId()).map(this::view).orElse(null))
                .filter(java.util.Objects::nonNull).toList();
    }

    @GetMapping("/reusable-controls")
    @Transactional(readOnly = true)
    public List<ReusableControlView> reusableControls() {
        return controls.findAllByOrderByRcIdAsc().stream().map(this::view).toList();
    }

    @GetMapping("/reusable-controls/{rcId}")
    @Transactional(readOnly = true)
    public ReusableControlView reusableControl(@PathVariable String rcId) {
        return controls.findByRcId(rcId.toUpperCase()).map(this::view)
                .orElseThrow(() -> ApiException.notFound("unknown reusable control: " + rcId));
    }

    private ReusableControlView view(ReusableControl rc) {
        List<MappingView> ms = mappings.findByRcIdOrderByFrameworkCodeAsc(rc.getRcId()).stream()
                .map(m -> new MappingView(m.getFrameworkCode(), m.getRcId(), m.getMappingStrength(),
                        m.isAuthoritative(), m.getMappingSource(), m.getValidationStatus(),
                        FrameworkRcMapping.SOURCE_DEMO.equals(m.getMappingSource()), RcCatalogue.DEMO_LABEL))
                .toList();
        List<RequirementView> rs = requirements.findByRcIdOrderByRequirementKeyAsc(rc.getRcId()).stream()
                .map(r -> new RequirementView(r.getRequirementKey(), r.getRcId(), r.getDescription(),
                        r.getTechnology(), r.getBaselineType(), r.getEvidenceType(), r.getExpectedCriteria(),
                        r.getRuleId(), r.isMock()))
                .toList();
        return new ReusableControlView(rc.getRcId(), rc.getName(), rc.getDomain(), rc.isMock(),
                RcCatalogue.DEMO_LABEL, ms, rs);
    }

    @GetMapping("/rc-assessments")
    public List<RcAssessmentView> assessmentList(@RequestParam(required = false) String application,
                                                 @RequestParam(required = false) String rcId,
                                                 @RequestParam(required = false) String result) {
        return assessments.list(application, rcId, result);
    }

    @GetMapping("/rc-assessments/summary")
    public AssessmentOverview assessmentSummary() {
        return assessments.overview();
    }

    /** Deterministic re-evaluation of the stored RC evidence (no new evidence is created). */
    @PostMapping("/rc-assessments/evaluate")
    public EvaluateResult evaluate() {
        return assessments.reassessAll();
    }

    /** Extends the Evidence Dashboard (GET /evidence/dashboard) with the reusable-control view. */
    @GetMapping("/evidence/dashboard/reusable-controls")
    public Dashboard dashboardRows(@RequestParam(required = false) String application,
                                   @RequestParam(required = false) String framework,
                                   @RequestParam(required = false) String rcId,
                                   @RequestParam(required = false) String status) {
        return dashboard.dashboard(application, framework, rcId, status);
    }

    @PostMapping("/demo-evidence/runs")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public RunView startDemoRun(@RequestHeader(value = "X-Pramaan-User", required = false) String user) {
        return demo.trigger(Trigger.MANUAL, user);
    }

    @GetMapping("/demo-evidence/status")
    public DemoStatus demoStatus() {
        return demo.status();
    }
}
