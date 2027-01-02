package com.mall4j.cloud.order.vo.merchant;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.mall4j.cloud.order.vo.OrderItemVO;
import java.util.Date;
import java.util.List;

/** Merchant-facing fields backed by the current order row and the verified payment projection. */
public class MerchantOrderSummaryVO {
    private Long orderId;
    @JsonInclude(JsonInclude.Include.ALWAYS)
    private String paymentGroupId;
    private Long shopId;
    private String shopName;
    @JsonInclude(JsonInclude.Include.ALWAYS)
    private String recipientName;
    @JsonInclude(JsonInclude.Include.ALWAYS)
    private String recipientPhone;
    private Integer status;
    @JsonInclude(JsonInclude.Include.ALWAYS)
    private Long actualTotal;
    @JsonInclude(JsonInclude.Include.ALWAYS)
    private String actualTotalUnavailableReason;
    private Long total;
    private Integer totalNum;
    @JsonFormat(shape = JsonFormat.Shape.STRING, timezone = "UTC")
    private Date createTime;
    private List<OrderItemVO> orderItems;
    private Long version;
    private List<String> availableActions;
    @JsonInclude(JsonInclude.Include.ALWAYS)
    private String cancelRefundStatus;
    @JsonInclude(JsonInclude.Include.ALWAYS)
    private String paymentUnavailableReason;
    @JsonInclude(JsonInclude.Include.ALWAYS)
    private Boolean afterSaleEligible;
    @JsonInclude(JsonInclude.Include.ALWAYS)
    private Long refundableFee;
    @JsonInclude(JsonInclude.Include.ALWAYS)
    private Integer refundableQuantity;
    @JsonInclude(JsonInclude.Include.ALWAYS)
    private String afterSaleUnavailableReason;

    public Long getOrderId() { return orderId; }
    public void setOrderId(Long orderId) { this.orderId = orderId; }
    public String getPaymentGroupId() { return paymentGroupId; }
    public void setPaymentGroupId(String paymentGroupId) { this.paymentGroupId = paymentGroupId; }
    public Long getShopId() { return shopId; }
    public void setShopId(Long shopId) { this.shopId = shopId; }
    public String getShopName() { return shopName; }
    public void setShopName(String shopName) { this.shopName = shopName; }
    public String getRecipientName() { return recipientName; }
    public void setRecipientName(String recipientName) { this.recipientName = recipientName; }
    public String getRecipientPhone() { return recipientPhone; }
    public void setRecipientPhone(String recipientPhone) { this.recipientPhone = recipientPhone; }
    public Integer getStatus() { return status; }
    public void setStatus(Integer status) { this.status = status; }
    public Long getActualTotal() { return actualTotal; }
    public void setActualTotal(Long actualTotal) { this.actualTotal = actualTotal; }
    public String getActualTotalUnavailableReason() { return actualTotalUnavailableReason; }
    public void setActualTotalUnavailableReason(String actualTotalUnavailableReason) { this.actualTotalUnavailableReason = actualTotalUnavailableReason; }
    public Long getTotal() { return total; }
    public void setTotal(Long total) { this.total = total; }
    public Integer getTotalNum() { return totalNum; }
    public void setTotalNum(Integer totalNum) { this.totalNum = totalNum; }
    public Date getCreateTime() { return createTime; }
    public void setCreateTime(Date createTime) { this.createTime = createTime; }
    public List<OrderItemVO> getOrderItems() { return orderItems; }
    public void setOrderItems(List<OrderItemVO> orderItems) { this.orderItems = orderItems; }
    public Long getVersion() { return version; }
    public void setVersion(Long version) { this.version = version; }
    public List<String> getAvailableActions() { return availableActions; }
    public void setAvailableActions(List<String> availableActions) { this.availableActions = availableActions; }
    public String getCancelRefundStatus() { return cancelRefundStatus; }
    public void setCancelRefundStatus(String cancelRefundStatus) { this.cancelRefundStatus = cancelRefundStatus; }
    public String getPaymentUnavailableReason() { return paymentUnavailableReason; }
    public void setPaymentUnavailableReason(String paymentUnavailableReason) { this.paymentUnavailableReason = paymentUnavailableReason; }
    public Boolean getAfterSaleEligible() { return afterSaleEligible; }
    public void setAfterSaleEligible(Boolean afterSaleEligible) { this.afterSaleEligible = afterSaleEligible; }
    public Long getRefundableFee() { return refundableFee; }
    public void setRefundableFee(Long refundableFee) { this.refundableFee = refundableFee; }
    public Integer getRefundableQuantity() { return refundableQuantity; }
    public void setRefundableQuantity(Integer refundableQuantity) { this.refundableQuantity = refundableQuantity; }
    public String getAfterSaleUnavailableReason() { return afterSaleUnavailableReason; }
    public void setAfterSaleUnavailableReason(String afterSaleUnavailableReason) { this.afterSaleUnavailableReason = afterSaleUnavailableReason; }
}
