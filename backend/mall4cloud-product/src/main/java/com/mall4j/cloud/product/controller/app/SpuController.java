package com.mall4j.cloud.product.controller.app;

import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.security.BusinessAccess;
import com.mall4j.cloud.product.mapper.SkuStockMapper;
import com.mall4j.cloud.product.model.SkuStock;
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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.HashMap;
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
    private SkuStockMapper skuStockMapper;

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
        if (spuId == null || spuId <= 0) {
            throw ApiV1Exception.fieldError("VALIDATION_FAILED", "spuId", "商品编号必须为正整数");
        }
        SpuVO spu = spuService.getBySpuId(spuId);
        if (spu == null) {
            return ServerResponseEntity.fail(ResponseEnum.SPU_NOT_EXIST);
        }
        SpuAppVO spuAppVO = new SpuAppVO();
        spuAppVO.setSpuId(spu.getSpuId());
        spuAppVO.setShopId(spu.getShopId());
        spuAppVO.setName(spu.getName());
        spuAppVO.setSellingPoint(spu.getSellingPoint() == null ? "" : spu.getSellingPoint());
        spuAppVO.setDetail(spu.getDetail() == null ? "" : spu.getDetail());
        spuAppVO.setPriceFee(spu.getPriceFee());
        spuAppVO.setMarketPriceFee(spu.getMarketPriceFee());
        spuAppVO.setMainImgUrl(spu.getMainImgUrl());
        spuAppVO.setImgUrls(spu.getImgUrls() == null || spu.getImgUrls().isBlank() ? spu.getMainImgUrl() : spu.getImgUrls());
        spuAppVO.setAttributes(spu.getSpuAttrValues() == null ? List.of() : spu.getSpuAttrValues().stream()
                .filter(attr -> attr.getAttrName() != null && !attr.getAttrName().isBlank()
                        && attr.getAttrValueName() != null && !attr.getAttrValueName().isBlank())
                .map(attr -> new SpuAppVO.Attribute(attr.getAttrName(), attr.getAttrValueName())).toList());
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
        com.mall4j.cloud.api.product.vo.ProductAvailabilityVO saleability = productAvailabilityService.getSpuSaleability(spuId);
        spuAppVO.setSaleStatus(saleability.getSaleStatus());
        spuAppVO.setUnavailableReason(saleability.getUnavailableReason());
        boolean available = Boolean.TRUE.equals(saleability.getAvailable());
        List<SpuAppVO.PublicSku> skus = publicSkus(spu, available);
        spuAppVO.setSkus(skus);
        if (available && !skus.isEmpty()) {
            spuAppVO.setPriceFee(skus.stream().mapToLong(SpuAppVO.PublicSku::priceFee).min().orElseThrow());
        }
        spuAppVO.setReviewSummary(consumerReviewService.summary(spuId));
        return ServerResponseEntity.success(spuAppVO);
    }

    private List<SpuAppVO.PublicSku> publicSkus(SpuVO spu, boolean available) {
        List<SkuAppVO> variants = skuService.getSkuBySpuId(spu.getSpuId());
        if (variants.isEmpty()) return List.of();
        Map<Long, SkuStock> inventory = new HashMap<>();
        for (SkuStock stock : skuStockMapper.listActiveBySpuId(spu.getSpuId())) {
            inventory.put(stock.getSkuId(), stock);
        }
        Long user = available ? BusinessAccess.optionalConsumer() : null;
        // Never put per-user prices or changing inventory into the shared SKU cache.
        return variants.stream().map(sku -> {
            SkuStock stock = inventory.get(sku.getSkuId());
            if (stock == null || stock.getStock() == null || stock.getLockStock() == null
                    || stock.getActualStock() == null || stock.getVersion() == null) {
                throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
            }
            Long price = available ? consumerPrices.sku(user, sku.getSkuId(), 1).effectivePriceFee() : sku.getPriceFee();
            String image = sku.getImgUrl() == null || sku.getImgUrl().isBlank() ? spu.getMainImgUrl() : sku.getImgUrl();
            String properties = sku.getProperties() == null || sku.getProperties().isBlank() ? "-" : sku.getProperties();
            return new SpuAppVO.PublicSku(sku.getSkuId().toString(), sku.getSkuName(), properties,
                    price, sku.getMarketPriceFee(), stock.getStock(), stock.getLockStock(),
                    stock.getActualStock(), image, stock.getVersion());
        }).toList();
    }
}
