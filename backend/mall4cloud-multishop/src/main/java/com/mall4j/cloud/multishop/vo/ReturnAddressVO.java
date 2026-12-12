package com.mall4j.cloud.multishop.vo;

import com.fasterxml.jackson.annotation.JsonInclude;

@JsonInclude(JsonInclude.Include.ALWAYS)
public class ReturnAddressVO {
    private String addrId,consignee,mobile,provinceId,cityId,areaId,province,city,area,addr,postCode;
    private Integer version;
    private Integer isDefault=0;
    public String getAddrId(){return addrId;} public void setAddrId(String v){addrId=v;}
    public Integer getVersion(){return version;} public void setVersion(Integer v){version=v;}
    public String getConsignee(){return consignee;} public void setConsignee(String v){consignee=v;}
    public String getMobile(){return mobile;} public void setMobile(String v){mobile=v;}
    public String getProvinceId(){return provinceId;} public void setProvinceId(String v){provinceId=v;}
    public String getCityId(){return cityId;} public void setCityId(String v){cityId=v;}
    public String getAreaId(){return areaId;} public void setAreaId(String v){areaId=v;}
    public String getProvince(){return province;} public void setProvince(String v){province=v;}
    public String getCity(){return city;} public void setCity(String v){city=v;}
    public String getArea(){return area;} public void setArea(String v){area=v;}
    public String getAddr(){return addr;} public void setAddr(String v){addr=v;}
    public Integer getIsDefault(){return isDefault;} public void setIsDefault(Integer v){isDefault=v;}
    public String getPostCode(){return postCode;} public void setPostCode(String v){postCode=v;}
    public String getUnavailableReason(){return null;}
}
