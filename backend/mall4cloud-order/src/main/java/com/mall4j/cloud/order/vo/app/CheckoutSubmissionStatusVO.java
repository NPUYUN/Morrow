package com.mall4j.cloud.order.vo.app;

public record CheckoutSubmissionStatusVO(String status, CheckoutSubmitVO result,
                                         String errorCode, String errorMessage,
                                         CheckoutErrorData errorData, String queryUrl) { }
