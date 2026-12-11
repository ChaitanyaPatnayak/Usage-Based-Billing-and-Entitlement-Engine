package com.billingengine.auth.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;

@Service
public class JwtService {

    private final SecretKey signingKey;
    private final long expirationSeconds;

    public JwtService(
            @Value("${app.jwt.secret}") String secret,
            @Value("${app.jwt.expiration-seconds}") long expirationSeconds
    ) {
        this.signingKey = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
        this.expirationSeconds = expirationSeconds;
    }

    public String issueDeveloperToken(UUID developerId, String email) {
        Instant now = Instant.now();
        return Jwts.builder()
                .subject(developerId.toString())
                .claim("role", "ROLE_DEVELOPER")
                .claim("principalType", AuthPrincipal.PrincipalType.DEVELOPER.name())
                .claim("email", email)
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plusSeconds(expirationSeconds)))
                .signWith(signingKey)
                .compact();
    }

    public String issueCustomerToken(UUID customerId, UUID applicationId, String email) {
        Instant now = Instant.now();
        return Jwts.builder()
                .subject(customerId.toString())
                .claim("role", "ROLE_CUSTOMER")
                .claim("principalType", AuthPrincipal.PrincipalType.CUSTOMER.name())
                .claim("appId", applicationId.toString())
                .claim("email", email)
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plusSeconds(expirationSeconds)))
                .signWith(signingKey)
                .compact();
    }

    public AuthPrincipal parseToken(String token) {
        Claims claims = Jwts.parser()
                .verifyWith(signingKey)
                .build()
                .parseSignedClaims(token)
                .getPayload();

        UUID id = UUID.fromString(claims.getSubject());
        AuthPrincipal.PrincipalType type = AuthPrincipal.PrincipalType.valueOf(
                claims.get("principalType", String.class)
        );
        String role = claims.get("role", String.class);
        String expectedRole = type == AuthPrincipal.PrincipalType.DEVELOPER ? "ROLE_DEVELOPER" : "ROLE_CUSTOMER";
        if (!expectedRole.equals(role)) {
            throw new IllegalArgumentException("JWT role claim mismatch");
        }
        String email = claims.get("email", String.class);
        String appIdRaw = claims.get("appId", String.class);
        UUID appId = appIdRaw != null ? UUID.fromString(appIdRaw) : null;
        if (type == AuthPrincipal.PrincipalType.CUSTOMER && appId == null) {
            throw new IllegalArgumentException("Customer JWT missing appId");
        }

        return new AuthPrincipal(type, id, appId, email, expectedRole);
    }
}
