package com.mall4j.cloud.user.model;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.util.LinkedHashMap;
import java.util.Map;

/** Read model only: address writes retain the existing JDBC locks and version CAS. */
@TableName("user_addr")
public class ConsumerAddressRow {
    @TableId(value = "addr_id", type = IdType.INPUT) private Long addrId;
    @TableField("user_id") private Long userId;
    @TableField("consignee") private String consignee;
    @TableField("mobile") private String mobile;
    @TableField("province_id") private Long provinceId;
    @TableField("city_id") private Long cityId;
    @TableField("area_id") private Long areaId;
    @TableField("province") private String province;
    @TableField("city") private String city;
    @TableField("area") private String area;
    @TableField("addr") private String addr;
    @TableField("post_code") private String postCode;
    @TableField("is_default") private Integer isDefault;
    @TableField("version") private Long version;

    public Long getAddrId() { return addrId; }
    public void setAddrId(Long value) { this.addrId = value; }
    public Long getUserId() { return userId; }
    public void setUserId(Long value) { this.userId = value; }
    public String getConsignee() { return consignee; }
    public void setConsignee(String value) { this.consignee = value; }
    public String getMobile() { return mobile; }
    public void setMobile(String value) { this.mobile = value; }
    public Long getProvinceId() { return provinceId; }
    public void setProvinceId(Long value) { this.provinceId = value; }
    public Long getCityId() { return cityId; }
    public void setCityId(Long value) { this.cityId = value; }
    public Long getAreaId() { return areaId; }
    public void setAreaId(Long value) { this.areaId = value; }
    public String getProvince() { return province; }
    public void setProvince(String value) { this.province = value; }
    public String getCity() { return city; }
    public void setCity(String value) { this.city = value; }
    public String getArea() { return area; }
    public void setArea(String value) { this.area = value; }
    public String getAddr() { return addr; }
    public void setAddr(String value) { this.addr = value; }
    public String getPostCode() { return postCode; }
    public void setPostCode(String value) { this.postCode = value; }
    public Integer getIsDefault() { return isDefault; }
    public void setIsDefault(Integer value) { this.isDefault = value; }
    public Long getVersion() { return version; }
    public void setVersion(Long value) { this.version = value; }

    public Map<String, Object> columns() {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("addr_id", addrId); row.put("user_id", userId);
        row.put("consignee", consignee); row.put("mobile", mobile);
        row.put("province_id", provinceId); row.put("city_id", cityId); row.put("area_id", areaId);
        row.put("province", province); row.put("city", city); row.put("area", area);
        row.put("addr", addr); row.put("post_code", postCode);
        row.put("is_default", isDefault); row.put("version", version);
        return row;
    }
}
