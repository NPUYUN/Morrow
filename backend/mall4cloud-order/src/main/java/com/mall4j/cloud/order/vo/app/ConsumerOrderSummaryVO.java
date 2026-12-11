package com.mall4j.cloud.order.vo.app;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.mall4j.cloud.order.vo.OrderItemVO;

import java.util.Date;
import java.util.List;

/** Current database order fields plus the same transaction projection used by order detail. */
@com.fasterxml.jackson.annotation.JsonIgnoreProperties({"allCount","payTime","deliveryTime","finallyTime","cancelTime","updateTime","deliveryType","closeType"})
public class ConsumerOrderSummaryVO {
    private String orderType="PURCHASE";
    @JsonInclude(JsonInclude.Include.ALWAYS) private Long exchangePoints;
    public String getOrderType(){return orderType;} public void setOrderType(String value){orderType=value;}
    public Long getExchangePoints(){return exchangePoints;} public void setExchangePoints(Long value){exchangePoints=value;}
    private Long orderId;
    @JsonInclude(JsonInclude.Include.ALWAYS)
    private String paymentGroupId;
    private Long shopId;
    private String shopName;
    private Integer status;
    private Integer isPayed;
    @JsonInclude(JsonInclude.Include.ALWAYS)
    private Long actualTotal;
    @JsonInclude(JsonInclude.Include.ALWAYS)
    private String actualTotalUnavailableReason;
    private Long total;
    private Integer totalNum;
    private Integer allCount;
    @JsonFormat(shape = JsonFormat.Shape.STRING, timezone = "UTC")
    private Date createTime;
    @JsonFormat(shape = JsonFormat.Shape.STRING, timezone = "UTC")
    private Date payTime;
    @JsonFormat(shape = JsonFormat.Shape.STRING, timezone = "UTC")
    private Date deliveryTime;
    @JsonFormat(shape = JsonFormat.Shape.STRING, timezone = "UTC")
    private Date finallyTime;
    @JsonFormat(shape = JsonFormat.Shape.STRING, timezone = "UTC")
    private Date cancelTime;
    @JsonFormat(shape = JsonFormat.Shape.STRING, timezone = "UTC")
    private Date updateTime;
    private Integer deliveryType;
    private Integer closeType;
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
    public Integer getStatus() { return status; }
    public void setStatus(Integer status) { this.status = status; }
    public Integer getIsPayed() { return isPayed; }
    public void setIsPayed(Integer isPayed) { this.isPayed = isPayed; }
    public Long getActualTotal() { return actualTotal; }
    public void setActualTotal(Long actualTotal) { this.actualTotal = actualTotal; }
    public String getActualTotalUnavailableReason() { return actualTotalUnavailableReason; }
    public void setActualTotalUnavailableReason(String actualTotalUnavailableReason) { this.actualTotalUnavailableReason = actualTotalUnavailableReason; }
    public Long getTotal() { return total; }
    public void setTotal(Long total) { this.total = total; }
    public Integer getTotalNum() { return totalNum; }
    public void setTotalNum(Integer totalNum) { this.totalNum = totalNum; }
    @com.fasterxml.jackson.annotation.JsonIgnore
    public Integer getAllCount() { return allCount; }
    public void setAllCount(Integer allCount) { this.allCount = allCount; }
    public Date getCreateTime() { return createTime; }
    public void setCreateTime(Date createTime) { this.createTime = createTime; }
    @com.fasterxml.jackson.annotation.JsonIgnore
    public Date getPayTime() { return payTime; }
    public void setPayTime(Date payTime) { this.payTime = payTime; }
    @com.fasterxml.jackson.annotation.JsonIgnore
    public Date getDeliveryTime() { return deliveryTime; }
    public void setDeliveryTime(Date deliveryTime) { this.deliveryTime = deliveryTime; }
    @com.fasterxml.jackson.annotation.JsonIgnore
    public Date getFinallyTime() { return finallyTime; }
    public void setFinallyTime(Date finallyTime) { this.finallyTime = finallyTime; }
    @com.fasterxml.jackson.annotation.JsonIgnore
    public Date getCancelTime() { return cancelTime; }
    public void setCancelTime(Date cancelTime) { this.cancelTime = cancelTime; }
    @com.fasterxml.jackson.annotation.JsonIgnore
    public Date getUpdateTime() { return updateTime; }
    public void setUpdateTime(Date updateTime) { this.updateTime = updateTime; }
    @com.fasterxml.jackson.annotation.JsonIgnore
    public Integer getDeliveryType() { return deliveryType; }
    public void setDeliveryType(Integer deliveryType) { this.deliveryType = deliveryType; }
    @com.fasterxml.jackson.annotation.JsonIgnore
    public Integer getCloseType() { return closeType; }
    public void setCloseType(Integer closeType) { this.closeType = closeType; }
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
