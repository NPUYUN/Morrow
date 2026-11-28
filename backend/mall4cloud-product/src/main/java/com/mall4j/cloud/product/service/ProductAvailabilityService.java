package com.mall4j.cloud.product.service;

import com.mall4j.cloud.api.product.vo.ProductAvailabilityVO;

/** Shared server-side saleability check for cart mutations, cart display and checkout. */
public interface ProductAvailabilityService {

    ProductAvailabilityVO getSpuSaleability(Long spuId);

    ProductAvailabilityVO checkAvailability(Long spuId, Long skuId, Integer count);
}
