package com.pramaan.backend.rc;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** A reusable control (RC-001..RC-032): one control satisfied once, mapped to several frameworks. */
@Entity
@Table(name = "reusable_control")
public class ReusableControl {

    @Id
    private UUID id;

    @Column(name = "rc_id", nullable = false, unique = true, length = 20)
    private String rcId;

    @Column(nullable = false, length = 200)
    private String name;

    @Column(length = 80)
    private String domain;

    @Column(length = 1000)
    private String description;

    @Column(nullable = false)
    private boolean mock = true;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected ReusableControl() {}

    public ReusableControl(String rcId, String name, String domain, String description, Instant now) {
        this.id = UUID.randomUUID();
        this.rcId = rcId;
        this.name = name;
        this.domain = domain;
        this.description = description;
        this.createdAt = now;
    }

    public void refresh(String name, String domain, String description) {
        this.name = name;
        this.domain = domain;
        this.description = description;
    }

    public UUID getId() { return id; }
    public String getRcId() { return rcId; }
    public String getName() { return name; }
    public String getDomain() { return domain; }
    public String getDescription() { return description; }
    public boolean isMock() { return mock; }
}
