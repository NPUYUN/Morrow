package com.mall4j.cloud.payment.dto;

import jakarta.validation.constraints.NotBlank;

public class CheckoutPaymentAttemptRequest {
    @NotBlank
    private String channel;
    public String getChannel() { return channel; }
    public void setChannel(String channel) { this.channel = channel; }
}
