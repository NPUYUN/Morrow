package com.mall4j.cloud.product.service.impl;

import com.mall4j.cloud.api.multishop.feign.ShopDetailFeignClient;
import com.mall4j.cloud.api.multishop.vo.ShopDetailVO;
import com.mall4j.cloud.api.product.constant.ProductSaleStatusEnum;
import com.mall4j.cloud.api.product.vo.CategoryVO;
import com.mall4j.cloud.api.product.vo.ProductAvailabilityVO;
import com.mall4j.cloud.api.product.vo.SkuVO;
import com.mall4j.cloud.api.product.vo.SpuVO;
import com.mall4j.cloud.common.constant.StatusEnum;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.product.mapper.CategoryMapper;
import com.mall4j.cloud.product.mapper.SkuStockMapper;
import com.mall4j.cloud.product.model.SkuStock;
import com.mall4j.cloud.product.service.ProductAvailabilityService;
import com.mall4j.cloud.product.service.SkuService;
import com.mall4j.cloud.product.service.SpuService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.Collections;
import java.util.Objects;

/**
 * One saleability policy used by product details, the consumer cart and the internal
 * product contract used by checkout. sku_stock.stock is already the sellable amount;
 * this service does not subtract lock_stock a second time.
 */
@Service
public class ProductAvailabilityServiceImpl implements ProductAvailabilityService {

    @Autowired
    private SpuService spuService;
    @Autowired
    private SkuService skuService;
    @Autowired
    private SkuStockMapper skuStockMapper;
    @Autowired
    private CategoryMapper categoryMapper;
    @Autowired
    private ShopDetailFeignClient shopDetailFeignClient;

    @Override
    public ProductAvailabilityVO getSpuSaleability(Long spuId) {
        SpuVO spu = spuId == null ? null : spuService.getBySpuId(spuId);
        ProductAvailabilityVO result = baseResult(spuId, spu);
        result.setAvailable(Objects.equals(result.getSaleStatus(), ProductSaleStatusEnum.ON_SALE.name()));
        return result;
    }

    @Override
    public ProductAvailabilityVO getSpuSaleabilityForSnapshot(SpuVO spu) {
        ProductAvailabilityVO result = baseResult(spu == null ? null : spu.getSpuId(), spu);
        result.setAvailable(Objects.equals(result.getSaleStatus(), ProductSaleStatusEnum.ON_SALE.name()));
        return result;
    }

    @Override
    public ProductAvailabilityVO checkAvailability(Long spuId, Long skuId, Integer count) {
        SpuVO spu = spuId == null ? null : spuService.getBySpuId(spuId);
        ProductAvailabilityVO result = baseResult(spuId, spu);
        result.setSkuId(skuId);

        SkuVO sku = skuId == null ? null : skuService.getSkuBySkuId(skuId);
        SkuStock stock = skuId == null ? null : skuStockMapper.getBySkuId(skuId);
        result.setAvailableStock(stock == null || stock.getStock() == null ? 0 : Math.max(0, stock.getStock()));

        if (sku == null) {
            result.setAvailableStock(0);
            result.setSkuPriceFee(null);
            result.setAvailable(false);
            if (result.getUnavailableReason() == null) {
                result.setUnavailableReason("商品规格已不存在，无法购买");
            }
            return result;
        }
        result.setSkuPriceFee(sku.getPriceFee());

        if (!Objects.equals(sku.getSpuId(), spuId)) {
            result.setAvailableStock(0);
            result.setSkuPriceFee(null);
            result.setAvailable(false);
            if (result.getUnavailableReason() == null) {
                result.setUnavailableReason("商品规格与商品不匹配，无法购买");
            }
            return result;
        }
        if (!Objects.equals(sku.getStatus(), StatusEnum.ENABLE.value())) {
            result.setAvailable(false);
            if (result.getUnavailableReason() == null) {
                result.setUnavailableReason("商品规格已下架，暂不可购买");
            }
            return result;
        }
        if (!Objects.equals(result.getSaleStatus(), ProductSaleStatusEnum.ON_SALE.name())) {
            result.setAvailable(false);
            return result;
        }
        if (count == null || count < 1) {
            result.setAvailable(false);
            result.setUnavailableReason("购买数量必须为正整数");
            return result;
        }
        if (stock == null || stock.getStock() == null || stock.getStock() < count) {
            result.setAvailable(false);
            result.setOutOfStock(true);
            result.setUnavailableReason("库存不足，当前可售库存为" + result.getAvailableStock() + "件");
            return result;
        }

        result.setWeightKg(sku.getWeight());
        result.setVolumeM3(sku.getVolume());
        result.setAvailable(true);
        return result;
    }

