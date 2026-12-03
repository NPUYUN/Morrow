package com.mall4j.cloud.order.model;

public class LogisticsCarrier {
    private String carrierCode;
    private String name;
    private String trackingPattern;
    private boolean enabled;
    private String mode;

    public String getCarrierCode() { return carrierCode; }
    public void setCarrierCode(String carrierCode) { this.carrierCode = carrierCode; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getTrackingPattern() { return trackingPattern; }
    public void setTrackingPattern(String trackingPattern) { this.trackingPattern = trackingPattern; }
    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public String getMode() { return mode; }
    public void setMode(String mode) { this.mode = mode; }
}
