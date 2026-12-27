package com.mall4j.cloud.order.service.checkout;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.api.multishop.feign.FreightRuleFeignClient;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.order.dto.app.CheckoutQuoteSnapshot;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class FreightPricingServiceTest {
    private final FreightRuleFeignClient rules = mock(FreightRuleFeignClient.class);
    private final FreightPricingService service = new FreightPricingService(rules);

    @Test
    void addsRegionalBaseToStartedStepsComputedFromTotalWeight() {
        measured("WEIGHT", "0.5", 120);
        var first = FreightPricingService.Dimensions.forSku(new BigDecimal("0.625"), null, 2);
        var other = FreightPricingService.Dimensions.forSku(new BigDecimal("0.1"), null, 1);

        var result = service.require(5, 61L, 500, () -> first.plus(other));

        assertEquals(610L, result.fee().longValue());
        assertEquals("1.35", result.snapshot().weightKg());
        assertNull(result.snapshot().volumeM3());
    }

    @Test
    void volumeRuleUsesVolumeAndRetainsTheQuoteDimensions() {
        measured("VOLUME", "0.010", 75);
        var dimensions = FreightPricingService.Dimensions.forSku(
                new BigDecimal("100"), new BigDecimal("0.009"), 2);

        var result = service.require(5, 11L, 500, () -> dimensions);

        assertEquals(450L, result.fee().longValue());
        assertEquals("0.018", result.snapshot().volumeM3());
        assertEquals("200", result.snapshot().weightKg());
    }

    @Test
    void rejectsIncompleteDimensionsBeforeChargingButStillHonorsTheFreeThreshold() {
        measured("WEIGHT", "1", 100);
        var measured = FreightPricingService.Dimensions.forSku(new BigDecimal("0.5"), null, 2);
        var missing = FreightPricingService.Dimensions.forSku(null, null, 1);

        var error = assertThrows(CheckoutException.class,
                () -> service.require(5, 61L, 500, () -> measured.plus(missing)));

        assertEquals("VALIDATION_FAILED", error.getReason());
        assertEquals(0L, service.require(5, 61L, 1000, () -> missing).fee().longValue());
    }

    @Test
    void fixedRulesAndPersistedLegacyBasisRemainCompatible() throws Exception {
        when(rules.rule(5L)).thenReturn(ServerResponseEntity.success(Map.of(
                "configured", true, "version", 7, "defaultFee", 300, "regions", List.of())));

        var result = service.require(5, 61L, 500, () -> fail("Fixed-rate freight requires no measurements"));
        var legacy = new ObjectMapper().readValue("""
                {"ruleVersion":7,"provinceId":"61","basisFee":500,"thresholdFee":null,"freightFee":300}
                """, CheckoutQuoteSnapshot.FreightBasis.class);

        assertEquals(legacy, result.snapshot());
    }

    private void measured(String mode, String unit, int unitFee) {
        when(rules.rule(5L)).thenReturn(ServerResponseEntity.success(Map.of(
                "configured", true, "version", 7, "defaultFee", 300, "freeThresholdFee", 1000,
                "regions", List.of(Map.of("provinceIds", List.of("61"), "fixedFee", 250)),
                "measurement", Map.of("mode", mode, "unitSize", unit, "unitFee", unitFee))));
    }
}
