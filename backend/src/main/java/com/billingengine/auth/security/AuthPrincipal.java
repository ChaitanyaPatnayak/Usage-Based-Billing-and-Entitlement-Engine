package com.billingengine.auth.security;

import java.util.UUID;

public record AuthPrincipal(
        PrincipalType type,
        UUID id,
        UUID applicationId,
        String email,
        String role
) {
    public enum PrincipalType {
        DEVELOPER,
        CUSTOMER,
        API_KEY
    }
}
