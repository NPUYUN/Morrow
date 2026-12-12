package com.mall4j.cloud.product.controller.app;

import com.mall4j.cloud.product.vo.app.*;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.response.ResponseEnum;
import com.mall4j.cloud.product.model.SpuExtension;
import com.mall4j.cloud.product.service.SkuService;
import com.mall4j.cloud.product.service.SpuService;
import com.mall4j.cloud.product.service.ProductAvailabilityService;
import com.mall4j.cloud.product.service.ConsumerReviewService;
import com.mall4j.cloud.api.product.vo.SpuVO;
import com.mall4j.cloud.product.vo.app.SkuAppVO;
import com.mall4j.cloud.product.vo.app.SpuAppVO;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.Operation;
import com.mall4j.cloud.common.util.BeanUtil;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.HashSet;
import java.util.Set;
import com.mall4j.cloud.api.multishop.feign.ShopDetailFeignClient;
import com.mall4j.cloud.api.product.vo.CategoryVO;
import com.mall4j.cloud.product.mapper.CategoryMapper;

/**
 * spu信息
 *
 * @author FrozenWatermelon
 * @date 2020-10-28 15:27:24
 */
@RestController("appSpuController")
@RequestMapping("/ua/spu")
@Tag(name = "app-spu信息")
public class SpuController {

    @Autowired
    private SpuService spuService;

    @Autowired
    private SkuService skuService;

    @Autowired
    private ProductAvailabilityService productAvailabilityService;

    @Autowired
    private ConsumerReviewService consumerReviewService;
    @Autowired private com.mall4j.cloud.product.service.ConsumerPricingProjection consumerPrices;

    @Autowired
    private CategoryMapper categoryMapper;

    @Autowired
    private ShopDetailFeignClient shopDetailFeignClient;



    @GetMapping("/prod_info")
    @Operation(summary = "商品详情信息" , description = "根据商品ID（prodId）获取商品信息")
    @Parameter(name = "spuId", description = "商品ID" , required = true)
    public ServerResponseEntity<SpuAppVO> prodInfo(@RequestParam("spuId") Long spuId) {

        SpuVO spu = spuService.getBySpuId(spuId);
        if (spu == null) {
            return ServerResponseEntity.fail(ResponseEnum.SPU_NOT_EXIST);
        }
        SpuAppVO spuAppVO = BeanUtil.map(spu, SpuAppVO.class);
        spuAppVO.setCategoryId(spu.getCategoryId());
        spuAppVO.setSupportsSevenDay(spu.getSupportsSevenDay());
        Long categoryId = spu.getCategoryId();
        Set<Long> visited = new HashSet<>();
        while (categoryId != null && categoryId > 0 && visited.add(categoryId) && visited.size() <= 3) {
            CategoryVO category = categoryMapper.getByIdAndShopId(categoryId, 0L);
            if (category == null) break;
            if (Integer.valueOf(0).equals(category.getLevel())) {
                spuAppVO.setPrimaryCategoryId(category.getCategoryId());
                break;
            }
            categoryId = category.getParentId();
        }
        if (Long.valueOf(0).equals(spu.getShopId())) {
            spuAppVO.setShopName("平台自营");
        } else if (spu.getShopId() != null) {
            try {
                ServerResponseEntity<String> name = shopDetailFeignClient.getShopNameByShopId(spu.getShopId());
                if (name != null && name.isSuccess() && name.getData() != null && !name.getData().isBlank())
                    spuAppVO.setShopName(name.getData());
            } catch (RuntimeException ignored) {
                // The product remains readable when the shop-name projection is unavailable.
            }
        }
        SpuExtension spuExtension = spuService.getSpuExtension(spuId);
        spuAppVO.setTotalStock(spuExtension == null || spuExtension.getActualStock() == null
                ? 0 : spuExtension.getActualStock());
        spuAppVO.setSaleNum(spuExtension == null || spuExtension.getSaleNum() == null
                ? 0 : spuExtension.getSaleNum());
        List<SkuAppVO> skuAppVO = skuService.getSkuBySpuId(spu.getSpuId());
        spuAppVO.setSkus(skuAppVO);
        com.mall4j.cloud.api.product.vo.ProductAvailabilityVO saleability = productAvailabilityService.getSpuSaleability(spuId);
        spuAppVO.setSaleStatus(saleability.getSaleStatus());
        spuAppVO.setUnavailableReason(saleability.getUnavailableReason());
        if(Boolean.TRUE.equals(saleability.getAvailable())){
            Long user=com.mall4j.cloud.common.security.BusinessAccess.optionalConsumer();
            for(var sku:skuAppVO)sku.setPriceFee(consumerPrices.sku(user,sku.getSkuId(),1).effectivePriceFee());
            if(!skuAppVO.isEmpty())spuAppVO.setPriceFee(skuAppVO.stream().mapToLong(SkuAppVO::getPriceFee).min().orElseThrow());
        }
        spuAppVO.setReviewSummary(consumerReviewService.summary(spuId));
        return ServerResponseEntity.success(spuAppVO);
    }
}
