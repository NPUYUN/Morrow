package com.mall4j.cloud.order.vo.merchant;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.Date;
import java.util.List;

public class LogisticsVO {
    @JsonInclude(JsonInclude.Include.ALWAYS)
    private String carrierCode;
    @JsonInclude(JsonInclude.Include.ALWAYS)
    private String carrierName;
    @JsonInclude(JsonInclude.Include.ALWAYS)
    private String trackingNumber;
    @JsonInclude(JsonInclude.Include.ALWAYS)
    private String mode;
    private String status;
    @JsonInclude(JsonInclude.Include.ALWAYS)
    private List<Object> events;
    @JsonFormat(shape = JsonFormat.Shape.STRING, timezone = "UTC")
    @JsonInclude(JsonInclude.Include.ALWAYS)
    private Date updatedAt;
    @JsonInclude(JsonInclude.Include.ALWAYS)
    private String unavailableReason;

    public String getCarrierCode() { return carrierCode; }
    public void setCarrierCode(String carrierCode) { this.carrierCode = carrierCode; }
    public String getCarrierName() { return carrierName; }
    public void setCarrierName(String carrierName) { this.carrierName = carrierName; }
    public String getTrackingNumber() { return trackingNumber; }
    public void setTrackingNumber(String trackingNumber) { this.trackingNumber = trackingNumber; }
    public String getMode() { return mode; }
    public void setMode(String mode) { this.mode = mode; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public List<Object> getEvents() { return events; }
    public void setEvents(List<Object> events) { this.events = events; }
    public Date getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Date updatedAt) { this.updatedAt = updatedAt; }
    public String getUnavailableReason() { return unavailableReason; }
    public void setUnavailableReason(String unavailableReason) { this.unavailableReason = unavailableReason; }
}
