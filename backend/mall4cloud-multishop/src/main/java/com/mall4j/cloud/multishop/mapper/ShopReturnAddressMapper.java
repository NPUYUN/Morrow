package com.mall4j.cloud.multishop.mapper;

import com.mall4j.cloud.multishop.model.ShopReturnAddress;
import org.apache.ibatis.annotations.Param;

public interface ShopReturnAddressMapper {
    ShopReturnAddress getByShopId(@Param("shopId") Long shopId);
    int insert(@Param("address") ShopReturnAddress address);
    int updateAtVersion(@Param("address") ShopReturnAddress address, @Param("expectedVersion") Integer expectedVersion);
}
