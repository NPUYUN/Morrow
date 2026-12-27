package com.mall4j.cloud.api.multishop.dto;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Set;

/**
 * Optional surcharge per started measurement unit. The configured dimension is kg or m³.
 * Unit sizes are conveyed as decimal strings, and fees are always integer RMB cents.
 */
public record FreightMeasurement(Mode mode, String unitSize, long unitFee) {
    private static final long MAX_FEE = 1_000_000_000_000L;

    public enum Mode {
        WEIGHT, VOLUME
    }

    public static FreightMeasurement parse(Object input) {
        if (!(input instanceof Map<?, ?> rule)
                || !Set.of("mode", "unitSize", "unitFee").equals(rule.keySet())
                || !(rule.get("mode") instanceof String mode)
                || !(rule.get("unitSize") instanceof String unitSize)
                || !unitSize.matches("(?:0|[1-9][0-9]{0,11})(?:\\.[0-9]{1,3})?")
                || new BigDecimal(unitSize).signum() <= 0
                || !(rule.get("unitFee") instanceof Number amount)) {
            throw new IllegalArgumentException("Invalid freight measurement rule");
        }
        long fee = new BigDecimal(amount.toString()).longValueExact();
        if (fee <= 0 || fee > MAX_FEE) {
            throw new IllegalArgumentException("Invalid freight measurement fee");
        }
        return new FreightMeasurement(Mode.valueOf(mode), new BigDecimal(unitSize).stripTrailingZeros().toPlainString(), fee);
    }
}
