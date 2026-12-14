package com.mall4j.cloud.multishop.service;

import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.api.leaf.feign.SegmentFeignClient;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.multishop.dto.ReturnAddressWrite;
import com.mall4j.cloud.multishop.mapper.ShopReturnAddressMapper;
import com.mall4j.cloud.multishop.model.ShopReturnAddress;
import com.mall4j.cloud.multishop.service.ShopReturnAddressService;
import com.mall4j.cloud.multishop.vo.ReturnAddressVO;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class ShopReturnAddressServiceTest {
    private final ShopReturnAddressMapper mapper=mock(ShopReturnAddressMapper.class);
    private final SegmentFeignClient segment=mock(SegmentFeignClient.class);
    private final ShopReturnAddressService service=new ShopReturnAddressService(mapper,segment);

    @BeforeEach void setMerchant(){
        UserInfoInTokenBO identity=new UserInfoInTokenBO();identity.setUserId(20L);identity.setSysType(1);identity.setTenantId(77L);
        AuthUserContext.set(identity);
    }
    @AfterEach void clearIdentity(){AuthUserContext.clean();}

    @Test void firstAddressUsesServerLeafIdAndIsStoredInShopOwnedTable(){
        ShopReturnAddress stored=new ShopReturnAddress();stored.setAddrId(8100L);stored.setShopId(77L);stored.setVersion(1);
        stored.setConsignee("退货联系人");stored.setMobile("13800000000");stored.setProvinceId(1L);stored.setCityId(2L);stored.setAreaId(3L);
        stored.setProvince("陕西省");stored.setCity("西安市");stored.setArea("长安区");stored.setAddr("校内示例退货地址");
        when(mapper.getByShopId(77L)).thenReturn(null,stored);
        when(segment.getSegmentId("mall4cloud-shop-return-address")).thenReturn(ServerResponseEntity.success(8100L));
        when(mapper.insert(any())).thenReturn(1);

        ReturnAddressVO result=service.saveMine(address(0));

        assertEquals("8100",result.getAddrId());assertEquals(1,result.getVersion());
        verify(mapper).insert(argThat(row->row.getAddrId()==8100L&&row.getShopId()==77L));
        verify(mapper,never()).updateAtVersion(any(),any());
    }

    @Test void firstAddressRejectsInventedVersionAndDoesNotAllocateAnId(){
        when(mapper.getByShopId(77L)).thenReturn(null);

        ApiV1Exception conflict=assertThrows(ApiV1Exception.class,()->service.saveMine(address(1)));

        assertEquals("VERSION_CONFLICT",conflict.getCode());
        verifyNoInteractions(segment);
        verify(mapper,never()).insert(any());
    }

    @Test void addressUpdatesRequireTheCurrentVersionAndRemainTenantScoped(){
        ShopReturnAddress current=new ShopReturnAddress();current.setAddrId(8100L);current.setShopId(77L);current.setVersion(4);
        when(mapper.getByShopId(77L)).thenReturn(current);

        ApiV1Exception conflict=assertThrows(ApiV1Exception.class,()->service.saveMine(address(3)));

        assertEquals("VERSION_CONFLICT",conflict.getCode());
        verify(mapper).getByShopId(77L);
        verify(mapper,never()).updateAtVersion(any(),any());
    }

    @Test void concurrentAddressUpdateLosingTheVersionCompareAndSetReturnsConflict(){
        ShopReturnAddress current=new ShopReturnAddress();current.setAddrId(8100L);current.setShopId(77L);current.setVersion(4);
        when(mapper.getByShopId(77L)).thenReturn(current);
        when(mapper.updateAtVersion(any(),eq(4))).thenReturn(0);

        ApiV1Exception conflict=assertThrows(ApiV1Exception.class,()->service.saveMine(address(4)));

        assertEquals("VERSION_CONFLICT",conflict.getCode());
        verify(mapper).updateAtVersion(argThat(row->row.getAddrId()==8100L&&row.getShopId()==77L),eq(4));
        verifyNoInteractions(segment);
    }

    @Test void consumerIdentityCannotReadOrWriteAShopReturnAddress(){
        UserInfoInTokenBO consumer=new UserInfoInTokenBO();consumer.setUserId(7L);consumer.setSysType(0);consumer.setTenantId(77L);
        AuthUserContext.set(consumer);

        assertEquals("FORBIDDEN",assertThrows(ApiV1Exception.class,service::getMine).getCode());
        assertEquals("FORBIDDEN",assertThrows(ApiV1Exception.class,()->service.saveMine(address(0))).getCode());
        verifyNoInteractions(mapper,segment);
    }

    @Test void returnAddressKeepsContractNullsAndEmptyPostCodeUnderNonEmptySerialization(){
        ReturnAddressVO address=new ReturnAddressVO();address.setPostCode("");
        var json=new ObjectMapper().setSerializationInclusion(JsonInclude.Include.NON_EMPTY).valueToTree(address);
        assertTrue(json.has("postCode"));assertEquals("",json.get("postCode").asText());
        assertTrue(json.has("unavailableReason"));assertTrue(json.get("unavailableReason").isNull());
    }

    private ReturnAddressWrite address(int version){
        ReturnAddressWrite value=new ReturnAddressWrite();value.setVersion(version);value.setConsignee("退货联系人");
        value.setMobile("13800000000");value.setProvinceId("1");value.setCityId("2");value.setAreaId("3");
        value.setProvince("陕西省");value.setCity("西安市");value.setArea("长安区");value.setAddr("校内示例退货地址");
        value.setIsDefault(0);value.setPostCode("710000");return value;
    }
}
