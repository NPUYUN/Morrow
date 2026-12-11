package com.mall4j.cloud.order.vo.app;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

@JsonInclude(JsonInclude.Include.ALWAYS)
public class AftersaleVO {
    private String aftersaleId;
    private String orderId;
    private String shopId;
    private String status;
    private String type;
    private List<Line> items;
    private Long refundGoodsFee;
    private Long refundFreightFee;
    private Long refundTotalFee;
    private String reasonCode;
    private String description;
    private List<Evidence> evidence;
    private List<Evidence> inspectionEvidence;
    private String createdAt;
    private String reviewDeadline;
    private ReturnAddress returnAddress;
    private ReturnInfo returnInfo;
    private List<TimelineEvent> timeline;
    private String refundId;
    private com.mall4j.cloud.api.order.vo.MarketingRefundResultVO rightsSettlement;
    private List<String> availableActions;
    private String rejectionReason;
    private Integer version;

    public String getAftersaleId() { return aftersaleId; }
    public void setAftersaleId(String aftersaleId) { this.aftersaleId = aftersaleId; }
    public String getOrderId() { return orderId; }
    public void setOrderId(String orderId) { this.orderId = orderId; }
    public String getShopId() { return shopId; }
    public void setShopId(String shopId) { this.shopId = shopId; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getType() { return type; }
    public void setType(String type) { this.type = type; }
    public List<Line> getItems() { return items; }
    public void setItems(List<Line> items) { this.items = items; }
    public Long getRefundGoodsFee() { return refundGoodsFee; }
    public void setRefundGoodsFee(Long refundGoodsFee) { this.refundGoodsFee = refundGoodsFee; }
    public Long getRefundFreightFee() { return refundFreightFee; }
    public void setRefundFreightFee(Long refundFreightFee) { this.refundFreightFee = refundFreightFee; }
    public Long getRefundTotalFee() { return refundTotalFee; }
    public void setRefundTotalFee(Long refundTotalFee) { this.refundTotalFee = refundTotalFee; }
    public String getReasonCode() { return reasonCode; }
    public void setReasonCode(String reasonCode) { this.reasonCode = reasonCode; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public List<Evidence> getEvidence() { return evidence; }
    public void setEvidence(List<Evidence> evidence) { this.evidence = evidence; }
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public List<Evidence> getInspectionEvidence() { return inspectionEvidence; }
    public void setInspectionEvidence(List<Evidence> inspectionEvidence) { this.inspectionEvidence = inspectionEvidence; }
    public String getCreatedAt() { return createdAt; }
    public void setCreatedAt(String createdAt) { this.createdAt = createdAt; }
    public String getReviewDeadline() { return reviewDeadline; }
    public void setReviewDeadline(String reviewDeadline) { this.reviewDeadline = reviewDeadline; }
    public ReturnAddress getReturnAddress() { return returnAddress; }
    public void setReturnAddress(ReturnAddress returnAddress) { this.returnAddress = returnAddress; }
    public ReturnInfo getReturnInfo() { return returnInfo; }
    public void setReturnInfo(ReturnInfo returnInfo) { this.returnInfo = returnInfo; }
    public List<TimelineEvent> getTimeline() { return timeline; }
    public void setTimeline(List<TimelineEvent> timeline) { this.timeline = timeline; }
    public String getRefundId() { return refundId; }
    public void setRefundId(String refundId) { this.refundId = refundId; }
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public com.mall4j.cloud.api.order.vo.MarketingRefundResultVO getRightsSettlement() { return rightsSettlement; }
    public void setRightsSettlement(com.mall4j.cloud.api.order.vo.MarketingRefundResultVO value) { rightsSettlement = value; }
    public List<String> getAvailableActions() { return availableActions; }
    public void setAvailableActions(List<String> availableActions) { this.availableActions = availableActions; }
    public String getRejectionReason() { return rejectionReason; }
    public void setRejectionReason(String rejectionReason) { this.rejectionReason = rejectionReason; }
    public Integer getVersion() { return version; }
    public void setVersion(Integer version) { this.version = version; }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Line(String orderItemId, Integer quantity, Long refundGoodsFee) { }
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Evidence(String fileId, String url, String thumbnailUrl, String contentType,
                          Long size, String status, String expiresAt) { }
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record TimelineEvent(String time, String code, String title, String content, String actorType) { }
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record ReturnAddress(String addrId, Integer version, String consignee, String mobile, String provinceId,
                                String cityId, String areaId, String province, String city, String area, String addr,
                                Integer isDefault, String postCode, String unavailableReason) { }
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record ReturnInfo(String method, String carrierCode, String trackingNumber, String pickupAppointmentId) { }
}
