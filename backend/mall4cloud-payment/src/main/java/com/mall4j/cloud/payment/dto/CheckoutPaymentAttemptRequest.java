package com.mall4j.cloud.payment.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public class CheckoutPaymentAttemptRequest extends StrictPaymentRequest {
    @NotBlank
    private String channel;
    @Size(min = 6, max = 20)
    private String paymentPassword;
    public String getChannel() { return channel; }
    public void setChannel(String channel) { this.channel = channel; }
    public String getPaymentPassword() { return paymentPassword; }
    public void setPaymentPassword(String paymentPassword) { this.paymentPassword = paymentPassword; }
}
