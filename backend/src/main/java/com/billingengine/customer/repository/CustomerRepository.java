package com.billingengine.customer.repository;

import com.billingengine.customer.entity.Customer;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CustomerRepository extends JpaRepository<Customer, UUID> {
    List<Customer> findByApplicationIdOrderByCreatedAtDesc(UUID applicationId);
    Optional<Customer> findByIdAndApplicationId(UUID id, UUID applicationId);
    Optional<Customer> findByApplicationIdAndExternalCustomerId(UUID applicationId, String externalCustomerId);
    Optional<Customer> findByApplicationIdAndEmailIgnoreCase(UUID applicationId, String email);
    boolean existsByApplicationIdAndExternalCustomerId(UUID applicationId, String externalCustomerId);
}
