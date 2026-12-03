package com.mall4j.cloud.product.mapper;

import com.mall4j.cloud.product.model.AftersaleRestockClaim;
import com.mall4j.cloud.product.model.SkuOwner;
import org.apache.ibatis.annotations.Param;

public interface AftersaleRestockMapper {
    SkuOwner getSkuOwner(@Param("skuId") Long skuId);
    int insertClaim(@Param("claim") AftersaleRestockClaim claim);
    AftersaleRestockClaim lockClaim(@Param("businessId") String businessId);
    int completeClaim(@Param("businessId") String businessId);
}
