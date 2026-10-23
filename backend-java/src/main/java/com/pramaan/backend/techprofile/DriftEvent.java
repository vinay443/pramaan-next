package com.pramaan.backend.techprofile;

import com.pramaan.backend.common.ApiException;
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
 * A detected difference between an application's latest baseline and its observed profile.
 * Lifecycle: DETECTED -> IMPACT_ASSESSED -> REONBOARDING_PLANNED -> REONBOARDING_COMPLETED, or DISMISSED
 * from any open state. The unique key makes the same diff against the same baseline version a single event.
 */
@Entity
@Table(name = "drift_event",
        uniqueConstraints = @UniqueConstraint(name = "uq_drift_event",
                columnNames = {"application_slug", "environment", "baseline_version", "diff_hash"}))
public class DriftEvent {

    public enum Status { DETECTED, IMPACT_ASSESSED, REONBOARDING_PLANNED, REONBOARDING_COMPLETED, DISMISSED }

    @Id
    private UUID id;

    @Column(name = "application_slug", nullable = false, length = 120)
    private String applicationSlug;

    @Column(nullable = false, length = 40)
    private String environment;

    @Column(name = "baseline_version", nullable = false)
    private int baselineVersion;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private Status status = Status.DETECTED;

    @Column(name = "diff_hash", nullable = false, length = 64)
    private String diffHash;

    @Column(length = 10)
    private String recommendation;

    @Column(name = "observed_json", nullable = false, length = 8000)
    private String observedJson;

    @Column(name = "impact_json", length = 8000)
    private String impactJson;

    @Column(name = "plan_json", length = 4000)
    private String planJson;

    @Column(name = "scan_id", length = 64)
    private String scanId;

    @Column(nullable = false, length = 60)
    private String source;

    @Column(nullable = false)
    private boolean mock = true;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "closed_at")
    private Instant closedAt;

    protected DriftEvent() {}

    public DriftEvent(String applicationSlug, String environment, int baselineVersion, String diffHash,
                      String observedJson, String source, boolean mock, Instant now) {
        this.id = UUID.randomUUID();
        this.applicationSlug = applicationSlug;
        this.environment = environment;
        this.baselineVersion = baselineVersion;
        this.diffHash = diffHash;
        this.observedJson = observedJson;
        this.source = source;
        this.mock = mock;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public boolean isOpen() {
        return status != Status.REONBOARDING_COMPLETED && status != Status.DISMISSED;
    }

    private void move(Status to, Status... allowedFrom) {
        for (Status s : allowedFrom) {
            if (status == s) {
                status = to;
                return;
            }
        }
        throw ApiException.conflict("drift event is " + status + "; cannot move to " + to);
    }

    public void impactAssessed(String recommendation, String impactJson, Instant now) {
        move(Status.IMPACT_ASSESSED, Status.DETECTED);
        this.recommendation = recommendation;
        this.impactJson = impactJson;
        this.updatedAt = now;
    }

    public void planned(String planJson, Instant now) {
        move(Status.REONBOARDING_PLANNED, Status.IMPACT_ASSESSED, Status.REONBOARDING_PLANNED);
        this.planJson = planJson;
        this.updatedAt = now;
    }

    public void completed(String scanId, String planJson, Instant now) {
        move(Status.REONBOARDING_COMPLETED, Status.REONBOARDING_PLANNED);
        this.scanId = scanId;
        this.planJson = planJson;
        this.updatedAt = now;
        this.closedAt = now;
    }

    public void dismissed(Instant now) {
        move(Status.DISMISSED, Status.DETECTED, Status.IMPACT_ASSESSED, Status.REONBOARDING_PLANNED);
        this.updatedAt = now;
        this.closedAt = now;
    }

    public UUID getId() { return id; }
    public String getApplicationSlug() { return applicationSlug; }
    public String getEnvironment() { return environment; }
    public int getBaselineVersion() { return baselineVersion; }
    public Status getStatus() { return status; }
    public String getDiffHash() { return diffHash; }
    public String getRecommendation() { return recommendation; }
    public String getObservedJson() { return observedJson; }
    public String getImpactJson() { return impactJson; }
    public String getPlanJson() { return planJson; }
    public String getScanId() { return scanId; }
    public String getSource() { return source; }
    public boolean isMock() { return mock; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public Instant getClosedAt() { return closedAt; }
}
