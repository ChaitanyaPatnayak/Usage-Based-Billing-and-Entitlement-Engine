package com.billingengine.application.repository;

import com.billingengine.application.entity.Application;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ApplicationRepository extends JpaRepository<Application, UUID> {
    List<Application> findByDeveloperIdOrderByCreatedAtDesc(UUID developerId);
    Optional<Application> findByIdAndDeveloperId(UUID id, UUID developerId);
    Optional<Application> findBySlugIgnoreCase(String slug);
    boolean existsBySlugIgnoreCase(String slug);
}
