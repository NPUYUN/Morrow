package com.mall4j.cloud.order.vo.merchant;

public class CarrierVO {
    private String carrierCode;
    private String name;
    private String trackingPattern;
    private boolean enabled;

    public CarrierVO() { }
    public CarrierVO(String carrierCode, String name, String trackingPattern, boolean enabled) {
        this.carrierCode = carrierCode;
        this.name = name;
        this.trackingPattern = trackingPattern;
        this.enabled = enabled;
    }
    public String getCarrierCode() { return carrierCode; }
    public void setCarrierCode(String carrierCode) { this.carrierCode = carrierCode; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getTrackingPattern() { return trackingPattern; }
    public void setTrackingPattern(String trackingPattern) { this.trackingPattern = trackingPattern; }
    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
}
