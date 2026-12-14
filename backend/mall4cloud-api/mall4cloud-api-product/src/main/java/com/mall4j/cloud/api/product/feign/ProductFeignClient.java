package com.mall4j.cloud.api.product.feign;

import com.mall4j.cloud.api.product.bo.EsProductBO;
import com.mall4j.cloud.api.product.vo.ProductAvailabilityVO;
import com.mall4j.cloud.common.feign.FeignInsideAuthConfig;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.List;

/**
 * @author FrozenWatermelon
 * @date 2020/11/12
 */
@FeignClient(value = "mall4cloud-product",contextId = "product")
public interface ProductFeignClient {
    @org.springframework.web.bind.annotation.PostMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX+"/insider/product/consumerCards")
    ServerResponseEntity<List<com.mall4j.cloud.api.product.vo.ConsumerProductCardVO>> consumerCards(@org.springframework.web.bind.annotation.RequestBody com.mall4j.cloud.api.product.dto.ConsumerCardQuery query);


    @GetMapping(value = FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX + "/insider/product/getSpuSaleability")
    ServerResponseEntity<ProductAvailabilityVO> getSpuSaleability(@RequestParam("spuId") Long spuId);

    /**
     * 通过spuId需要搜索的商品
     * @param spuId spuid
     * @return es保存的商品信息
     */
    @GetMapping(value = FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX + "/insider/product/loadEsProductBO")
    ServerResponseEntity<EsProductBO> loadEsProductBO(@RequestParam("spuId") Long spuId);

    /**
     * 根据平台categoryId，获取spuId列表
     * @param shopCategoryIds
     * @return spuId列表
     */
    @GetMapping(value = FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX + "/insider/product/getSpuIdsByShopCategoryIds")
    ServerResponseEntity<List<Long>> getSpuIdsByShopCategoryIds(@RequestParam("shopCategoryIds")List<Long> shopCategoryIds);

    /**
     * 根据categoryId列表，获取spuId列表
     * @param categoryIds
     * @return spuId列表
     */
    @GetMapping(value = FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX + "/insider/product/getSpuIdsByCategoryIds")
    ServerResponseEntity<List<Long>> getSpuIdsByCategoryIds(@RequestParam("categoryIds")List<Long> categoryIds);

    /**
     * 根据brandId，获取spuId列表
     * @param brandId
     * @return spuId列表
     */
    @GetMapping(value = FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX + "/insider/product/getSpuIdsByBrandId")
    ServerResponseEntity<List<Long>> getSpuIdsByBrandId(@RequestParam("brandId")Long brandId);

    /**
     * 根据店铺id，获取spuId列表
     * @param shopId
     * @return spuId列表
     */
    @GetMapping(value = FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX + "/insider/product/getSpuIdsByShopId")
    ServerResponseEntity<List<Long>> getSpuIdsByShopId(@RequestParam("shopId")Long shopId);

    /**
     * Re-check current sale state, SKU ownership, price and available stock.
     * Checkout must call this with its authenticated user's requested quantity.
     */
    @GetMapping(value = FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX + "/insider/product/getAvailability")
    ServerResponseEntity<ProductAvailabilityVO> getAvailability(@RequestParam("spuId") Long spuId,
                                                                 @RequestParam("skuId") Long skuId,
                                                                 @RequestParam("count") Integer count);

}
