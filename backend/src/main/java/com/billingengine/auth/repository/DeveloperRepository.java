package com.billingengine.auth.repository;

import com.billingengine.auth.entity.Developer;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface DeveloperRepository extends JpaRepository<Developer, UUID> {
    Optional<Developer> findByEmailIgnoreCase(String email);
    boolean existsByEmailIgnoreCase(String email);
}
