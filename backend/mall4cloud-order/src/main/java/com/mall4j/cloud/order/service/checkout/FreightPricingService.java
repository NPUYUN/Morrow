package com.mall4j.cloud.order.service.checkout;

import com.mall4j.cloud.api.multishop.dto.FreightMeasurement;
import com.mall4j.cloud.api.multishop.feign.FreightRuleFeignClient;
import com.mall4j.cloud.order.dto.app.CheckoutQuoteSnapshot;
import com.mall4j.cloud.order.vo.app.CheckoutErrorData;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

/** Freight is calculated from the shop's authoritative rule, never from client prices. */
@Service
public class FreightPricingService {
    private static final long MAX_FEE = 1_000_000_000_000L;
    private final FreightRuleFeignClient rules;

    public FreightPricingService(FreightRuleFeignClient rules) { this.rules = rules; }

    public record Dimensions(BigDecimal weightKg, BigDecimal volumeM3) {
        public static Dimensions forSku(BigDecimal weightKg, BigDecimal volumeM3, int count) {
            return new Dimensions(total(weightKg, count), total(volumeM3, count));
        }

        public Dimensions plus(Dimensions next) {
            return new Dimensions(sum(weightKg, next.weightKg), sum(volumeM3, next.volumeM3));
        }

        private static BigDecimal total(BigDecimal unit, int count) {
            return unit == null || unit.signum() <= 0 || count <= 0
                    ? null : unit.multiply(BigDecimal.valueOf(count)).stripTrailingZeros();
        }

        private static BigDecimal sum(BigDecimal first, BigDecimal next) {
            return first == null || next == null ? null : first.add(next).stripTrailingZeros();
        }
    }

    public record Result(String status, Long fee, Long thresholdFee, long basisFee, Long differenceFee,
                         Integer ruleVersion, String provinceId, Dimensions dimensions) {
        public Result(String status, Long fee, Long thresholdFee, long basisFee, Long differenceFee,
                      Integer ruleVersion, String provinceId) {
            this(status, fee, thresholdFee, basisFee, differenceFee, ruleVersion, provinceId, null);
        }

        public CheckoutQuoteSnapshot.FreightBasis snapshot() {
            return new CheckoutQuoteSnapshot.FreightBasis(ruleVersion, provinceId, basisFee, thresholdFee, fee,
                    dimensions == null ? null : decimal(dimensions.weightKg()),
                    dimensions == null ? null : decimal(dimensions.volumeM3()));
        }

        private static String decimal(BigDecimal amount) {
            return amount == null ? null : amount.toPlainString();
        }
    }

    public Result evaluate(long shopId, Long provinceId, long basisFee) {
        return evaluate(shopId, provinceId, basisFee, () -> null);
    }

    public Result evaluate(long shopId, Long provinceId, long basisFee, Supplier<Dimensions> readDimensions) {
        if (shopId <= 0 || basisFee < 0) throw new CheckoutException("VALIDATION_ERROR", "店铺或商品金额无效");
        Map<String, Object> rule;
        try {
            var response = rules.rule(shopId);
            if (response == null || !response.isSuccess() || response.getData() == null) return unavailable(basisFee);
            rule = response.getData();
        } catch (RuntimeException ex) {
            return unavailable(basisFee);
        }
        if (!Boolean.TRUE.equals(rule.get("configured"))) return new Result("NOT_CONFIGURED", null, null, basisFee, null, null, null);

        Long threshold;
        int version;
        long baseFee;
        FreightMeasurement measurement;
        try {
            threshold = rule.get("freeThresholdFee") == null ? null : amount(rule.get("freeThresholdFee"));
            version = Math.toIntExact(amount(rule.get("version")));
            if (version <= 0) throw new IllegalArgumentException();
            Long difference = threshold == null ? null : Math.max(0, threshold - basisFee);
            if (provinceId == null || provinceId <= 0) {
                return new Result("ADDRESS_REQUIRED", null, threshold, basisFee, difference, version, null);
            }
            baseFee = regionalFee(rule, provinceId.toString());
            measurement = rule.get("measurement") == null ? null : FreightMeasurement.parse(rule.get("measurement"));
        } catch (RuntimeException ex) {
            return unavailable(basisFee);
        }

        String province = provinceId.toString();
        Long difference = threshold == null ? null : Math.max(0, threshold - basisFee);
        if (difference != null && difference == 0) return new Result("AVAILABLE", 0L, threshold, basisFee, difference, version, province);
        if (measurement == null) return new Result("AVAILABLE", baseFee, threshold, basisFee, difference, version, province);

        Dimensions dimensions = readDimensions.get();
        BigDecimal total = dimensions == null ? null : switch (measurement.mode()) {
            case WEIGHT -> dimensions.weightKg();
            case VOLUME -> dimensions.volumeM3();
        };
        if (total == null || total.signum() <= 0) {
            return new Result("DIMENSIONS_REQUIRED", null, threshold, basisFee, difference, version, province);
        }
        long fee = measuredFee(baseFee, measurement, total);
        return new Result("AVAILABLE", fee, threshold, basisFee, difference, version, province, dimensions);
    }

