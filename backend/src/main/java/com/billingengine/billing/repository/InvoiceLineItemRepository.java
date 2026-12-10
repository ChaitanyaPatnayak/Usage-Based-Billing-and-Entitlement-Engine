package com.billingengine.billing.repository;

import com.billingengine.billing.entity.InvoiceLineItem;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface InvoiceLineItemRepository extends JpaRepository<InvoiceLineItem, UUID> {
    List<InvoiceLineItem> findByInvoiceIdOrderByLineTypeAscMetricCodeAsc(UUID invoiceId);
}
