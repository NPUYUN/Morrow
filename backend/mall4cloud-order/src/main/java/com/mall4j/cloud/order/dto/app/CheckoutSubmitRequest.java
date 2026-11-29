package com.mall4j.cloud.order.dto.app;

import jakarta.validation.constraints.NotBlank;

public class CheckoutSubmitRequest extends StrictCheckoutRequest {
    @NotBlank
    private String quoteId;
    public String getQuoteId() { return quoteId; }
    public void setQuoteId(String quoteId) { this.quoteId = quoteId; }
}
