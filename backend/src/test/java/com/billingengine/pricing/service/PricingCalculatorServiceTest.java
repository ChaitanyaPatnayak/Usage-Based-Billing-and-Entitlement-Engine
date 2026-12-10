package com.billingengine.pricing.service;

import com.billingengine.common.exception.BillingException;
import com.billingengine.pricing.entity.PlanMetricPricing;
import com.billingengine.pricing.entity.PricingModel;
import com.billingengine.pricing.entity.PricingTier;
import com.billingengine.pricing.service.PricingCalculatorService.TierSpec;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PricingCalculatorServiceTest {

    private final PricingCalculatorService calculator = new PricingCalculatorService();

    @Test
    void perUnitHandlesFractionalQuantitiesAndHalfUpRounding() {
        PlanMetricPricing pricing = new PlanMetricPricing(
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                PricingModel.PER_UNIT, BigDecimal.ZERO, null, new BigDecimal("0.3333")
        );

        BigDecimal charge = calculator.calculateMetricCharge(pricing, List.of(), new BigDecimal("12.3456"));
        assertThat(charge).isEqualByComparingTo("4.1148");
        assertThat(calculator.roundCurrency(charge)).isEqualByComparingTo("4.11");
    }

    @Test
    void includedWithOverageChargesOnlyUnitsAboveQuota() {
        PlanMetricPricing pricing = new PlanMetricPricing(
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                PricingModel.INCLUDED_WITH_OVERAGE, new BigDecimal("1000.0000"), null, new BigDecimal("1.5000")
        );

        assertThat(calculator.calculateMetricCharge(pricing, List.of(), new BigDecimal("800")))
                .isEqualByComparingTo("0.0000");
        assertThat(calculator.calculateMetricCharge(pricing, List.of(), new BigDecimal("1250.5000")))
                .isEqualByComparingTo("375.7500");
    }

    @Test
    void graduatedTiersApplyPerSliceNotRetroactiveVolume() {
        UUID pmpId = UUID.randomUUID();
        UUID appId = UUID.randomUUID();
        PlanMetricPricing pricing = new PlanMetricPricing(
                pmpId, appId, UUID.randomUUID(), UUID.randomUUID(),
                PricingModel.GRADUATED, BigDecimal.ZERO, null, BigDecimal.ZERO
        );
        List<PricingTier> tiers = List.of(
                new PricingTier(UUID.randomUUID(), appId, pmpId, 1, new BigDecimal("100"), new BigDecimal("1.00")),
                new PricingTier(UUID.randomUUID(), appId, pmpId, 2, new BigDecimal("500"), new BigDecimal("0.80")),
                new PricingTier(UUID.randomUUID(), appId, pmpId, 3, null, new BigDecimal("0.50"))
        );

        // Q = 250 -> 100 * 1.00 + 150 * 0.80 = 220.0000
        assertThat(calculator.calculateMetricCharge(pricing, tiers, new BigDecimal("250")))
                .isEqualByComparingTo("220.0000");

        // Fractional crossing tier 2 -> 3: Q = 600.5 -> 100*1 + 400*0.8 + 100.5*0.5 = 100 + 320 + 50.25 = 470.25
        assertThat(calculator.calculateMetricCharge(pricing, tiers, new BigDecimal("600.5000")))
                .isEqualByComparingTo("470.2500");

        // Marginal cost when already at 90 and adding 20 -> 10 at 1.00 + 10 at 0.80 = 18.0000
        assertThat(calculator.calculateMarginalCharge(pricing, tiers, new BigDecimal("90"), new BigDecimal("20")))
                .isEqualByComparingTo("18.0000");
    }

    @Test
    void validatesContiguousIncreasingGraduatedTiers() {
        assertThatThrownBy(() -> calculator.validateTiers(PricingModel.GRADUATED, List.of(
                new TierSpec(new BigDecimal("100"), new BigDecimal("1.00")),
                new TierSpec(new BigDecimal("100"), new BigDecimal("0.50"))
        ))).isInstanceOf(BillingException.class);

        assertThatThrownBy(() -> calculator.validateTiers(PricingModel.GRADUATED, List.of(
                new TierSpec(null, new BigDecimal("1.00")),
                new TierSpec(new BigDecimal("200"), new BigDecimal("0.50"))
        ))).isInstanceOf(BillingException.class);
    }
}
