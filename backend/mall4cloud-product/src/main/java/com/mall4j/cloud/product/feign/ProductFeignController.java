package com.mall4j.cloud.product.feign;

import com.mall4j.cloud.api.multishop.bo.EsShopDetailBO;
import com.mall4j.cloud.api.multishop.feign.ShopDetailFeignClient;
import com.mall4j.cloud.api.product.bo.EsProductBO;
import com.mall4j.cloud.api.product.feign.ProductFeignClient;
import com.mall4j.cloud.api.product.vo.ProductAvailabilityVO;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.product.service.ProductAvailabilityService;
import com.mall4j.cloud.product.service.SpuService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Objects;

/**
 * @author FrozenWatermelon
 * @date 2020/11/27
 */
@RestController
public class ProductFeignController implements ProductFeignClient {

    @Autowired
    private SpuService spuService;
    @Autowired
    private ShopDetailFeignClient shopDetailFeignClient;
    @Autowired
    private ProductAvailabilityService productAvailabilityService;

    @Autowired private com.mall4j.cloud.product.service.SkuService cardSkus;
    @Autowired private com.mall4j.cloud.product.service.ConsumerPricingProjection cardPrices;
    @Override
    public ServerResponseEntity<List<com.mall4j.cloud.api.product.vo.ConsumerProductCardVO>> consumerCards(com.mall4j.cloud.api.product.dto.ConsumerCardQuery query) {
        if(query==null||query.kind()==null||!java.util.Set.of("SPU","SKU").contains(query.kind())||query.ids()==null||query.ids().size()>100||query.ids().stream().anyMatch(id->id==null||id<=0)||query.shopId()!=null&&query.shopId()<0)throw com.mall4j.cloud.common.exception.ApiV1Exception.rejected("VALIDATION_FAILED");
        var result=new java.util.ArrayList<com.mall4j.cloud.api.product.vo.ConsumerProductCardVO>();
        var loaded=new java.util.HashMap<Long,com.mall4j.cloud.api.product.vo.SpuVO>();
        var states=new java.util.HashMap<Long,ProductAvailabilityVO>();
        for(Long source:new java.util.LinkedHashSet<>(query.ids())) {
            var sku="SKU".equals(query.kind())?cardSkus.getSkuBySkuId(source):null;
            if("SKU".equals(query.kind())&&(sku==null||!Integer.valueOf(1).equals(sku.getStatus())))continue;
            Long spuId=sku==null?source:sku.getSpuId();
            var spu=loaded.computeIfAbsent(spuId,spuService::getBySpuId);if(spu==null)continue;
            if(query.shopId()!=null&&query.shopId()>0&&!Objects.equals(query.shopId(),spu.getShopId()))continue;
            var state=states.computeIfAbsent(spuId,productAvailabilityService::getSpuSaleability);
            if(!Boolean.TRUE.equals(state.getAvailable())||spu.getPriceFee()==null||spu.getPriceFee()<0)continue;
            boolean stock;
            if(sku!=null){var available=productAvailabilityService.checkAvailability(spuId,source,1);stock=available.getAvailableStock()!=null&&available.getAvailableStock()>0;}
            else {var extension=spuService.getSpuExtension(spuId);stock=extension!=null&&extension.getActualStock()!=null&&extension.getActualStock()>0;}
            long effective=sku==null?cardPrices.minimum(query.userId(),spuId):cardPrices.sku(query.userId(),source,1).effectivePriceFee();
            result.add(new com.mall4j.cloud.api.product.vo.ConsumerProductCardVO(source.toString(),spuId.toString(),spu.getShopId().toString(),spu.getName(),effective,spu.getMainImgUrl(),stock));
        }
        return ServerResponseEntity.success(result);
    }

    @Override
    public ServerResponseEntity<ProductAvailabilityVO> getSpuSaleability(Long spuId) {
        return ServerResponseEntity.success(productAvailabilityService.getSpuSaleability(spuId));
    }

    @Override
    public ServerResponseEntity<EsProductBO> loadEsProductBO(Long spuId) {
        EsProductBO esProductBO = spuService.loadEsProductBO(spuId);
        // 获取店铺信息
        ServerResponseEntity<EsShopDetailBO> shopDetailResponse = shopDetailFeignClient.getShopByShopId(esProductBO.getShopId());
        EsShopDetailBO shopDetail = shopDetailResponse.getData();
        esProductBO.setShopName(shopDetail.getShopName());
        esProductBO.setShopImg(shopDetail.getShopLogo());
        esProductBO.setShopType(shopDetail.getType());
        if (Objects.isNull(esProductBO.getSaleNum())) {
            esProductBO.setSaleNum(0);
        }
        return ServerResponseEntity.success(esProductBO);
    }

    @Override
    public ServerResponseEntity<List<Long>> getSpuIdsByShopCategoryIds(List<Long> shopCategoryIds) {
        return getSpuIdsBySpuUpdateDTO(shopCategoryIds, null, null, null);
    }

    @Override
    public ServerResponseEntity<List<Long>> getSpuIdsByCategoryIds(List<Long> categoryIds) {
        return getSpuIdsBySpuUpdateDTO(null, categoryIds, null, null);
    }

    @Override
    public ServerResponseEntity<List<Long>> getSpuIdsByBrandId(Long brandId) {
        return getSpuIdsBySpuUpdateDTO(null, null, brandId, null);
    }

    @Override
    public ServerResponseEntity<List<Long>> getSpuIdsByShopId(Long shopId) {
        return getSpuIdsBySpuUpdateDTO(null, null, null, shopId);
    }

    @Override
    public ServerResponseEntity<ProductAvailabilityVO> getAvailability(Long spuId, Long skuId, Integer count) {
        return ServerResponseEntity.success(productAvailabilityService.checkAvailability(spuId, skuId, count));
    }

    /**
     * 获取spuId列表
     * @param shopCategoryIds 店铺分类id列表
     * @param categoryIds 平台分类Id列表
     * @param brandId 品牌id
     * @param shopId 店铺id
     * @return
     */
    public ServerResponseEntity<List<Long>> getSpuIdsBySpuUpdateDTO(List<Long> shopCategoryIds, List<Long> categoryIds, Long brandId, Long shopId) {
        List<Long> spuIds = spuService.getSpuIdsBySpuUpdateDTO(shopCategoryIds, categoryIds, brandId, shopId);
        return ServerResponseEntity.success(spuIds);
    }
}
