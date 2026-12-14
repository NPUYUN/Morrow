package com.mall4j.cloud.multishop.service;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class MarketingCouponTimestampTest {
    private static final Instant PRECISE = Instant.parse("2026-12-09T08:52:12.123456789Z");

    @Test void mysqlDatetimeLocalDateTimeIsUtcAndPreservesNanoseconds() {
        assertEquals(PRECISE, MarketingCouponService.toInstant(
                LocalDateTime.parse("2026-12-09T08:52:12.123456789")));
    }

    @Test void jdbcDatetimeTimestampUsesUtcWallTimeAndInstantKeepsItsActualInstant() {
        assertEquals(PRECISE, MarketingCouponService.toInstant(
                java.sql.Timestamp.valueOf(LocalDateTime.parse("2026-12-09T08:52:12.123456789"))));
        assertEquals(PRECISE, MarketingCouponService.toInstant(PRECISE));
    }

    @Test void offsetTypedAndTextValuesKeepTheirExplicitOffset() {
        String offset = "2026-12-09T16:52:12.123456789+08:00";
        assertEquals(PRECISE, MarketingCouponService.toInstant(OffsetDateTime.parse(offset)));
        assertEquals(PRECISE, MarketingCouponService.toInstant(offset));
        assertEquals(PRECISE, MarketingCouponService.toInstant(PRECISE.toString()));
    }

    @Test void persistedOffsetlessDatetimeTextIsUtcWithFractionalPrecision() {
        assertEquals(PRECISE, MarketingCouponService.toInstant("2026-12-09 08:52:12.123456789"));
        assertEquals(PRECISE, MarketingCouponService.toInstant("2026-12-09T08:52:12.123456789"));
        assertEquals(Instant.parse("2026-12-09T08:52:12Z"),
                MarketingCouponService.toInstant("2026-12-09 08:52:12"));
    }

    @Test void sqlDateUsesUtcMidnightAndUtilDateKeepsItsEpochValue() {
        assertEquals(Instant.parse("2026-12-09T00:00:00Z"),
                MarketingCouponService.toInstant(java.sql.Date.valueOf("2026-12-09")));
        assertEquals(Instant.ofEpochMilli(PRECISE.toEpochMilli()),
                MarketingCouponService.toInstant(java.util.Date.from(PRECISE)));
    }

    @Test void malformedOrAbsentPersistedTimeIsNotSilentlySubstituted() {
        assertThrows(DateTimeParseException.class, () -> MarketingCouponService.toInstant("not-a-time"));
        assertThrows(NullPointerException.class, () -> MarketingCouponService.toInstant(null));
    }
}