    private ProductAvailabilityVO baseResult(Long requestedSpuId, SpuVO spu) {
        ProductAvailabilityVO result = new ProductAvailabilityVO();
        result.setSpuId(requestedSpuId);
        if (spu != null) {
            result.setShopId(spu.getShopId());
        }
        result.setAvailableStock(0);
        result.setAvailable(false);

        if (spu == null) {
            result.setSaleStatus(ProductSaleStatusEnum.OFF_SHELF.name());
            result.setUnavailableReason("商品已不存在，无法购买");
            return result;
        }

        if (Objects.equals(spu.getStatus(), StatusEnum.DELETE.value())) {
            result.setSaleStatus(ProductSaleStatusEnum.DELETED.name());
            result.setUnavailableReason("商品已删除，无法购买");
            return result;
        }

        if (!"APPROVED".equals(spu.getReviewStatus())) {
            if ("PENDING".equals(spu.getReviewStatus())) {
                result.setSaleStatus(ProductSaleStatusEnum.REVIEWING.name());
                result.setUnavailableReason("商品审核中，暂不可购买");
            } else if ("REJECTED".equals(spu.getReviewStatus())) {
                result.setSaleStatus(ProductSaleStatusEnum.REJECTED.name());
                result.setUnavailableReason("商品审核未通过，暂不可购买");
            } else {
                result.setSaleStatus(ProductSaleStatusEnum.OFF_SHELF.name());
                result.setUnavailableReason("商品审核状态未确认，暂不可购买");
            }
            return result;
        }

        if (Objects.equals(spu.getStatus(), StatusEnum.WAIT_AUDIT.value())) {
            result.setSaleStatus(ProductSaleStatusEnum.REVIEWING.name());
            result.setUnavailableReason("商品审核中，暂不可购买");
            return result;
        }
        if (!Objects.equals(spu.getStatus(), StatusEnum.ENABLE.value())) {
            result.setSaleStatus(ProductSaleStatusEnum.OFF_SHELF.name());
            result.setUnavailableReason(Objects.equals(spu.getStatus(), StatusEnum.OFFLINE.value())
                    ? "商品违规下架，暂不可购买" : "商品已下架，暂不可购买");
            return result;
        }

        if (spu.getShopId() == null) {
            result.setSaleStatus(ProductSaleStatusEnum.SHOP_CLOSED.name());
            result.setUnavailableReason("店铺信息缺失，暂不可购买");
            return result;
        }
        if (spu.getShopId() != 0L) {
            ServerResponseEntity<java.util.List<ShopDetailVO>> shops;
            try {
                // listByShopIds currently selects only the display fields and leaves
                // shopStatus null. Use the existing richer internal endpoint so
                // checkout reflects the live shop status instead of rejecting all
                // merchant products as closed.
                shops = shopDetailFeignClient.getShopDetailByShopIdAndShopName(
                        Collections.singletonList(spu.getShopId()), "");
            } catch (RuntimeException exception) {
                result.setSaleStatus(ProductSaleStatusEnum.SHOP_CLOSED.name());
                result.setUnavailableReason("店铺状态暂不可确认，请稍后重试");
                return result;
            }
            ShopDetailVO shop = shops != null && shops.isSuccess() && shops.getData() != null
                    ? shops.getData().stream().filter(s -> Objects.equals(s.getShopId(), spu.getShopId())).findFirst().orElse(null)
                    : null;
            if (shop == null || !Objects.equals(shop.getShopStatus(), 1)) {
                result.setSaleStatus(ProductSaleStatusEnum.SHOP_CLOSED.name());
                result.setUnavailableReason(shop == null ? "店铺信息不可用，暂不可购买" : "店铺已停业，暂不可购买");
                return result;
            }
        }

        CategoryVO platformCategory = spu.getCategoryId() == null ? null
                : categoryMapper.getByIdAndShopId(spu.getCategoryId(), 0L);
        if (!enabled(platformCategory)) {
            result.setSaleStatus(ProductSaleStatusEnum.CATEGORY_DISABLED.name());
            result.setUnavailableReason("平台商品分类已停用，暂不可购买");
            return result;
        }
        if (spu.getShopId() != 0L) {
            CategoryVO shopCategory = spu.getShopCategoryId() == null ? null
                    : categoryMapper.getByIdAndShopId(spu.getShopCategoryId(), spu.getShopId());
            if (!enabled(shopCategory)) {
                result.setSaleStatus(ProductSaleStatusEnum.CATEGORY_DISABLED.name());
                result.setUnavailableReason("店铺商品分类已停用，暂不可购买");
                return result;
            }
        }

        result.setSaleStatus(ProductSaleStatusEnum.ON_SALE.name());
        return result;
    }

    private boolean enabled(CategoryVO category) {
        return category != null && Objects.equals(category.getStatus(), StatusEnum.ENABLE.value());
    }
}
