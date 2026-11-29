package com.mall4j.cloud.order.vo.app;

public record CancelOrderResultVO(String orderId, Integer status, String refundId, String paymentGroupId,
                                  boolean requiresRequote, String replacementQuoteId, String operationState) { }
