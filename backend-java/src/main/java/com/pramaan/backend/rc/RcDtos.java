package com.pramaan.backend.rc;

import java.time.Instant;
import java.util.List;
import java.util.Map;

public final class RcDtos {

    private RcDtos() {}

    public record FrameworkView(String code, String label, int reusableControlCount, boolean mock, String demoLabel) {}

    public record MappingView(String frameworkCode, String rcId, String mappingStrength, boolean authoritative,
                              String mappingSource, String validationStatus, boolean demo, String demoLabel) {}

    public record RequirementView(String requirementKey, String rcId, String description, String technology,
                                  String baselineType, String evidenceType, String expectedCriteria, String ruleId,
                                  boolean mock) {}

    public record ReusableControlView(String rcId, String name, String domain, boolean mock, String demoLabel,
                                      List<MappingView> mappings, List<RequirementView> requirements) {}

    /** Per-requirement system assessment row. {@code auditorStatus} is the evidence lifecycle state, not a verdict. */
    public record AssessmentRow(String applicationSlug, String rcId, String requirementKey, String ruleId,
                                String result, String expectedCriteria, String actualValue, String reason,
                                List<String> evidenceIds, Instant evaluatedAt, String auditorStatus,
                                boolean mock, boolean productionEvidence) {}

    /**
     * What the RC result implies for one mapped framework. Never an assertion of framework compliance: it stays
     * {@code complianceAsserted=false} until the mapping itself is validated.
     */
    public record FrameworkImplication(String frameworkCode, String mappingStrength, boolean authoritative,
                                       String mappingSource, String validationStatus, boolean complianceAsserted,
                                       String note) {}

    public record RcAssessmentView(String applicationSlug, String rcId, String rcName, String domain,
                                   String result, String auditorStatus, List<AssessmentRow> requirements,
                                   List<FrameworkImplication> frameworkImplications,
                                   Instant evaluatedAt, boolean mock, boolean productionEvidence, String demoLabel) {}

    public record AssessmentSummary(String applicationSlug, int total, Map<String, Integer> byResult,
                                    boolean mock, boolean productionEvidence, String demoLabel) {}

    public record AssessmentOverview(List<AssessmentSummary> applications, Map<String, Integer> byResult,
                                     boolean mock, boolean productionEvidence, String demoLabel) {}

    public record EvaluateResult(int applications, int assessmentsWritten, Instant evaluatedAt, String demoLabel) {}

    public record DemoRunView(String runId, String status, String message, Instant startedAt, Instant finishedAt,
                              int received, int ingested, int duplicates, int failed, String demoLabel) {}

    public record DemoStatus(boolean enabled, String interval, List<String> applications, boolean running,
                             DemoRunView lastRun, boolean mock, boolean productionEvidence, String demoLabel) {}
}
