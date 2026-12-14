package com.mall4j.cloud.product.service;

import com.mall4j.cloud.api.product.vo.ProductAvailabilityVO;
import com.mall4j.cloud.api.product.vo.SpuVO;

/** Shared server-side saleability check for cart mutations, cart display and checkout. */
public interface ProductAvailabilityService {

    ProductAvailabilityVO getSpuSaleability(Long spuId);

    /** Evaluate an authoritative transaction-local product without consulting its cache. */
    ProductAvailabilityVO getSpuSaleabilityForSnapshot(SpuVO spu);

    ProductAvailabilityVO checkAvailability(Long spuId, Long skuId, Integer count);
}
