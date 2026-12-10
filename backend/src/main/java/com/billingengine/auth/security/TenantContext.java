package com.billingengine.auth.security;

import java.util.UUID;

/**
 * Holds the authenticated tenant (application) ID for the current request thread.
 */
public final class TenantContext {

    private static final ThreadLocal<UUID> CURRENT_APPLICATION_ID = new ThreadLocal<>();

    private TenantContext() {}

    public static void setApplicationId(UUID applicationId) {
        CURRENT_APPLICATION_ID.set(applicationId);
    }

    public static UUID getApplicationId() {
        return CURRENT_APPLICATION_ID.get();
    }

    public static void clear() {
        CURRENT_APPLICATION_ID.remove();
    }
}
