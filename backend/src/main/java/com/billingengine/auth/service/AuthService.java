package com.billingengine.auth.service;

import com.billingengine.application.entity.Application;
import com.billingengine.application.repository.ApplicationRepository;
import com.billingengine.audit.service.AuditService;
import com.billingengine.auth.dto.AuthDtos.*;
import com.billingengine.auth.entity.Developer;
import com.billingengine.auth.repository.DeveloperRepository;
import com.billingengine.auth.security.JwtService;
import com.billingengine.common.exception.BillingException;
import com.billingengine.customer.entity.Customer;
import com.billingengine.customer.repository.CustomerRepository;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

@Service
public class AuthService {

    private final DeveloperRepository developerRepository;
    private final ApplicationRepository applicationRepository;
    private final CustomerRepository customerRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final AuditService auditService;

    public AuthService(DeveloperRepository developerRepository,
                       ApplicationRepository applicationRepository,
                       CustomerRepository customerRepository,
                       PasswordEncoder passwordEncoder,
                       JwtService jwtService,
                       AuditService auditService) {
        this.developerRepository = developerRepository;
        this.applicationRepository = applicationRepository;
        this.customerRepository = customerRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.auditService = auditService;
    }

    @Transactional
    public DeveloperAuthResponse registerDeveloper(DeveloperRegisterRequest req) {
        String normalizedEmail = req.email().trim().toLowerCase();
        if (developerRepository.existsByEmailIgnoreCase(normalizedEmail)) {
            throw BillingException.conflict("DEVELOPER_EXISTS", "A developer account with this email already exists");
        }

        Developer dev = new Developer(
                UUID.randomUUID(),
                normalizedEmail,
                passwordEncoder.encode(req.password()),
                req.fullName().trim(),
                Instant.now()
        );
        developerRepository.save(dev);

        auditService.record(
                null,
                "DEVELOPER",
                dev.getId().toString(),
                "DEVELOPER_REGISTERED",
                "DEVELOPER",
                dev.getId().toString(),
                Map.of("email", dev.getEmail())
        );

        String token = jwtService.issueDeveloperToken(dev.getId(), dev.getEmail());
        return new DeveloperAuthResponse(token, new DeveloperProfile(dev.getId(), dev.getEmail(), dev.getFullName()));
    }

    @Transactional(readOnly = true)
    public DeveloperAuthResponse loginDeveloper(DeveloperLoginRequest req) {
        Developer dev = developerRepository.findByEmailIgnoreCase(req.email().trim())
                .orElseThrow(() -> BillingException.unauthorized("INVALID_CREDENTIALS", "Invalid email or password"));

        if (!passwordEncoder.matches(req.password(), dev.getPasswordHash())) {
            throw BillingException.unauthorized("INVALID_CREDENTIALS", "Invalid email or password");
        }

        String token = jwtService.issueDeveloperToken(dev.getId(), dev.getEmail());
        return new DeveloperAuthResponse(token, new DeveloperProfile(dev.getId(), dev.getEmail(), dev.getFullName()));
    }

    @Transactional(readOnly = true)
    public CustomerAuthResponse loginCustomer(CustomerLoginRequest req) {
        Application app = applicationRepository.findBySlugIgnoreCase(req.applicationSlug().trim())
                .orElseThrow(() -> BillingException.unauthorized("INVALID_CREDENTIALS", "Invalid application or credentials"));

        Customer customer = customerRepository.findByApplicationIdAndEmailIgnoreCase(app.getId(), req.email().trim())
                .orElseThrow(() -> BillingException.unauthorized("INVALID_CREDENTIALS", "Invalid application or credentials"));

        if (customer.getPortalPasswordHash() == null || !passwordEncoder.matches(req.password(), customer.getPortalPasswordHash())) {
            throw BillingException.unauthorized("INVALID_CREDENTIALS", "Invalid application or credentials");
        }

        String token = jwtService.issueCustomerToken(customer.getId(), app.getId(), customer.getEmail());
        return new CustomerAuthResponse(
                token,
                new CustomerProfile(customer.getId(), app.getId(), customer.getExternalCustomerId(), customer.getName(), customer.getEmail())
        );
    }
}
