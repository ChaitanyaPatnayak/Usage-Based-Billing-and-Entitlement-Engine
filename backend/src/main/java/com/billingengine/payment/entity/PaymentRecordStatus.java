package com.billingengine.payment.entity;

public enum PaymentRecordStatus {
    INITIATING,
    PENDING,
    ATTEMPTED,
    SUCCEEDED,
    REFUND_PENDING,
    REFUNDED,
    CANCELLED,
    EXPIRED,
    FAILED_INIT
}
