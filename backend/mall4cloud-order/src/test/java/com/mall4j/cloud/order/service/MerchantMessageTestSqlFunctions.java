package com.mall4j.cloud.order.service;

import java.sql.Timestamp;
import java.time.Instant;

/** H2 compatibility functions for production MySQL expressions used in tests. */
public final class MerchantMessageTestSqlFunctions {
    private MerchantMessageTestSqlFunctions() { }

    public static Timestamp utcTimestamp(int precision) {
        return Timestamp.from(Instant.now());
    }
}
