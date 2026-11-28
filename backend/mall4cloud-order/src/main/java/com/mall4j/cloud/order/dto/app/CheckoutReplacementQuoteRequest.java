package com.mall4j.cloud.order.dto.app;

import jakarta.validation.constraints.NotBlank;

public class CheckoutReplacementQuoteRequest {
    @NotBlank
    private String addressId;
    public String getAddressId() { return addressId; }
    public void setAddressId(String addressId) { this.addressId = addressId; }
}
