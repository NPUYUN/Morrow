package com.mall4j.cloud.order.vo.app;

import java.util.List;

public record CheckoutCancellationVO(String cancelledOrderId, String oldPaymentGroupId,
                                     String groupStatus, String replacementPaymentGroupId,
                                     List<String> remainingOrderIds,
                                     boolean replacementQuoteRequired,
                                     CheckoutQuoteVO replacementQuote) { }
