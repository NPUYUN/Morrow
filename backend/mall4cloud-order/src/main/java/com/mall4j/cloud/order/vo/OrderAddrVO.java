package com.mall4j.cloud.order.vo;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import com.mall4j.cloud.common.vo.BaseVO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.Date;

/**
 * 用户订单配送地址VO
 *
 * @author FrozenWatermelon
 * @date 2020-12-05 14:13:50
 */
@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.ALWAYS)
@com.fasterxml.jackson.annotation.JsonIgnoreProperties({"addrId","orderAddrId","userId","createTime","updateTime"})
public class OrderAddrVO extends BaseVO{
    private static final long serialVersionUID = 1L;

    @Schema(description = "ID" )
    @JsonSerialize(using = ToStringSerializer.class)
    private Long orderAddrId;

    @Schema(description = "用户ID" )
    @JsonIgnore
    private Long userId;

    @Schema(description = "收货人" )
    private String consignee;

    @Schema(description = "省ID" )
    @JsonSerialize(using = ToStringSerializer.class)
    private Long provinceId;

    @Schema(description = "省" )
    private String province;

    @Schema(description = "城市ID" )
    @JsonSerialize(using = ToStringSerializer.class)
    private Long cityId;

    @Schema(description = "城市" )
    private String city;

    @Schema(description = "区域ID" )
    @JsonSerialize(using = ToStringSerializer.class)
    private Long areaId;

    @Schema(description = "区" )
    private String area;

    @Schema(description = "地址" )
    private String addr;

    @Schema(description = "邮编" )
    private String postCode;

    @Schema(description = "手机" )
    private String mobile;

	@JsonIgnore
	public Long getOrderAddrId() {
		return orderAddrId;
	}

    @JsonIgnore
	public String getAddrId() { return orderAddrId == null ? null : orderAddrId.toString(); }

    @com.fasterxml.jackson.annotation.JsonProperty(access=com.fasterxml.jackson.annotation.JsonProperty.Access.READ_ONLY)
    public String getUnavailableReason() {
        return provinceId == null || provinceId <= 0 || cityId == null || cityId <= 0 || areaId == null || areaId <= 0 ? "历史订单地址快照没有完整地区ID" : null;
    }

	public void setOrderAddrId(Long orderAddrId) {
		this.orderAddrId = orderAddrId;
	}

	public Long getUserId() {
		return userId;
	}

	public void setUserId(Long userId) {
		this.userId = userId;
	}

	public String getConsignee() {
		return consignee;
	}

	public void setConsignee(String consignee) {
		this.consignee = consignee;
	}

	public Long getProvinceId() {
		return provinceId == null || provinceId <= 0 ? null : provinceId;
	}

	public void setProvinceId(Long provinceId) {
		this.provinceId = provinceId;
	}

	public String getProvince() {
		return province;
	}

	public void setProvince(String province) {
		this.province = province;
	}

	public Long getCityId() {
		return cityId == null || cityId <= 0 ? null : cityId;
	}

	public void setCityId(Long cityId) {
		this.cityId = cityId;
	}

	public String getCity() {
		return city;
	}

	public void setCity(String city) {
		this.city = city;
	}

	public Long getAreaId() {
		return areaId == null || areaId <= 0 ? null : areaId;
	}

	public void setAreaId(Long areaId) {
		this.areaId = areaId;
	}

	public String getArea() {
		return area;
	}

	public void setArea(String area) {
		this.area = area;
	}

	public String getAddr() {
		return addr;
	}

	public void setAddr(String addr) {
		this.addr = addr;
	}

	public String getPostCode() {
		return postCode;
	}

	public void setPostCode(String postCode) {
		this.postCode = postCode;
	}

	public String getMobile() {
		return mobile;
	}

	public void setMobile(String mobile) {
		this.mobile = mobile;
	}

	@Override
	@JsonIgnore
	public Date getCreateTime() { return super.getCreateTime(); }

	@Override
	@JsonIgnore
	public Date getUpdateTime() { return super.getUpdateTime(); }

	@Override
	public String toString() {
		return "OrderAddrVO{" +
				"orderAddrId=" + orderAddrId +
				",createTime=" + createTime +
				",updateTime=" + updateTime +
				",userId=" + userId +
				",consignee=" + consignee +
				",provinceId=" + provinceId +
				",province=" + province +
				",cityId=" + cityId +
				",city=" + city +
				",areaId=" + areaId +
				",area=" + area +
				",addr=" + addr +
				",postCode=" + postCode +
				",mobile=" + mobile +
				'}';
	}
}
