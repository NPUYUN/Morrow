package com.mall4j.cloud.order.dto.merchant;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public class ShipInput {
    @NotBlank
    @Pattern(regexp = "^[1-9][0-9]{0,18}$")
    private String orderId;
    @NotBlank
    @Size(max = 32)
    private String carrierCode;
    @NotBlank
    @Size(min = 8, max = 80)
    private String trackingNumber;
    @Min(1)
    @Max(Integer.MAX_VALUE)
    private Integer version;

    public String getOrderId() { return orderId; }
    public void setOrderId(String orderId) { this.orderId = orderId; }
    public String getCarrierCode() { return carrierCode; }
    public void setCarrierCode(String carrierCode) { this.carrierCode = carrierCode; }
    public String getTrackingNumber() { return trackingNumber; }
    public void setTrackingNumber(String trackingNumber) { this.trackingNumber = trackingNumber; }
    public Integer getVersion() { return version; }
    public void setVersion(Integer version) { this.version = version; }
}
