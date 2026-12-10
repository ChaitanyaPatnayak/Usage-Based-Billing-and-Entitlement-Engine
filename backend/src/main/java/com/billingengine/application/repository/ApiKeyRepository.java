package com.billingengine.application.repository;

import com.billingengine.application.entity.ApiKey;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ApiKeyRepository extends JpaRepository<ApiKey, UUID> {
    List<ApiKey> findByApplicationIdOrderByCreatedAtDesc(UUID applicationId);
    Optional<ApiKey> findByIdAndApplicationId(UUID id, UUID applicationId);
    Optional<ApiKey> findByKeyHashAndRevokedAtIsNull(String keyHash);
}
