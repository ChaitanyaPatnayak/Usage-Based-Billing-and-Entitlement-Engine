package com.billingengine.auth.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.UUID;

public final class AuthDtos {

    private AuthDtos() {}

    public record DeveloperRegisterRequest(
            @NotBlank(message = "Email is required")
            @Email(message = "Invalid email format")
            String email,

            @NotBlank(message = "Password is required")
            @Size(min = 8, max = 100, message = "Password must be 8-100 characters")
            String password,

            @NotBlank(message = "Full name is required")
            @Size(max = 150, message = "Full name too long")
            String fullName
    ) {}

    public record DeveloperLoginRequest(
            @NotBlank(message = "Email is required")
            @Email(message = "Invalid email format")
            String email,

            @NotBlank(message = "Password is required")
            String password
    ) {}

    public record CustomerLoginRequest(
            @NotBlank(message = "Application slug is required")
            String applicationSlug,

            @NotBlank(message = "Email is required")
            @Email(message = "Invalid email format")
            String email,

            @NotBlank(message = "Password is required")
            String password
    ) {}

    public record DeveloperProfile(UUID id, String email, String fullName) {}

    public record DeveloperAuthResponse(String accessToken, DeveloperProfile developer) {}

    public record CustomerProfile(UUID id, UUID applicationId, String externalCustomerId, String name, String email) {}

    public record CustomerAuthResponse(String accessToken, CustomerProfile customer) {}
}
