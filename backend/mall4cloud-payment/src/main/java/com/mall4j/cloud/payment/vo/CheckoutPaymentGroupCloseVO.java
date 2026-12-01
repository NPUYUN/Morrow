package com.mall4j.cloud.payment.vo;

public record CheckoutPaymentGroupCloseVO(String paymentGroupId, String status, boolean canRequote,
                                          String replacementQuoteId) { }
