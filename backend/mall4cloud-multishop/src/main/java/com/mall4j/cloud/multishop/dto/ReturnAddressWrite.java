package com.mall4j.cloud.multishop.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.mall4j.cloud.multishop.util.StrictIntegerIntDeserializer;
import com.mall4j.cloud.multishop.util.StrictStringValueDeserializer;
import java.util.ArrayList;
import java.util.List;

public class ReturnAddressWrite {
    @JsonDeserialize(using = StrictStringValueDeserializer.class) private String consignee;
    @JsonDeserialize(using = StrictStringValueDeserializer.class) private String mobile;
    @JsonDeserialize(using = StrictStringValueDeserializer.class) private String provinceId;
    @JsonDeserialize(using = StrictStringValueDeserializer.class) private String cityId;
    @JsonDeserialize(using = StrictStringValueDeserializer.class) private String areaId;
    @JsonDeserialize(using = StrictStringValueDeserializer.class) private String province;
    @JsonDeserialize(using = StrictStringValueDeserializer.class) private String city;
    @JsonDeserialize(using = StrictStringValueDeserializer.class) private String area;
    @JsonDeserialize(using = StrictStringValueDeserializer.class) private String addr;
    @JsonDeserialize(using = StrictIntegerIntDeserializer.class) private Integer isDefault;
    @JsonDeserialize(using = StrictStringValueDeserializer.class) private String postCode;
    @JsonDeserialize(using = StrictIntegerIntDeserializer.class) private Integer version;
    private final List<String> unknownFields = new ArrayList<>();
    @JsonAnySetter public void unknown(String name, Object value) { unknownFields.add(name); }
    public List<String> getUnknownFields() { return unknownFields; }
    public String getConsignee() { return consignee; } public void setConsignee(String value) { consignee=value; }
    public String getMobile() { return mobile; } public void setMobile(String value) { mobile=value; }
    public String getProvinceId() { return provinceId; } public void setProvinceId(String value) { provinceId=value; }
    public String getCityId() { return cityId; } public void setCityId(String value) { cityId=value; }
    public String getAreaId() { return areaId; } public void setAreaId(String value) { areaId=value; }
    public String getProvince() { return province; } public void setProvince(String value) { province=value; }
    public String getCity() { return city; } public void setCity(String value) { city=value; }
    public String getArea() { return area; } public void setArea(String value) { area=value; }
    public String getAddr() { return addr; } public void setAddr(String value) { addr=value; }
    public Integer getIsDefault() { return isDefault; } public void setIsDefault(Integer value) { isDefault=value; }
    public String getPostCode() { return postCode; } public void setPostCode(String value) { postCode=value; }
    public Integer getVersion() { return version; } public void setVersion(Integer value) { version=value; }
}
