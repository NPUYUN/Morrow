package com.mall4j.cloud.order.vo.app;

import java.util.Map;

public record CheckoutErrorData(String reason, String skuId, Integer requestedCount,
                                Integer availableStock, CheckoutQuoteVO latestQuote,
                                Map<String, Object> details) { }
