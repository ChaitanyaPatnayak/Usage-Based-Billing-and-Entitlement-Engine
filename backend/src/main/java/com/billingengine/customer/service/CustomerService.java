package com.billingengine.customer.service;

import com.billingengine.application.service.ApplicationService;
import com.billingengine.audit.service.AuditService;
import com.billingengine.common.exception.BillingException;
import com.billingengine.customer.dto.CustomerDtos.*;
import com.billingengine.customer.entity.Customer;
import com.billingengine.customer.repository.CustomerRepository;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class CustomerService {

    private final CustomerRepository customerRepository;
    private final ApplicationService applicationService;
    private final PasswordEncoder passwordEncoder;
    private final AuditService auditService;

    public CustomerService(CustomerRepository customerRepository,
                           ApplicationService applicationService,
                           PasswordEncoder passwordEncoder,
                           AuditService auditService) {
        this.customerRepository = customerRepository;
        this.applicationService = applicationService;
        this.passwordEncoder = passwordEncoder;
        this.auditService = auditService;
    }

    @Transactional
    public CustomerResponse createCustomer(UUID developerId, UUID appId, CreateCustomerRequest req) {
        applicationService.getOwnedApplication(developerId, appId);

        String externalId = req.externalCustomerId().trim();
        if (customerRepository.existsByApplicationIdAndExternalCustomerId(appId, externalId)) {
            throw BillingException.conflict("CUSTOMER_EXISTS", "Customer already exists for this application");
        }

        String normalizedEmail = normalizeEmail(req.email());
        if (normalizedEmail != null && customerRepository.findByApplicationIdAndEmailIgnoreCase(appId, normalizedEmail).isPresent()) {
            throw BillingException.conflict("CUSTOMER_EMAIL_EXISTS", "A customer with this email already exists in this application");
        }

        String passwordHash = req.portalPassword() != null ? passwordEncoder.encode(req.portalPassword()) : null;
        Instant now = Instant.now();

        Customer customer = new Customer(
                UUID.randomUUID(),
                appId,
                externalId,
                req.name().trim(),
                normalizedEmail,
                passwordHash,
                "ACTIVE",
                now
        );
        customerRepository.save(customer);

        auditService.record(
                appId,
                "DEVELOPER",
                developerId.toString(),
                "CUSTOMER_CREATED",
                "CUSTOMER",
                customer.getId().toString(),
                Map.of("externalCustomerId", externalId)
        );

        return toResponse(customer);
    }

    @Transactional(readOnly = true)
    public List<CustomerResponse> listCustomers(UUID developerId, UUID appId) {
        applicationService.getOwnedApplication(developerId, appId);
        return customerRepository.findByApplicationIdOrderByCreatedAtDesc(appId).stream()
                .map(this::toResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public CustomerResponse getCustomer(UUID developerId, UUID appId, UUID customerId) {
        applicationService.getOwnedApplication(developerId, appId);
        Customer customer = customerRepository.findByIdAndApplicationId(customerId, appId)
                .orElseThrow(() -> BillingException.notFound("CUSTOMER_NOT_FOUND", "Customer not found"));
        return toResponse(customer);
    }

    @Transactional
    public CustomerResponse upsertFromSdk(UUID appId, UUID apiKeyId, SdkUpsertCustomerRequest req) {
        String externalId = req.externalCustomerId().trim();
        String normalizedEmail = normalizeEmail(req.email());
        if (normalizedEmail != null) {
            customerRepository.findByApplicationIdAndEmailIgnoreCase(appId, normalizedEmail)
                    .filter(existing -> !existing.getExternalCustomerId().equals(externalId))
                    .ifPresent(conflict -> {
                        throw BillingException.conflict("CUSTOMER_EMAIL_EXISTS",
                                "A customer with this email already exists in this application");
                    });
        }
        String passwordHash = req.portalPassword() != null ? passwordEncoder.encode(req.portalPassword()) : null;
        Instant now = Instant.now();

        Customer customer = customerRepository.findByApplicationIdAndExternalCustomerId(appId, externalId)
                .map(existing -> {
                    existing.updateProfile(req.name().trim(), normalizedEmail, passwordHash, now);
                    return existing;
                })
                .orElseGet(() -> new Customer(
                        UUID.randomUUID(),
                        appId,
                        externalId,
                        req.name().trim(),
                        normalizedEmail,
                        passwordHash,
                        "ACTIVE",
                        now
                ));

        customerRepository.save(customer);

        auditService.record(
                appId,
                "API_KEY",
                apiKeyId.toString(),
                "CUSTOMER_UPSERTED_SDK",
                "CUSTOMER",
                customer.getId().toString(),
                Map.of("externalCustomerId", externalId)
        );

        return toResponse(customer);
    }

    @Transactional(readOnly = true)
    public CustomerResponse getByExternalId(UUID appId, String externalCustomerId) {
        Customer customer = customerRepository.findByApplicationIdAndExternalCustomerId(appId, externalCustomerId.trim())
                .orElseThrow(() -> BillingException.notFound("CUSTOMER_NOT_FOUND", "Customer not found"));
        return toResponse(customer);
    }

    @Transactional(readOnly = true)
    public CustomerResponse getMyProfile(UUID appId, UUID customerId) {
        Customer customer = customerRepository.findByIdAndApplicationId(customerId, appId)
                .orElseThrow(() -> BillingException.notFound("CUSTOMER_NOT_FOUND", "Customer not found"));
        return toResponse(customer);
    }

    private String normalizeEmail(String email) {
        if (email == null || email.isBlank()) {
            return null;
        }
        return email.trim().toLowerCase();
    }

    private CustomerResponse toResponse(Customer c) {
        return new CustomerResponse(
                c.getId(),
                c.getApplicationId(),
                c.getExternalCustomerId(),
                c.getName(),
                c.getEmail(),
                c.getStatus(),
                c.getCreatedAt(),
                c.getUpdatedAt()
        );
    }
}
