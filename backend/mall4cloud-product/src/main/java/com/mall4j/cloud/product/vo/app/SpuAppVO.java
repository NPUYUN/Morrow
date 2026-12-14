package com.mall4j.cloud.product.vo.app;

import com.mall4j.cloud.product.vo.consumer.ReviewSummaryVO;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.mall4j.cloud.common.serializer.ImgJsonSerializer;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.Arrays;
import java.util.List;

/**
 * spu信息VO
 *
 * @author FrozenWatermelon
 * @date 2020-10-28 15:27:24
 */
public class SpuAppVO {
	private String shopName;
	private Long categoryId;
	private Long primaryCategoryId;
	private Boolean supportsSevenDay;
	public String getShopName() { return shopName; }
	public void setShopName(String value) { this.shopName = value; }
	public Long getCategoryId() { return categoryId; }
	public void setCategoryId(Long value) { this.categoryId = value; }
	public Long getPrimaryCategoryId() { return primaryCategoryId; }
	public void setPrimaryCategoryId(Long value) { this.primaryCategoryId = value; }
	public Boolean getSupportsSevenDay() { return supportsSevenDay; }
	public void setSupportsSevenDay(Boolean value) { this.supportsSevenDay = value; }
	private static final long serialVersionUID = 1L;

	@Schema(description = "spu id" )
	private Long spuId;

	@Schema(description = "店铺id" )
	private Long shopId;

	@Schema(description = "spu名称" )
	private String name;

	@Schema(description = "卖点" )
	private String sellingPoint;

	@JsonSerialize(using = ImgJsonSerializer.class)
	@Schema(description = "商品介绍主图" )
	private String mainImgUrl;

	@JsonSerialize(using = ImgJsonSerializer.class)
	@Schema(description = "商品介绍主图 多个图片逗号分隔" )
	private String imgUrls;

	@Schema(description = "售价，整数方式保存" )
	private Long priceFee;

	@Schema(description = "市场价，整数方式保存" )
	private Long marketPriceFee;

	@Schema(description = "商品详情" )
	private String detail;

	@Schema(description = "总库存" )
	private Integer totalStock;

	@Schema(description = "规格属性" )
	private List<Attribute> attributes;

	@Schema(description = "sku列表" )
	private List<PublicSku> skus;

	public record PublicSku(String skuId, String skuName, String properties, Long priceFee,
			Long marketPriceFee, Integer stock, Integer reservedStock, Integer actualStock,
			@JsonSerialize(using = ImgJsonSerializer.class) String imgUrl, Integer version) { }

	public record Attribute(String name, String value) { }

	public record ReturnPolicy(boolean supportsSevenDay, List<String> exclusions) { }

	public ReturnPolicy getReturnPolicy() {
		// A nullable legacy flag stays visible at the top level. Only explicit opt-in grants returns.
		return new ReturnPolicy(Boolean.TRUE.equals(supportsSevenDay), List.of());
	}

	public boolean getHasStock() {
		return skus != null && skus.stream().anyMatch(sku -> sku.stock() > 0);
	}

	@JsonSerialize(contentUsing = ImgJsonSerializer.class)
	public List<String> getImages() {
		return imgUrls == null ? List.of() : Arrays.stream(imgUrls.split(","))
				.map(String::trim).filter(image -> !image.isEmpty()).toList();
	}

	@Schema(description = "商品销量" )
	private Integer saleNum;

	@Schema(description = "销售状态：ON_SALE/OFF_SHELF/SHOP_CLOSED/REVIEWING")
	private String saleStatus;

	@Schema(description = "商品不可售原因")
	private String unavailableReason;

	@Schema(description = "仅统计审核通过的消费者评价")
	private ReviewSummaryVO reviewSummary;

	public String getMainImgUrl() {
		return mainImgUrl;
	}

	public void setMainImgUrl(String mainImgUrl) {
		this.mainImgUrl = mainImgUrl;
	}

	public List<PublicSku> getSkus() {
		return skus;
	}

	public void setSkus(List<PublicSku> skus) {
		this.skus = skus;
	}

	public List<Attribute> getAttributes() {
		return attributes;
	}

	public void setAttributes(List<Attribute> attributes) {
		this.attributes = attributes;
	}

	public Integer getTotalStock() {
		return totalStock;
	}

	public void setTotalStock(Integer totalStock) {
		this.totalStock = totalStock;
	}

	public String getDetail() {
		return detail;
	}

	public void setDetail(String detail) {
		this.detail = detail;
	}

	public Long getSpuId() {
		return spuId;
	}

	public void setSpuId(Long spuId) {
		this.spuId = spuId;
	}

	public String getName() {
		return name;
	}

	public void setName(String name) {
		this.name = name;
	}

	public String getImgUrls() {
		return imgUrls;
	}

	public void setImgUrls(String imgUrls) {
		this.imgUrls = imgUrls;
	}

	public Long getPriceFee() {
		return priceFee;
	}

	public void setPriceFee(Long priceFee) {
		this.priceFee = priceFee;
	}

	public Long getMarketPriceFee() {
		return marketPriceFee;
	}

	public void setMarketPriceFee(Long marketPriceFee) {
		this.marketPriceFee = marketPriceFee;
	}

	public String getSellingPoint() {
		return sellingPoint;
	}

	public void setSellingPoint(String sellingPoint) {
		this.sellingPoint = sellingPoint;
	}

	public Long getShopId() {
		return shopId;
	}

	public void setShopId(Long shopId) {
		this.shopId = shopId;
	}

	public Integer getSaleNum() {
		return saleNum;
	}

	public void setSaleNum(Integer saleNum) {
		this.saleNum = saleNum;
	}

	public String getSaleStatus() {
		return saleStatus;
	}

	public void setSaleStatus(String saleStatus) {
		this.saleStatus = saleStatus;
	}

	public String getUnavailableReason() {
		return unavailableReason;
	}

	public void setUnavailableReason(String unavailableReason) {
		this.unavailableReason = unavailableReason;
	}

	public ReviewSummaryVO getReviewSummary() { return reviewSummary; }
	public void setReviewSummary(ReviewSummaryVO reviewSummary) { this.reviewSummary = reviewSummary; }

	@Override
	public String toString() {
		return "SpuVO{" +
				"spuId=" + spuId +
				", name='" + name + '\'' +
				", sellingPoint='" + sellingPoint + '\'' +
				", mainImgUrl='" + mainImgUrl + '\'' +
				", imgUrls='" + imgUrls + '\'' +
				", priceFee=" + priceFee +
				", marketPriceFee=" + marketPriceFee +
				", detail='" + detail + '\'' +
				", totalStock=" + totalStock +
				", attributes=" + attributes +
				", skus=" + skus +
				", saleNum=" + saleNum +
				'}';
	}
}
