package com.billingengine.customer.entity;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "customers")
public class Customer {

    @Id
    private UUID id;

    @Column(name = "application_id", nullable = false)
    private UUID applicationId;

    @Column(name = "external_customer_id", nullable = false, length = 120)
    private String externalCustomerId;

    @Column(nullable = false, length = 150)
    private String name;

    @Column(length = 255)
    private String email;

    @Column(name = "portal_password_hash", length = 255)
    private String portalPasswordHash;

    @Column(nullable = false, length = 20)
    private String status;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Customer() {}

    public Customer(UUID id, UUID applicationId, String externalCustomerId, String name,
                    String email, String portalPasswordHash, String status, Instant now) {
        this.id = id;
        this.applicationId = applicationId;
        this.externalCustomerId = externalCustomerId;
        this.name = name;
        this.email = email;
        this.portalPasswordHash = portalPasswordHash;
        this.status = status;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public UUID getId() { return id; }
    public UUID getApplicationId() { return applicationId; }
    public String getExternalCustomerId() { return externalCustomerId; }
    public String getName() { return name; }
    public String getEmail() { return email; }
    public String getPortalPasswordHash() { return portalPasswordHash; }
    public String getStatus() { return status; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }

    public void updateProfile(String name, String email, String portalPasswordHash, Instant now) {
        this.name = name;
        if (email != null) {
            this.email = email;
        }
        if (portalPasswordHash != null) {
            this.portalPasswordHash = portalPasswordHash;
        }
        this.updatedAt = now;
    }
}
