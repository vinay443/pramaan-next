package com.pramaan.backend.rc;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** Evidence an RC needs, with its expected criteria. Technology / baseline type are attributes, not frameworks. */
@Entity
@Table(name = "evidence_requirement")
public class EvidenceRequirement {

    @Id
    private UUID id;

    @Column(name = "requirement_key", nullable = false, unique = true, length = 40)
    private String requirementKey;

    @Column(name = "rc_id", nullable = false, length = 20)
    private String rcId;

    @Column(nullable = false, length = 400)
    private String description;

    @Column(length = 60)
    private String technology;

    @Column(name = "baseline_type", length = 40)
    private String baselineType;

    @Column(name = "evidence_type", length = 120)
    private String evidenceType;

    @Column(name = "expected_criteria", nullable = false, length = 600)
    private String expectedCriteria;

    @Column(name = "rule_id", nullable = false, length = 60)
    private String ruleId;

    @Column(nullable = false)
    private boolean mock = true;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected EvidenceRequirement() {}

    public EvidenceRequirement(String requirementKey, String rcId, Instant now) {
        this.id = UUID.randomUUID();
        this.requirementKey = requirementKey;
        this.rcId = rcId;
        this.createdAt = now;
    }

    public void refresh(String description, String technology, String baselineType, String evidenceType,
                        String expectedCriteria, String ruleId) {
        this.description = description;
        this.technology = technology;
        this.baselineType = baselineType;
        this.evidenceType = evidenceType;
        this.expectedCriteria = expectedCriteria;
        this.ruleId = ruleId;
    }

    public UUID getId() { return id; }
    public String getRequirementKey() { return requirementKey; }
    public String getRcId() { return rcId; }
    public String getDescription() { return description; }
    public String getTechnology() { return technology; }
    public String getBaselineType() { return baselineType; }
    public String getEvidenceType() { return evidenceType; }
    public String getExpectedCriteria() { return expectedCriteria; }
    public String getRuleId() { return ruleId; }
    public boolean isMock() { return mock; }
}
