package com.pramaan.backend.predefinedquery;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** One execution of a predefined query; unchanged and failed runs are recorded too. */
@Entity
@Table(name = "predefined_query_run")
public class QueryRun {

    @Id
    private UUID id;
    @Column(name = "control_id", nullable = false, length = 64)
    private String controlId;
    @Column(name = "application_slug", nullable = false, length = 120)
    private String applicationSlug;
    @Column(nullable = false, length = 16)
    private String mode;
    @Column(nullable = false, length = 30)
    private String outcome;
    @Column(name = "evidence_id")
    private UUID evidenceId;
    @Column(length = 64)
    private String sha256;
    @Column(length = 1000)
    private String error;
    @Column(name = "run_at", nullable = false)
    private Instant runAt;

    protected QueryRun() {}

    public QueryRun(PredefinedQueryDtos.QueryRunResult r, Instant runAt) {
        this.id = UUID.randomUUID();
        this.controlId = r.controlId();
        this.applicationSlug = r.applicationSlug();
        this.mode = r.mode();
        this.outcome = r.outcome();
        this.evidenceId = r.evidenceId() == null ? null : UUID.fromString(r.evidenceId());
        this.sha256 = r.sha256();
        this.error = r.error() == null || r.error().length() <= 1000 ? r.error() : r.error().substring(0, 1000);
        this.runAt = runAt;
    }

    public UUID getId() { return id; }
    public String getControlId() { return controlId; }
    public String getApplicationSlug() { return applicationSlug; }
    public String getMode() { return mode; }
    public String getOutcome() { return outcome; }
    public UUID getEvidenceId() { return evidenceId; }
    public String getSha256() { return sha256; }
    public String getError() { return error; }
    public Instant getRunAt() { return runAt; }
}
