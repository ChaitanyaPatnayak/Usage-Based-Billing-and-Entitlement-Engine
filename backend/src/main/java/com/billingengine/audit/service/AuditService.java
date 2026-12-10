package com.billingengine.audit.service;

import com.billingengine.audit.entity.AuditLog;
import com.billingengine.audit.repository.AuditLogRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

@Service
public class AuditService {

    private final AuditLogRepository auditLogRepository;

    public AuditService(AuditLogRepository auditLogRepository) {
        this.auditLogRepository = auditLogRepository;
    }

    @Transactional
    public void record(UUID applicationId, String actorType, String actorId,
                       String action, String resourceType, String resourceId,
                       Map<String, Object> details) {
        AuditLog entry = new AuditLog(
                UUID.randomUUID(),
                applicationId,
                actorType,
                actorId,
                action,
                resourceType,
                resourceId,
                details,
                Instant.now()
        );
        auditLogRepository.save(entry);
    }

    @Transactional(readOnly = true)
    public Page<AuditLog> listForApplication(UUID applicationId, Pageable pageable) {
        return auditLogRepository.findByApplicationIdOrderByCreatedAtDesc(applicationId, pageable);
    }
}
