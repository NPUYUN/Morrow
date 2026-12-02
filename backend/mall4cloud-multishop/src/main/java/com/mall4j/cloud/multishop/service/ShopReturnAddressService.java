package com.mall4j.cloud.multishop.service;

import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.api.auth.constant.SysTypeEnum;
import com.mall4j.cloud.api.leaf.feign.SegmentFeignClient;
import com.mall4j.cloud.api.multishop.vo.ShopReturnAddressVO;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.multishop.dto.ReturnAddressWrite;
import com.mall4j.cloud.multishop.mapper.ShopReturnAddressMapper;
import com.mall4j.cloud.multishop.model.ShopReturnAddress;
import com.mall4j.cloud.multishop.vo.ReturnAddressVO;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.Objects;
import java.util.regex.Pattern;

@Service
public class ShopReturnAddressService {
    private static final Pattern ID=Pattern.compile("^[1-9][0-9]{0,18}$"), PHONE=Pattern.compile("^\\+?[0-9]{7,20}$");
    private final ShopReturnAddressMapper mapper; private final SegmentFeignClient segment;
    public ShopReturnAddressService(ShopReturnAddressMapper mapper,SegmentFeignClient segment){this.mapper=mapper;this.segment=segment;}
    public ReturnAddressVO getMine(){UserInfoInTokenBO u=requireMerchant();return toPublic(mapper.getByShopId(u.getTenantId()));}
    public ShopReturnAddressVO getInternal(Long shopId){if(shopId==null||shopId<=0)throw ApiV1Exception.rejected("NOT_FOUND");return toInternal(mapper.getByShopId(shopId));}
    @Transactional(rollbackFor=Exception.class)
    public ReturnAddressVO saveMine(ReturnAddressWrite r){
        UserInfoInTokenBO u=requireMerchant();validate(r);ShopReturnAddress old=mapper.getByShopId(u.getTenantId());
        if(old==null){
            if(r.getVersion()!=0)throw ApiV1Exception.rejected("VERSION_CONFLICT");
            ServerResponseEntity<Long> id=segment.getSegmentId("mall4cloud-shop-return-address");
            if(id==null||!id.isSuccess()||id.getData()==null||id.getData()<=0)throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
            ShopReturnAddress a=fromRequest(r,u.getTenantId());a.setAddrId(id.getData());
            try{if(mapper.insert(a)!=1)throw ApiV1Exception.rejected("VERSION_CONFLICT");}catch(DuplicateKeyException e){throw ApiV1Exception.rejected("VERSION_CONFLICT");}
        }else{
            if(!Objects.equals(old.getVersion(),r.getVersion()))throw ApiV1Exception.rejected("VERSION_CONFLICT");
            ShopReturnAddress a=fromRequest(r,u.getTenantId());a.setAddrId(old.getAddrId());
            if(mapper.updateAtVersion(a,r.getVersion())!=1)throw ApiV1Exception.rejected("VERSION_CONFLICT");
        }
        return toPublic(mapper.getByShopId(u.getTenantId()));
    }
    private UserInfoInTokenBO requireMerchant(){UserInfoInTokenBO u=AuthUserContext.get();if(u==null||u.getUserId()==null||u.getUserId()<=0||!Objects.equals(u.getSysType(),SysTypeEnum.MULTISHOP.value())||u.getTenantId()==null||u.getTenantId()<=0)throw ApiV1Exception.rejected("FORBIDDEN");return u;}
    private void validate(ReturnAddressWrite r){
        if(r==null)throw ApiV1Exception.fieldError("VALIDATION_FAILED","body","退货地址不能为空");
        if(!r.getUnknownFields().isEmpty())throw ApiV1Exception.fieldError("VALIDATION_FAILED",r.getUnknownFields().get(0),"未知字段");
        if(r.getVersion()==null||r.getVersion()<0||r.getVersion()==Integer.MAX_VALUE)throw ApiV1Exception.fieldError("VALIDATION_FAILED","version","version范围无效");
        req(r.getConsignee(),2,20,"consignee");if(r.getMobile()==null||!PHONE.matcher(r.getMobile()).matches())throw ApiV1Exception.fieldError("VALIDATION_FAILED","mobile","联系电话格式无效");
        parse(r.getProvinceId(),"provinceId");parse(r.getCityId(),"cityId");parse(r.getAreaId(),"areaId");req(r.getProvince(),1,30,"province");req(r.getCity(),1,30,"city");req(r.getArea(),1,30,"area");req(r.getAddr(),5,100,"addr");
        if(r.getIsDefault()==null||r.getIsDefault()<0||r.getIsDefault()>1)throw ApiV1Exception.fieldError("VALIDATION_FAILED","isDefault","isDefault只允许0或1");
        if(r.getPostCode()!=null&&!r.getPostCode().isEmpty()&&!r.getPostCode().matches("^[0-9]{1,6}$"))throw ApiV1Exception.fieldError("VALIDATION_FAILED","postCode","邮编最多6位数字");
    }
    private void req(String s,int min,int max,String f){if(s==null||s.codePointCount(0,s.length())<min||s.codePointCount(0,s.length())>max||s.chars().anyMatch(Character::isISOControl))throw ApiV1Exception.fieldError("VALIDATION_FAILED",f,"字段长度无效");}
    private Long parse(String s,String f){if(s==null||!ID.matcher(s).matches())throw ApiV1Exception.fieldError("VALIDATION_FAILED",f,"必须为正十进制字符串");try{return Long.parseLong(s);}catch(NumberFormatException e){throw ApiV1Exception.fieldError("VALIDATION_FAILED",f,"超出Long范围");}}
    private ShopReturnAddress fromRequest(ReturnAddressWrite r,long shop){ShopReturnAddress a=new ShopReturnAddress();a.setShopId(shop);a.setConsignee(r.getConsignee());a.setMobile(r.getMobile());a.setProvinceId(parse(r.getProvinceId(),"provinceId"));a.setCityId(parse(r.getCityId(),"cityId"));a.setAreaId(parse(r.getAreaId(),"areaId"));a.setProvince(r.getProvince());a.setCity(r.getCity());a.setArea(r.getArea());a.setAddr(r.getAddr());a.setPostCode(r.getPostCode());return a;}
    private ReturnAddressVO toPublic(ShopReturnAddress a){if(a==null)return null;ReturnAddressVO v=new ReturnAddressVO();v.setAddrId(a.getAddrId().toString());v.setVersion(a.getVersion());v.setConsignee(a.getConsignee());v.setMobile(a.getMobile());v.setProvinceId(a.getProvinceId().toString());v.setCityId(a.getCityId().toString());v.setAreaId(a.getAreaId().toString());v.setProvince(a.getProvince());v.setCity(a.getCity());v.setArea(a.getArea());v.setAddr(a.getAddr());v.setPostCode(a.getPostCode());v.setIsDefault(0);return v;}
    private ShopReturnAddressVO toInternal(ShopReturnAddress a){if(a==null)return null;ShopReturnAddressVO v=new ShopReturnAddressVO();v.setAddrId(a.getAddrId());v.setShopId(a.getShopId());v.setVersion(a.getVersion());v.setConsignee(a.getConsignee());v.setMobile(a.getMobile());v.setProvinceId(a.getProvinceId().toString());v.setCityId(a.getCityId().toString());v.setAreaId(a.getAreaId().toString());v.setProvince(a.getProvince());v.setCity(a.getCity());v.setArea(a.getArea());v.setAddr(a.getAddr());v.setPostCode(a.getPostCode());v.setIsDefault(0);return v;}
}
