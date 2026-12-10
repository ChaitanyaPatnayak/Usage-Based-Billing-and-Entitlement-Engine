package com.billingengine.audit.repository;

import com.billingengine.audit.entity.AuditLog;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface AuditLogRepository extends JpaRepository<AuditLog, UUID> {
    Page<AuditLog> findByApplicationIdOrderByCreatedAtDesc(UUID applicationId, Pageable pageable);
}
