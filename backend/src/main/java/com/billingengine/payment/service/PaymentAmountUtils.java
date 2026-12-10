package com.billingengine.payment.service;

import com.billingengine.common.exception.BillingException;

import java.math.BigDecimal;
import java.math.RoundingMode;

public final class PaymentAmountUtils {

    private static final BigDecimal MIN_INR = new BigDecimal("1.00");

    private PaymentAmountUtils() {}

    public static BigDecimal validateAndNormalizeInr(BigDecimal rawAmount) {
        if (rawAmount == null) {
            throw BillingException.badRequest("MISSING_AMOUNT", "Payment amount is required");
        }
        BigDecimal stripped = rawAmount.stripTrailingZeros();
        if (stripped.scale() > 2) {
            throw BillingException.badRequest(
                    "INVALID_AMOUNT_PRECISION",
                    "INR payment amount supports at most 2 decimal places"
            );
        }
        BigDecimal scaledTwo = rawAmount.setScale(2, RoundingMode.UNNECESSARY);
        if (scaledTwo.compareTo(MIN_INR) < 0) {
            throw BillingException.badRequest("INVALID_PAYMENT_AMOUNT", "Payment amount must be at least 1.00 INR");
        }
        return scaledTwo.setScale(4, RoundingMode.UNNECESSARY);
    }

    public static long toPaise(BigDecimal amount) {
        return amount.setScale(2, RoundingMode.UNNECESSARY).movePointRight(2).longValueExact();
    }
}
