package com.pramaan.backend.rc;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.UUID;

/**
 * Deterministic SYSTEM assessment of one evidence requirement for one application. Never an auditor decision:
 * the auditor view is the evidence lifecycle state, read separately. {@code check_result} was not extended
 * because it is one row per (evidence record, check) with a PASS/FAIL vocabulary and cannot hold a result that
 * spans several evidence records, or one that exists because no evidence does.
 */
@Entity
@Table(name = "rc_assessment",
        uniqueConstraints = @UniqueConstraint(name = "uq_rc_assessment", columnNames = {"application_slug", "environment", "requirement_key"}))
public class RcAssessment {

    public enum Result { IMPLEMENTED, NOT_IMPLEMENTED, INSUFFICIENT_EVIDENCE, UNABLE_TO_DETERMINE }

    @Id
    private UUID id;

    @Column(name = "application_slug", nullable = false, length = 120)
    private String applicationSlug;

    @Column(nullable = false, length = 40)
    private String environment = "UNSPECIFIED";

    @Column(name = "rc_id", nullable = false, length = 20)
    private String rcId;

    @Column(name = "requirement_key", nullable = false, length = 40)
    private String requirementKey;

    @Column(name = "rule_id", nullable = false, length = 60)
    private String ruleId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private Result result;

    @Column(name = "expected_criteria", nullable = false, length = 600)
    private String expectedCriteria;

    @Column(name = "actual_value", length = 600)
    private String actualValue;

    @Column(nullable = false, length = 1000)
    private String reason;

    @Column(name = "evidence_ids", length = 2000)
    private String evidenceIds;

    @Column(name = "evaluated_at", nullable = false)
    private Instant evaluatedAt;

    @Column(nullable = false)
    private boolean mock = true;

    @Column(name = "production_evidence", nullable = false)
    private boolean productionEvidence = false;

    protected RcAssessment() {}

    public RcAssessment(String applicationSlug, String rcId, String requirementKey) {
        this.id = UUID.randomUUID();
        this.applicationSlug = applicationSlug;
        this.rcId = rcId;
        this.requirementKey = requirementKey;
    }

    public void record(String ruleId, Result result, String expectedCriteria, String actualValue, String reason,
                       String evidenceIds, String environment, Instant now) {
        this.environment = environment == null ? "UNSPECIFIED" : environment;
        this.ruleId = ruleId;
        this.result = result;
        this.expectedCriteria = expectedCriteria;
        this.actualValue = actualValue;
        this.reason = reason;
        this.evidenceIds = evidenceIds;
        this.evaluatedAt = now;
    }

    public UUID getId() { return id; }
    public String getApplicationSlug() { return applicationSlug; }
    public String getEnvironment() { return environment; }
    public String getRcId() { return rcId; }
    public String getRequirementKey() { return requirementKey; }
    public String getRuleId() { return ruleId; }
    public Result getResult() { return result; }
    public String getExpectedCriteria() { return expectedCriteria; }
    public String getActualValue() { return actualValue; }
    public String getReason() { return reason; }
    public String getEvidenceIds() { return evidenceIds; }
    public Instant getEvaluatedAt() { return evaluatedAt; }
    public boolean isMock() { return mock; }
    public boolean isProductionEvidence() { return productionEvidence; }
}
