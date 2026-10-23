package com.pramaan.backend.techprofile;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.UUID;

/** One immutable version of an application's technology profile for an environment. */
@Entity
@Table(name = "tech_baseline",
        uniqueConstraints = @UniqueConstraint(name = "uq_tech_baseline",
                columnNames = {"application_slug", "environment", "version"}))
public class TechBaseline {

    public static final String REASON_BACKFILL = "BACKFILL";
    public static final String REASON_APPLY = "APPLY";
    public static final String REASON_REONBOARDING = "REONBOARDING";

    @Id
    private UUID id;

    @Column(name = "application_slug", nullable = false, length = 120)
    private String applicationSlug;

    @Column(nullable = false, length = 40)
    private String environment;

    @Column(nullable = false)
    private int version;

    @Column(name = "components_json", nullable = false, length = 8000)
    private String componentsJson;

    @Column(name = "platform_json", nullable = false, length = 2000)
    private String platformJson;

    @Column(nullable = false, length = 60)
    private String source;

    @Column(nullable = false, length = 30)
    private String reason;

    @Column(nullable = false)
    private boolean mock = true;

    @Column(name = "captured_at", nullable = false)
    private Instant capturedAt;

    protected TechBaseline() {}

    public TechBaseline(String applicationSlug, String environment, int version, String componentsJson,
                        String platformJson, String source, String reason, boolean mock, Instant now) {
        this.id = UUID.randomUUID();
        this.applicationSlug = applicationSlug;
        this.environment = environment;
        this.version = version;
        this.componentsJson = componentsJson;
        this.platformJson = platformJson;
        this.source = source;
        this.reason = reason;
        this.mock = mock;
        this.capturedAt = now;
    }

    public UUID getId() { return id; }
    public String getApplicationSlug() { return applicationSlug; }
    public String getEnvironment() { return environment; }
    public int getVersion() { return version; }
    public String getComponentsJson() { return componentsJson; }
    public String getPlatformJson() { return platformJson; }
    public String getSource() { return source; }
    public String getReason() { return reason; }
    public boolean isMock() { return mock; }
    public Instant getCapturedAt() { return capturedAt; }
}
