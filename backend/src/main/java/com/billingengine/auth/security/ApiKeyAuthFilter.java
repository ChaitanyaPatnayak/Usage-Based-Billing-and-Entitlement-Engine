package com.billingengine.auth.security;

import com.billingengine.application.entity.ApiKey;
import com.billingengine.application.repository.ApiKeyRepository;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Instant;
import java.util.List;

@Component
public class ApiKeyAuthFilter extends OncePerRequestFilter {

    public static final String API_KEY_HEADER = "X-API-Key";

    private final ApiKeyRepository apiKeyRepository;

    public ApiKeyAuthFilter(ApiKeyRepository apiKeyRepository) {
        this.apiKeyRepository = apiKeyRepository;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        try {
            String rawKey = request.getHeader(API_KEY_HEADER);
            if (rawKey != null && !rawKey.isBlank()) {
                String hash = ApiKeyHasher.sha256(rawKey.trim());
                apiKeyRepository.findByKeyHashAndRevokedAtIsNull(hash).ifPresent(apiKey -> authenticate(apiKey));
            }
            filterChain.doFilter(request, response);
        } finally {
            TenantContext.clear();
        }
    }

    private void authenticate(ApiKey apiKey) {
        apiKey.markUsed(Instant.now());
        apiKeyRepository.save(apiKey);

        AuthPrincipal principal = new AuthPrincipal(
                AuthPrincipal.PrincipalType.API_KEY,
                apiKey.getId(),
                apiKey.getApplicationId(),
                null,
                "ROLE_SDK_APP"
        );
        UsernamePasswordAuthenticationToken auth = new UsernamePasswordAuthenticationToken(
                principal,
                null,
                List.of(new SimpleGrantedAuthority("ROLE_SDK_APP"))
        );
        SecurityContextHolder.getContext().setAuthentication(auth);
        TenantContext.setApplicationId(apiKey.getApplicationId());
    }
}
