package com.mall4j.cloud.order.model;

import java.util.Date;

public class AftersaleEntity {
    private Long aftersaleId;
    private Long orderId;
    private Long userId;
    private Long shopId;
    private String status;
    private String type;
    private String reasonCode;
    private String description;
    private Long refundGoodsFee;
    private Long refundFreightFee;
    private Integer version;
    private Date reviewDeadline;
    private Date createTime;
    private String fileReferenceId;
    private String rejectionReason;
    private String refundId;
    private String refundAuthorizationId;

    public Long getAftersaleId() { return aftersaleId; }
    public void setAftersaleId(Long aftersaleId) { this.aftersaleId = aftersaleId; }
    public Long getOrderId() { return orderId; }
    public void setOrderId(Long orderId) { this.orderId = orderId; }
    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }
    public Long getShopId() { return shopId; }
    public void setShopId(Long shopId) { this.shopId = shopId; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getType() { return type; }
    public void setType(String type) { this.type = type; }
    public String getReasonCode() { return reasonCode; }
    public void setReasonCode(String reasonCode) { this.reasonCode = reasonCode; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public Long getRefundGoodsFee() { return refundGoodsFee; }
    public void setRefundGoodsFee(Long refundGoodsFee) { this.refundGoodsFee = refundGoodsFee; }
    public Long getRefundFreightFee() { return refundFreightFee; }
    public void setRefundFreightFee(Long refundFreightFee) { this.refundFreightFee = refundFreightFee; }
    public Integer getVersion() { return version; }
    public void setVersion(Integer version) { this.version = version; }
    public Date getReviewDeadline() { return reviewDeadline; }
    public void setReviewDeadline(Date reviewDeadline) { this.reviewDeadline = reviewDeadline; }
    public Date getCreateTime() { return createTime; }
    public void setCreateTime(Date createTime) { this.createTime = createTime; }
    public String getFileReferenceId() { return fileReferenceId; }
    public void setFileReferenceId(String fileReferenceId) { this.fileReferenceId = fileReferenceId; }
    public String getRejectionReason() { return rejectionReason; }
    public void setRejectionReason(String rejectionReason) { this.rejectionReason = rejectionReason; }
    public String getRefundId() { return refundId; }
    public void setRefundId(String refundId) { this.refundId = refundId; }
    public String getRefundAuthorizationId() { return refundAuthorizationId; }
    public void setRefundAuthorizationId(String refundAuthorizationId) { this.refundAuthorizationId = refundAuthorizationId; }
}