    private Result unavailable(long basisFee) {
        return new Result("SERVICE_UNAVAILABLE", null, null, basisFee, null, null, null);
    }

    private long regionalFee(Map<String, Object> rule, String province) {
        long delivery = amount(rule.get("defaultFee"));
        if (!(rule.get("regions") instanceof List<?> regions)) throw new IllegalArgumentException();
        Set<String> seen = new HashSet<>();
        for (Object raw : regions) {
            if (!(raw instanceof Map<?, ?> row) || !(row.get("provinceIds") instanceof List<?> ids) || ids.isEmpty()) {
                throw new IllegalArgumentException();
            }
            long regional = amount(row.get("fixedFee"));
            for (Object id : ids) {
                String text = Objects.toString(id, "");
                if (!text.matches("[1-9][0-9]{0,18}") || !seen.add(text)) throw new IllegalArgumentException();
                if (text.equals(province)) delivery = regional;
            }
        }
        return delivery;
    }

    private long measuredFee(long baseFee, FreightMeasurement measurement, BigDecimal total) {
        try {
            long units = total.divide(new BigDecimal(measurement.unitSize()), 0, RoundingMode.CEILING).longValueExact();
            long fee = Math.addExact(baseFee, Math.multiplyExact(units, measurement.unitFee()));
            if (fee <= MAX_FEE) return fee;
        } catch (ArithmeticException tooLarge) {
            // Apply the same fee limit to large dimensions and arithmetic overflow.
        }
        throw new CheckoutException("AMOUNT_OVERFLOW", "计量运费超出允许范围，请减少商品数量");
    }

    private long amount(Object raw) {
        if (!(raw instanceof Number number)) throw new IllegalArgumentException();
        long value = new BigDecimal(number.toString()).longValueExact();
        if (value < 0 || value > MAX_FEE) throw new IllegalArgumentException();
        return value;
    }

    public Result require(long shopId, Long provinceId, long basisFee) {
        return require(shopId, provinceId, basisFee, () -> null);
    }

    public Result require(long shopId, Long provinceId, long basisFee, Supplier<Dimensions> readDimensions) {
        var result = evaluate(shopId, provinceId, basisFee, readDimensions);
        if ("NOT_CONFIGURED".equals(result.status())) {
            throw ruleError("NOT_CONFIGURED", "店铺尚未配置运费，暂不能结算", "店铺尚未配置运费，请联系商家完成配送设置");
        }
        if ("DIMENSIONS_REQUIRED".equals(result.status())) {
            String message = "部分商品缺少按重量或体积计费所需的规格，请联系商家补充";
            throw ruleError("VALIDATION_FAILED", message, message);
        }
        if (!"AVAILABLE".equals(result.status())) {
            throw new CheckoutException(result.status(), "无法确认配送运费，请核对地址和店铺运费配置");
        }
        return result;
    }

    private CheckoutException ruleError(String code, String message, String fieldMessage) {
        return new CheckoutException(code, message, new CheckoutErrorData(code, null, null, null, null,
                Map.of("fieldErrors", Map.of("freightRule", fieldMessage))));
    }
}
