package com.billingengine.application.entity;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "applications")
public class Application {

    @Id
    private UUID id;

    @Column(name = "developer_id", nullable = false)
    private UUID developerId;

    @Column(nullable = false, length = 120)
    private String name;

    @Column(nullable = false, unique = true, length = 120)
    private String slug;

    @Column(nullable = false, length = 3)
    private String currency;

    @Column(name = "late_event_policy", nullable = false, length = 40)
    private String lateEventPolicy;

    @Column(name = "late_event_max_days", nullable = false)
    private int lateEventMaxDays;

    @Column(nullable = false, length = 20)
    private String status;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected Application() {}

    public Application(UUID id, UUID developerId, String name, String slug, String currency,
                       String lateEventPolicy, int lateEventMaxDays, String status, Instant createdAt) {
        this.id = id;
        this.developerId = developerId;
        this.name = name;
        this.slug = slug;
        this.currency = currency;
        this.lateEventPolicy = lateEventPolicy;
        this.lateEventMaxDays = lateEventMaxDays;
        this.status = status;
        this.createdAt = createdAt;
    }

    public UUID getId() { return id; }
    public UUID getDeveloperId() { return developerId; }
    public String getName() { return name; }
    public String getSlug() { return slug; }
    public String getCurrency() { return currency; }
    public String getLateEventPolicy() { return lateEventPolicy; }
    public int getLateEventMaxDays() { return lateEventMaxDays; }
    public String getStatus() { return status; }
    public Instant getCreatedAt() { return createdAt; }

    public void updateSettings(String name, String lateEventPolicy, int lateEventMaxDays) {
        this.name = name;
        this.lateEventPolicy = lateEventPolicy;
        this.lateEventMaxDays = lateEventMaxDays;
    }
}
