package com.pramaan.backend.rc;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.UUID;

/**
 * Framework to RC mapping. Seeded as DEMO data: strength UNASSESSED, not authoritative, pending internal
 * validation. A re-seed never touches an existing row, so a later human validation survives restarts.
 */
@Entity
@Table(name = "framework_rc_mapping",
        uniqueConstraints = @UniqueConstraint(name = "uq_framework_rc_mapping", columnNames = {"framework_code", "rc_id"}))
public class FrameworkRcMapping {

    public static final String STRENGTH_UNASSESSED = "UNASSESSED";
    public static final String SOURCE_DEMO = "DEMO";
    public static final String VALIDATION_PENDING = "PENDING_INTERNAL_VALIDATION";

    @Id
    private UUID id;

    @Column(name = "framework_code", nullable = false, length = 40)
    private String frameworkCode;

    @Column(name = "rc_id", nullable = false, length = 20)
    private String rcId;

    @Column(name = "mapping_strength", nullable = false, length = 20)
    private String mappingStrength = STRENGTH_UNASSESSED;

    @Column(nullable = false)
    private boolean authoritative = false;

    @Column(name = "mapping_source", nullable = false, length = 40)
    private String mappingSource = SOURCE_DEMO;

    @Column(name = "validation_status", nullable = false, length = 40)
    private String validationStatus = VALIDATION_PENDING;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected FrameworkRcMapping() {}

    public FrameworkRcMapping(String frameworkCode, String rcId, Instant now) {
        this.id = UUID.randomUUID();
        this.frameworkCode = frameworkCode;
        this.rcId = rcId;
        this.createdAt = now;
    }

    public UUID getId() { return id; }
    public String getFrameworkCode() { return frameworkCode; }
    public String getRcId() { return rcId; }
    public String getMappingStrength() { return mappingStrength; }
    public boolean isAuthoritative() { return authoritative; }
    public String getMappingSource() { return mappingSource; }
    public String getValidationStatus() { return validationStatus; }
}
