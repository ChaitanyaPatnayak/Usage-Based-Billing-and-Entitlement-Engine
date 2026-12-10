package com.billingengine.pricing.entity;

import jakarta.persistence.*;

import java.util.UUID;

@Entity
@Table(name = "plan_features")
public class PlanFeature {

    @Id
    private UUID id;

    @Column(name = "application_id", nullable = false)
    private UUID applicationId;

    @Column(name = "plan_version_id", nullable = false)
    private UUID planVersionId;

    @Column(name = "feature_code", nullable = false, length = 80)
    private String featureCode;

    @Column(name = "feature_name", nullable = false, length = 120)
    private String featureName;

    @Column(name = "is_enabled", nullable = false)
    private boolean enabled;

    protected PlanFeature() {}

    public PlanFeature(UUID id, UUID applicationId, UUID planVersionId,
                       String featureCode, String featureName, boolean enabled) {
        this.id = id;
        this.applicationId = applicationId;
        this.planVersionId = planVersionId;
        this.featureCode = featureCode;
        this.featureName = featureName;
        this.enabled = enabled;
    }

    public UUID getId() { return id; }
    public UUID getApplicationId() { return applicationId; }
    public UUID getPlanVersionId() { return planVersionId; }
    public String getFeatureCode() { return featureCode; }
    public String getFeatureName() { return featureName; }
    public boolean isEnabled() { return enabled; }
}
