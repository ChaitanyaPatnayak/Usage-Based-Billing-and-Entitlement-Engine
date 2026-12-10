package com.billingengine.customer.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.UUID;

public final class CustomerDtos {

    private CustomerDtos() {}

    public record CreateCustomerRequest(
            @NotBlank(message = "externalCustomerId is required")
            @Size(max = 120)
            String externalCustomerId,

            @NotBlank(message = "Customer name is required")
            @Size(max = 150)
            String name,

            @Email(message = "Invalid email format")
            @Size(max = 255)
            String email,

            @Size(min = 8, max = 100, message = "Portal password must be 8-100 characters")
            String portalPassword
    ) {}

    public record SdkUpsertCustomerRequest(
            @NotBlank(message = "externalCustomerId is required")
            @Size(max = 120)
            String externalCustomerId,

            @NotBlank(message = "Customer name is required")
            @Size(max = 150)
            String name,

            @Email(message = "Invalid email format")
            @Size(max = 255)
            String email,

            @Size(min = 8, max = 100)
            String portalPassword
    ) {}

    public record CustomerResponse(
            UUID id,
            UUID applicationId,
            String externalCustomerId,
            String name,
            String email,
            String status,
            Instant createdAt,
            Instant updatedAt
    ) {}
}
