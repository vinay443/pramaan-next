package com.pramaan.backend.techprofile;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.UUID;

/** One difference inside a {@link DriftEvent}. */
@Entity
@Table(name = "drift_item")
public class DriftItem {

    @Id
    private UUID id;

    @Column(name = "drift_event_id", nullable = false)
    private UUID driftEventId;

    @Column(name = "item_type", nullable = false, length = 30)
    private String itemType;

    @Column(nullable = false, length = 120)
    private String technology;

    @Column(length = 30)
    private String role;

    @Column(name = "from_value", length = 120)
    private String fromValue;

    @Column(name = "to_value", length = 120)
    private String toValue;

    @Column(length = 400)
    private String detail;

    protected DriftItem() {}

    public DriftItem(UUID driftEventId, TechModels.DriftItemSpec spec) {
        this.id = UUID.randomUUID();
        this.driftEventId = driftEventId;
        this.itemType = spec.type().name();
        this.technology = spec.technology();
        this.role = spec.role();
        this.fromValue = spec.from();
        this.toValue = spec.to();
        this.detail = spec.detail();
    }

    public UUID getId() { return id; }
    public UUID getDriftEventId() { return driftEventId; }
    public String getItemType() { return itemType; }
    public String getTechnology() { return technology; }
    public String getRole() { return role; }
    public String getFromValue() { return fromValue; }
    public String getToValue() { return toValue; }
    public String getDetail() { return detail; }
}
