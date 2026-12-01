package com.mall4j.cloud.product.mapper;

import com.mall4j.cloud.product.model.InventoryAdjustmentClaim;
import com.mall4j.cloud.product.model.InventoryLedgerRow;
import com.mall4j.cloud.product.model.SkuOwner;
import com.mall4j.cloud.product.vo.InventoryItemVO;
import org.apache.ibatis.annotations.Param;

import java.util.List;

public interface InventoryMapper {
    List<InventoryItemVO> listInventory(@Param("shopId") Long shopId, @Param("keyword") String keyword,
                                        @Param("spuId") Long spuId, @Param("lowStockOnly") Boolean lowStockOnly,
                                        @Param("limit") Integer limit, @Param("offset") Long offset);
    Long countInventory(@Param("shopId") Long shopId, @Param("keyword") String keyword,
                        @Param("spuId") Long spuId, @Param("lowStockOnly") Boolean lowStockOnly);
    SkuOwner getSkuOwner(@Param("skuId") Long skuId, @Param("shopId") Long shopId);
    int insertAdjustmentClaim(@Param("shopId") Long shopId, @Param("userId") Long userId,
                              @Param("key") String key, @Param("requestHash") String requestHash);
    InventoryAdjustmentClaim getAdjustmentClaimForUpdate(@Param("shopId") Long shopId,
                                                          @Param("userId") Long userId,
                                                          @Param("key") String key);
    int completeAdjustmentClaim(@Param("shopId") Long shopId, @Param("userId") Long userId,
                                @Param("key") String key, @Param("requestHash") String requestHash,
                                @Param("resultJson") String resultJson);
    List<InventoryLedgerRow> listLedger(@Param("shopId") Long shopId, @Param("skuId") Long skuId,
                                        @Param("kind") String kind, @Param("limit") Integer limit,
                                        @Param("offset") Long offset);
    Long countLedger(@Param("shopId") Long shopId, @Param("skuId") Long skuId, @Param("kind") String kind);
}
