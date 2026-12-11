package com.mall4j.cloud.order.vo;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import io.swagger.v3.oas.annotations.media.Schema;

import java.io.Serializable;
import java.util.Date;
import java.util.List;

/**
 * 订单下的每个店铺
 *
 * @author FrozenWatermelon
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
@com.fasterxml.jackson.annotation.JsonIgnoreProperties({"updateTime","deliveryType"})
public class OrderShopVO implements Serializable {
    private String orderType="PURCHASE";private Long exchangePoints;
    public String getOrderType(){return orderType;} public void setOrderType(String value){orderType=value;}
    public Long getExchangePoints(){return exchangePoints;} public void setExchangePoints(Long value){exchangePoints=value;}
    private java.util.Map<String,Object> fees;
    private java.util.List<com.mall4j.cloud.order.vo.app.OrderAllocationSnapshotVO> allocations = java.util.List.of();
    private java.util.Map<String,Object> invoice;
    private String remarks;
    private java.util.Map<String,String> unavailableReasons = java.util.Map.of();
    private com.mall4j.cloud.order.vo.app.ConsumerLogisticsVO logistics;
    public java.util.Map<String,Object> getFees() { return fees; }
    public void setFees(java.util.Map<String,Object> value) { fees=value; }
    public java.util.List<com.mall4j.cloud.order.vo.app.OrderAllocationSnapshotVO> getAllocations() { return allocations; }
    public void setAllocations(java.util.List<com.mall4j.cloud.order.vo.app.OrderAllocationSnapshotVO> value) { allocations=value; }
    public java.util.Map<String,Object> getInvoice() { return invoice; }
    public void setInvoice(java.util.Map<String,Object> value) { invoice=value; }
    public String getRemarks() { return remarks; }
    public void setRemarks(String value) { remarks=value; }
    public java.util.Map<String,String> getUnavailableReasons() { return unavailableReasons; }
    public void setUnavailableReasons(java.util.Map<String,String> value) { unavailableReasons=value; }
    public com.mall4j.cloud.order.vo.app.ConsumerLogisticsVO getLogistics() { return logistics; }
    public void setLogistics(com.mall4j.cloud.order.vo.app.ConsumerLogisticsVO value) { logistics=value; }

    @Schema(description = "店铺id" , requiredMode = Schema.RequiredMode.REQUIRED)
    @JsonSerialize(using = ToStringSerializer.class)
    private Long shopId;

    @Schema(description = "店铺名称" , requiredMode = Schema.RequiredMode.REQUIRED)
    private String shopName;

    @Schema(description = "商品总值" , requiredMode = Schema.RequiredMode.REQUIRED)
    private Long total;

    @Schema(description = "商品总数" , requiredMode = Schema.RequiredMode.REQUIRED)
    private Integer totalNum;


    @Schema(description = "地址Dto" , requiredMode = Schema.RequiredMode.REQUIRED)
    private OrderAddrVO orderAddr;

    @Schema(description = "产品信息" , requiredMode = Schema.RequiredMode.REQUIRED)
    private List<OrderItemVO> orderItems;

    @Schema(description = "订单创建时间" , requiredMode = Schema.RequiredMode.REQUIRED)
    @JsonFormat(shape = JsonFormat.Shape.STRING, timezone = "UTC")
    private Date createTime;

    @Schema(description = "订单付款时间")
    @JsonFormat(shape = JsonFormat.Shape.STRING, timezone = "UTC")
    private Date payTime;

    @Schema(description = "订单发货时间")
    @JsonFormat(shape = JsonFormat.Shape.STRING, timezone = "UTC")
    private Date deliveryTime;

    @Schema(description = "订单完成时间")
    @JsonFormat(shape = JsonFormat.Shape.STRING, timezone = "UTC")
    private Date finallyTime;

    @Schema(description = "订单取消时间")
    @JsonFormat(shape = JsonFormat.Shape.STRING, timezone = "UTC")
    private Date cancelTime;

    @Schema(description = "订单更新时间")
    @JsonFormat(shape = JsonFormat.Shape.STRING, timezone = "UTC")
    private Date updateTime;

    @Schema(description = "配送类型 3：无需快递" , requiredMode = Schema.RequiredMode.REQUIRED)
    private Integer deliveryType;

    @Schema(description = "订单状态" , requiredMode = Schema.RequiredMode.REQUIRED)
    private Integer status;

    /** Whether this database order row is marked paid; retained for legacy consumers. */
    private Integer isPayed;

    @JsonSerialize(using = ToStringSerializer.class)
    private Long orderId;
    private Long version;
    @JsonInclude(JsonInclude.Include.ALWAYS)
    private Long actualTotal;
    @JsonInclude(JsonInclude.Include.ALWAYS)
    private String paymentGroupId;
    @JsonInclude(JsonInclude.Include.ALWAYS)
    private String cancelRefundStatus;
    private List<String> availableActions;
    @JsonInclude(JsonInclude.Include.ALWAYS)
    private String paymentUnavailableReason;
    @JsonInclude(JsonInclude.Include.ALWAYS)
    private String actualTotalUnavailableReason;
    @JsonInclude(JsonInclude.Include.ALWAYS)
    private Boolean afterSaleEligible;
    @JsonInclude(JsonInclude.Include.ALWAYS)
    private Long refundableFee;
    @JsonInclude(JsonInclude.Include.ALWAYS)
    private Integer refundableQuantity;
    @JsonInclude(JsonInclude.Include.ALWAYS)
    private String afterSaleUnavailableReason;

    public Long getShopId() {
        return shopId;
    }

    public void setShopId(Long shopId) {
        this.shopId = shopId;
    }

    public String getShopName() {
        return shopName;
    }

    public void setShopName(String shopName) {
        this.shopName = shopName;
    }

    public Long getTotal() {
        return total;
    }

    public void setTotal(Long total) {
        this.total = total;
    }

    public Integer getTotalNum() {
        return totalNum;
    }

    public void setTotalNum(Integer totalNum) {
        this.totalNum = totalNum;
    }

    public List<OrderItemVO> getOrderItems() {
        return orderItems;
    }

    public void setOrderItems(List<OrderItemVO> orderItems) {
        this.orderItems = orderItems;
    }

    public OrderAddrVO getOrderAddr() {
        return orderAddr;
    }

    public void setOrderAddr(OrderAddrVO orderAddr) {
        this.orderAddr = orderAddr;
    }

    public Date getCreateTime() {
        return createTime;
    }

    public void setCreateTime(Date createTime) {
        this.createTime = createTime;
    }

    public Date getPayTime() {
        return payTime;
    }

    public void setPayTime(Date payTime) {
        this.payTime = payTime;
    }

    public Date getFinallyTime() {
        return finallyTime;
    }

    public void setFinallyTime(Date finallyTime) {
        this.finallyTime = finallyTime;
    }

    public Date getCancelTime() {
        return cancelTime;
    }

    public void setCancelTime(Date cancelTime) {
        this.cancelTime = cancelTime;
    }

    @com.fasterxml.jackson.annotation.JsonIgnore
    public Date getUpdateTime() {
        return updateTime;
    }

    public void setUpdateTime(Date updateTime) {
        this.updateTime = updateTime;
    }

    public Integer getStatus() {
        return status;
    }

    public void setStatus(Integer status) {
        this.status = status;
    }

    public Integer getIsPayed() { return isPayed; }
    public void setIsPayed(Integer isPayed) { this.isPayed = isPayed; }

    public Date getDeliveryTime() {
        return deliveryTime;
    }

    public void setDeliveryTime(Date deliveryTime) {
        this.deliveryTime = deliveryTime;
    }

    @com.fasterxml.jackson.annotation.JsonIgnore
    public Integer getDeliveryType() {
        return deliveryType;
    }

    public void setDeliveryType(Integer deliveryType) {
        this.deliveryType = deliveryType;
    }

    public Long getOrderId() { return orderId; }
    public void setOrderId(Long orderId) { this.orderId = orderId; }
    public Long getVersion() { return version; }
    public void setVersion(Long version) { this.version = version; }
    public Long getActualTotal() { return actualTotal; }
    public void setActualTotal(Long actualTotal) { this.actualTotal = actualTotal; }
    public String getPaymentGroupId() { return paymentGroupId; }
    public void setPaymentGroupId(String paymentGroupId) { this.paymentGroupId = paymentGroupId; }
    public String getCancelRefundStatus() { return cancelRefundStatus; }
    public void setCancelRefundStatus(String cancelRefundStatus) { this.cancelRefundStatus = cancelRefundStatus; }
    public List<String> getAvailableActions() { return availableActions; }
    public void setAvailableActions(List<String> availableActions) { this.availableActions = availableActions; }
    public String getPaymentUnavailableReason() { return paymentUnavailableReason; }
    public void setPaymentUnavailableReason(String paymentUnavailableReason) { this.paymentUnavailableReason = paymentUnavailableReason; }
    public String getActualTotalUnavailableReason() { return actualTotalUnavailableReason; }
    public void setActualTotalUnavailableReason(String actualTotalUnavailableReason) { this.actualTotalUnavailableReason = actualTotalUnavailableReason; }
    public Boolean getAfterSaleEligible() { return afterSaleEligible; }
    public void setAfterSaleEligible(Boolean afterSaleEligible) { this.afterSaleEligible = afterSaleEligible; }
    public Long getRefundableFee() { return refundableFee; }
    public void setRefundableFee(Long refundableFee) { this.refundableFee = refundableFee; }
    public Integer getRefundableQuantity() { return refundableQuantity; }
    public void setRefundableQuantity(Integer refundableQuantity) { this.refundableQuantity = refundableQuantity; }
    public String getAfterSaleUnavailableReason() { return afterSaleUnavailableReason; }
    public void setAfterSaleUnavailableReason(String afterSaleUnavailableReason) { this.afterSaleUnavailableReason = afterSaleUnavailableReason; }

    @Override
    public String toString() {
        return "OrderShopVO{" +
                "shopId=" + shopId +
                ", shopName='" + shopName + '\'' +
                ", total=" + total +
                ", totalNum=" + totalNum +
                ", orderAddr=" + orderAddr +
                ", orderItems=" + orderItems +
                ", createTime=" + createTime +
                ", payTime=" + payTime +
                ", deliveryTime=" + deliveryTime +
                ", finallyTime=" + finallyTime +
                ", cancelTime=" + cancelTime +
                ", updateTime=" + updateTime +
                ", deliveryType=" + deliveryType +
                ", status=" + status +
                '}';
    }
}
