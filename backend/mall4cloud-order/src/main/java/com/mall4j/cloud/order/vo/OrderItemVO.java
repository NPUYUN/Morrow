package com.mall4j.cloud.order.vo;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import com.mall4j.cloud.common.vo.BaseVO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.Date;

/**
 * 订单项VO
 *
 * @author FrozenWatermelon
 * @date 2020-12-04 11:27:35
 */
public class OrderItemVO extends BaseVO{
    private static final long serialVersionUID = 1L;

    @Schema(description = "订单项ID" )
    @JsonSerialize(using = ToStringSerializer.class)
    private Long orderItemId;

    @Schema(description = "店铺id" )
    @JsonIgnore
    private Long shopId;

    @Schema(description = "订单id" )
    @JsonIgnore
    private Long orderId;

    @Schema(description = "产品ID" )
    @JsonSerialize(using = ToStringSerializer.class)
    private Long spuId;

    @Schema(description = "产品SkuID" )
    @JsonSerialize(using = ToStringSerializer.class)
    private Long skuId;

    @Schema(description = "用户Id" )
    @JsonIgnore
    private Long userId;

    @Schema(description = "购物车产品个数" )
    private Integer count;

    @Schema(description = "产品名称" )
    private String spuName;

    @Schema(description = "sku名称" )
    private String skuName;

    @Schema(description = "产品主图片路径" )
    private String pic;

    @Schema(description = "单个orderItem的配送类型 3：无需快递" )
    @JsonIgnore
    private Integer deliveryType;

    @Schema(description = "加入购物车时间" )
    @JsonIgnore
    @JsonFormat(shape = JsonFormat.Shape.STRING, timezone = "UTC")
    private Date shopCartTime;

    @Schema(description = "产品价格" )
    private Long price;

    @Schema(description = "商品总金额" )
    private Long spuTotalAmount;

	@Schema(description = "发货改变的数量" )
	@JsonIgnore
	private Integer changeNum;

    @JsonIgnore
    private Boolean afterSaleEligible;
    @JsonInclude(JsonInclude.Include.ALWAYS)
    private Long paidGoodsFee;
    @JsonInclude(JsonInclude.Include.ALWAYS)
    private Long refundedFee;
    @JsonInclude(JsonInclude.Include.ALWAYS)
    private Integer refundedQuantity;
    @JsonInclude(JsonInclude.Include.ALWAYS)
    private Long refundableFee;
    @JsonInclude(JsonInclude.Include.ALWAYS)
    private Integer refundableQuantity;
    @JsonInclude(JsonInclude.Include.ALWAYS)
    private String afterSaleUnavailableReason;
    private Boolean reviewable;
    private Boolean appendReviewable;
    @JsonIgnore
    private String reviewEligibilityUnavailableReason;

    @Override
    @JsonIgnore
    public Date getCreateTime() { return super.getCreateTime(); }

    @Override
    @JsonIgnore
    public Date getUpdateTime() { return super.getUpdateTime(); }

	public Long getOrderItemId() {
		return orderItemId;
	}

	public void setOrderItemId(Long orderItemId) {
		this.orderItemId = orderItemId;
	}

	public Long getShopId() {
		return shopId;
	}

	public void setShopId(Long shopId) {
		this.shopId = shopId;
	}

	public Long getOrderId() {
		return orderId;
	}

	public void setOrderId(Long orderId) {
		this.orderId = orderId;
	}

	public Long getSpuId() {
		return spuId;
	}

	public void setSpuId(Long spuId) {
		this.spuId = spuId;
	}

	public Long getSkuId() {
		return skuId;
	}

	public void setSkuId(Long skuId) {
		this.skuId = skuId;
	}

	public Long getUserId() {
		return userId;
	}

	public void setUserId(Long userId) {
		this.userId = userId;
	}

	public Integer getCount() {
		return count;
	}

	public void setCount(Integer count) {
		this.count = count;
	}

	public String getSpuName() {
		return spuName;
	}

	public void setSpuName(String spuName) {
		this.spuName = spuName;
	}

	public String getSkuName() {
		return skuName;
	}

	public void setSkuName(String skuName) {
		this.skuName = skuName;
	}

	public String getPic() {
		return pic;
	}

	public void setPic(String pic) {
		this.pic = pic;
	}

	public Date getShopCartTime() {
		return shopCartTime;
	}

	public void setShopCartTime(Date shopCartTime) {
		this.shopCartTime = shopCartTime;
	}

	public Long getPrice() {
		return price;
	}

	public void setPrice(Long price) {
		this.price = price;
	}

	public Long getSpuTotalAmount() {
		return spuTotalAmount;
	}

	public void setSpuTotalAmount(Long spuTotalAmount) {
		this.spuTotalAmount = spuTotalAmount;
	}

	public Integer getDeliveryType() {
		return deliveryType;
	}

	public void setDeliveryType(Integer deliveryType) {
		this.deliveryType = deliveryType;
	}

	public Integer getChangeNum() {
		return changeNum;
	}

	public void setChangeNum(Integer changeNum) {
		this.changeNum = changeNum;
	}

	public Boolean getAfterSaleEligible() { return afterSaleEligible; }
	public void setAfterSaleEligible(Boolean afterSaleEligible) { this.afterSaleEligible = afterSaleEligible; }
	public Long getPaidGoodsFee() { return paidGoodsFee; }
	public void setPaidGoodsFee(Long paidGoodsFee) { this.paidGoodsFee = paidGoodsFee; }
	public Long getRefundedFee() { return refundedFee; }
	public void setRefundedFee(Long refundedFee) { this.refundedFee = refundedFee; }
	public Integer getRefundedQuantity() { return refundedQuantity; }
	public void setRefundedQuantity(Integer refundedQuantity) { this.refundedQuantity = refundedQuantity; }
	public Long getRefundableFee() { return refundableFee; }
	public void setRefundableFee(Long refundableFee) { this.refundableFee = refundableFee; }
	public Integer getRefundableQuantity() { return refundableQuantity; }
	public void setRefundableQuantity(Integer refundableQuantity) { this.refundableQuantity = refundableQuantity; }
	public String getAfterSaleUnavailableReason() { return afterSaleUnavailableReason; }
	public void setAfterSaleUnavailableReason(String afterSaleUnavailableReason) { this.afterSaleUnavailableReason = afterSaleUnavailableReason; }
	public Boolean getReviewable() { return reviewable; }
	public void setReviewable(Boolean reviewable) { this.reviewable = reviewable; }
	public Boolean getAppendReviewable() { return appendReviewable; }
	public void setAppendReviewable(Boolean appendReviewable) { this.appendReviewable = appendReviewable; }
	public String getReviewEligibilityUnavailableReason() { return reviewEligibilityUnavailableReason; }
	public void setReviewEligibilityUnavailableReason(String reason) { this.reviewEligibilityUnavailableReason = reason; }

	@Override
	public String toString() {
		return "OrderItemVO{" +
				"orderItemId=" + orderItemId +
				", shopId=" + shopId +
				", orderId=" + orderId +
				", spuId=" + spuId +
				", skuId=" + skuId +
				", userId=" + userId +
				", count=" + count +
				", spuName='" + spuName + '\'' +
				", skuName='" + skuName + '\'' +
				", pic='" + pic + '\'' +
				", deliveryType=" + deliveryType +
				", shopCartTime=" + shopCartTime +
				", price=" + price +
				", spuTotalAmount=" + spuTotalAmount +
				", changeNum=" + changeNum +
				'}';
	}
}
