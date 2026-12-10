package com.billingengine.pricing.service;

import com.billingengine.common.exception.BillingException;
import com.billingengine.pricing.entity.PlanMetricPricing;
import com.billingengine.pricing.entity.PricingModel;
import com.billingengine.pricing.entity.PricingTier;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Comparator;
import java.util.List;

/**
 * Pure BigDecimal pricing engine implementing PER_UNIT, INCLUDED_WITH_OVERAGE, and GRADUATED tiers.
 * Note: GRADUATED applies each tier rate strictly to units falling in (prev_U, U_k], never retroactively (unlike volume pricing).
 */
@Service
public class PricingCalculatorService {

    public static final int INTERNAL_SCALE = 4;
    public static final int CURRENCY_SCALE = 2;

    public BigDecimal calculateMetricCharge(PlanMetricPricing pricing, List<PricingTier> tiers, BigDecimal totalQuantity) {
        if (totalQuantity == null || totalQuantity.compareTo(BigDecimal.ZERO) <= 0) {
            return BigDecimal.ZERO.setScale(INTERNAL_SCALE, RoundingMode.HALF_UP);
        }

        BigDecimal q = totalQuantity.setScale(INTERNAL_SCALE, RoundingMode.HALF_UP);
        return switch (pricing.getPricingModel()) {
            case PER_UNIT -> q.multiply(pricing.getUnitPrice()).setScale(INTERNAL_SCALE, RoundingMode.HALF_UP);
            case INCLUDED_WITH_OVERAGE -> {
                BigDecimal billable = q.subtract(pricing.getIncludedQuantity()).max(BigDecimal.ZERO);
                yield billable.multiply(pricing.getUnitPrice()).setScale(INTERNAL_SCALE, RoundingMode.HALF_UP);
            }
            case GRADUATED -> calculateGraduated(tiers, q);
        };
    }

    public BigDecimal calculateMarginalCharge(PlanMetricPricing pricing,
                                              List<PricingTier> tiers,
                                              BigDecimal existingQuantity,
                                              BigDecimal addedQuantity) {
        if (addedQuantity == null || addedQuantity.compareTo(BigDecimal.ZERO) <= 0) {
            return BigDecimal.ZERO.setScale(INTERNAL_SCALE, RoundingMode.HALF_UP);
        }
        BigDecimal before = calculateMetricCharge(pricing, tiers, existingQuantity);
        BigDecimal after = calculateMetricCharge(pricing, tiers, existingQuantity.add(addedQuantity));
        return after.subtract(before).max(BigDecimal.ZERO).setScale(INTERNAL_SCALE, RoundingMode.HALF_UP);
    }

    public BigDecimal roundCurrency(BigDecimal amount) {
        if (amount == null) {
            return BigDecimal.ZERO.setScale(CURRENCY_SCALE, RoundingMode.HALF_UP);
        }
        return amount.setScale(CURRENCY_SCALE, RoundingMode.HALF_UP);
    }

    public void validateTiers(PricingModel model, List<TierSpec> specs) {
        if (model != PricingModel.GRADUATED) {
            if (specs != null && !specs.isEmpty()) {
                throw BillingException.badRequest("INVALID_TIERS", "Pricing tiers are only allowed for GRADUATED model");
            }
            return;
        }
        if (specs == null || specs.isEmpty()) {
            throw BillingException.badRequest("MISSING_TIERS", "GRADUATED pricing requires at least one tier");
        }

        BigDecimal prevUpper = BigDecimal.ZERO;
        for (int i = 0; i < specs.size(); i++) {
            TierSpec spec = specs.get(i);
            boolean isLast = (i == specs.size() - 1);
            if (spec.unitPrice() == null || spec.unitPrice().compareTo(BigDecimal.ZERO) < 0) {
                throw BillingException.badRequest("INVALID_TIER_PRICE", "Tier unitPrice must be >= 0");
            }
            if (spec.upToQuantity() == null) {
                if (!isLast) {
                    throw BillingException.badRequest("INVALID_TIER_BOUND", "Only the final graduated tier may have null upToQuantity");
                }
            } else {
                if (spec.upToQuantity().compareTo(prevUpper) <= 0) {
                    throw BillingException.badRequest("INVALID_TIER_BOUND", "Graduated tier upToQuantity must be strictly increasing from 0");
                }
                prevUpper = spec.upToQuantity();
            }
        }
    }

    private BigDecimal calculateGraduated(List<PricingTier> tiers, BigDecimal q) {
        if (tiers == null || tiers.isEmpty()) {
            throw BillingException.badRequest("MISSING_TIERS", "GRADUATED pricing has no configured tiers");
        }
        List<PricingTier> sorted = tiers.stream()
                .sorted(Comparator.comparingInt(PricingTier::getTierOrder))
                .toList();

        BigDecimal total = BigDecimal.ZERO;
        BigDecimal prevUpper = BigDecimal.ZERO;

        for (PricingTier tier : sorted) {
            if (q.compareTo(prevUpper) <= 0) {
                break;
            }
            BigDecimal upper = tier.getUpToQuantity();
            BigDecimal sliceUpper = (upper == null) ? q : q.min(upper);
            BigDecimal sliceQty = sliceUpper.subtract(prevUpper).max(BigDecimal.ZERO);

            total = total.add(sliceQty.multiply(tier.getUnitPrice()));

            if (upper == null) {
                break;
            }
            prevUpper = upper;
        }

        return total.setScale(INTERNAL_SCALE, RoundingMode.HALF_UP);
    }

    public record TierSpec(BigDecimal upToQuantity, BigDecimal unitPrice) {}
}
