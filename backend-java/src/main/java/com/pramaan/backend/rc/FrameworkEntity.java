package com.pramaan.backend.rc;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** A compliance framework, identified by its code only (label is display text; no invented expansions). */
@Entity
@Table(name = "framework")
public class FrameworkEntity {

    @Id
    private UUID id;

    @Column(nullable = false, unique = true, length = 40)
    private String code;

    @Column(nullable = false, length = 120)
    private String label;

    @Column(name = "display_order", nullable = false)
    private int displayOrder;

    @Column(nullable = false)
    private boolean mock = true;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected FrameworkEntity() {}

    public FrameworkEntity(String code, String label, int displayOrder, Instant now) {
        this.id = UUID.randomUUID();
        this.code = code;
        this.label = label;
        this.displayOrder = displayOrder;
        this.createdAt = now;
    }

    /** Re-seed refreshes display text only. */
    public void refresh(String label, int displayOrder) {
        this.label = label;
        this.displayOrder = displayOrder;
    }

    public UUID getId() { return id; }
    public String getCode() { return code; }
    public String getLabel() { return label; }
    public int getDisplayOrder() { return displayOrder; }
    public boolean isMock() { return mock; }
}
