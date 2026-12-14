package com.mall4j.cloud.product.service.impl;

import cn.hutool.core.collection.CollectionUtil;
import com.mall4j.cloud.api.product.vo.ProductAvailabilityVO;
import com.mall4j.cloud.common.cache.constant.CacheNames;
import com.mall4j.cloud.common.cache.util.CacheManagerUtil;
import com.mall4j.cloud.common.exception.Mall4cloudException;
import com.mall4j.cloud.common.order.vo.ShopCartItemVO;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.product.dto.shopcart.ChangeShopCartItemDTO;
import com.mall4j.cloud.product.dto.shopcart.CheckShopCartItemDTO;
import com.mall4j.cloud.product.mapper.ShopCartItemMapper;
import com.mall4j.cloud.product.mapper.SkuStockMapper;
import com.mall4j.cloud.product.model.ShopCartItem;
import com.mall4j.cloud.product.model.SkuStock;
import com.mall4j.cloud.product.service.ProductAvailabilityService;
import com.mall4j.cloud.product.service.SkuService;
import com.mall4j.cloud.product.service.ShopCartService;
import com.mall4j.cloud.product.util.ProductResponseErrors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * 购物车
 *
 * @author FrozenWatermelon
 * @date 2020-11-20 15:47:32
 */
@Service
public class ShopCartServiceImpl implements ShopCartService {

    @Autowired
    private ShopCartItemMapper shopCartItemMapper;

    @Autowired
    private CacheManagerUtil cacheManagerUtil;

    @Autowired
    private SkuStockMapper skuStockMapper;

    @Autowired
    private ProductAvailabilityService productAvailabilityService;

    @Autowired
    private SkuService skuService;
    @Autowired private com.mall4j.cloud.product.service.ConsumerPricingProjection consumerPrices;

    @Override
    @CacheEvict(cacheNames = CacheNames.SHOP_CART_ITEM_COUNT, key = "#userId")
    @Transactional(rollbackFor = Exception.class)
    public ServerResponseEntity<Void> deleteShopCartItemsByShopCartItemIds(Long userId,List<Long> shopCartItemIds) {
        if (userId == null || CollectionUtil.isEmpty(shopCartItemIds)) {
            return userId == null ? ServerResponseEntity.showFailMsg("消费者身份无效") : ServerResponseEntity.success();
        }
        if (shopCartItemIds.stream().anyMatch(Objects::isNull)) {
            return ProductResponseErrors.of("VALIDATION_FAILED", "购物车商品 ID 无效");
        }
        if (shopCartItemIds.stream().distinct().count() != shopCartItemIds.size()) {
            return ProductResponseErrors.of("VALIDATION_FAILED", "购物车商品 ID 不能重复");
        }
        List<Long> ids = shopCartItemIds.stream().sorted().collect(Collectors.toList());
        List<Long> ownedIds = new ArrayList<>();
        for (Long id : ids) {
            if (shopCartItemMapper.getByIdAndUserIdForUpdate(id, userId) != null) {
                ownedIds.add(id);
                continue;
            }
            Long ownerId = shopCartItemMapper.getOwnerByCartItemIdForUpdate(id);
            if (ownerId != null && !Objects.equals(ownerId, userId)) {
                return ProductResponseErrors.of("NOT_FOUND", "购物车商品不存在");
            }
        }
        if (ownedIds.isEmpty()) return ServerResponseEntity.success();
        int deleted = shopCartItemMapper.deleteShopCartItemsByShopCartItemIds(userId, ownedIds);
        if (deleted != ownedIds.size()) {
            throw new Mall4cloudException("购物车商品已变化，请重试");
        }
        return ServerResponseEntity.success();
    }

    @Override
    @CacheEvict(cacheNames = CacheNames.SHOP_CART_ITEM_COUNT, key = "#userId")
    public void addShopCartItem(Long userId, ChangeShopCartItemDTO param, Long priceFee) {
        ShopCartItem shopCartItem = new ShopCartItem();
        shopCartItem.setCount(param.getCount());
        shopCartItem.setSpuId(param.getSpuId());
        shopCartItem.setShopId(param.getShopId());
        shopCartItem.setUserId(userId);
        shopCartItem.setSkuId(param.getSkuId());
        shopCartItem.setIsChecked(1);
        shopCartItem.setPriceFee(priceFee);
        shopCartItemMapper.save(shopCartItem);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    @CacheEvict(cacheNames = CacheNames.SHOP_CART_ITEM_COUNT, key = "#userId")
    public ServerResponseEntity<Void> changeShopCartItem(Long userId, ChangeShopCartItemDTO param) {
        if (userId == null || param == null || param.getSpuId() == null || param.getSkuId() == null || param.getCount() == null) {
            return ProductResponseErrors.of("VALIDATION_FAILED", "商品信息不完整");
        }
        if (param.getCount() == 0) {
            return ProductResponseErrors.of("QUANTITY_INVALID", "商品数量增量不能为0");
        }
        return param.getOldSkuId() == null ? changeCount(userId, param) : changeSku(userId, param);
    }

    private ServerResponseEntity<Void> changeCount(Long userId, ChangeShopCartItemDTO param) {
        Long skuId = param.getSkuId();
        int delta = param.getCount();
        SkuStock lockedStock = skuStockMapper.getBySkuIdForUpdate(skuId);
        List<ShopCartItem> sameSkuRows = shopCartItemMapper.listByUserIdAndSkuIdForUpdate(userId, skuId);

        ShopCartItem target;
        if (param.getShopCartItemId() != null) {
            target = shopCartItemMapper.getByIdAndUserIdForUpdate(param.getShopCartItemId(), userId);
            if (target == null) {
                return ServerResponseEntity.showFailMsg("购物车商品不存在或无权操作");
            }
            if (!Objects.equals(target.getSpuId(), param.getSpuId()) || !Objects.equals(target.getSkuId(), skuId)) {
                return ServerResponseEntity.showFailMsg("购物车商品信息已变化，请刷新后重试");
            }
        } else {
            target = sameSkuRows.isEmpty() ? null : sameSkuRows.get(0);
        }

        ProductAvailabilityVO availability = null;

        long currentSkuCount = 0L;
        for (ShopCartItem row : sameSkuRows) {
            if (!Objects.equals(row.getSpuId(), param.getSpuId())) {
                return ServerResponseEntity.showFailMsg("商品规格与商品不匹配，无法修改");
            }
            currentSkuCount += row.getCount() == null ? 0 : row.getCount();
        }
        if (target == null && delta < 0) {
            return ServerResponseEntity.showFailMsg("购物车中没有该商品，不能减少数量");
        }
        if (target != null && (target.getCount() == null || target.getCount() < 0)) {
            return ServerResponseEntity.showFailMsg("购物车数量异常，请刷新后重试");
        }

        long targetLineCount = target == null ? (long) delta : (long) target.getCount() + delta;
        long resultingSkuCount = currentSkuCount + delta;
        if (targetLineCount < 1 || resultingSkuCount < 0) {
            return ProductResponseErrors.of("QUANTITY_INVALID", "已有购物项减量后至少保留1件；移除商品请使用删除接口");
        }
        if (targetLineCount > Integer.MAX_VALUE || resultingSkuCount > Integer.MAX_VALUE) {
            return ProductResponseErrors.of("QUANTITY_INVALID", "商品数量超出允许范围");
        }

        if (delta > 0) {
            availability = productAvailabilityService.checkAvailability(
                    param.getSpuId(), skuId, (int) resultingSkuCount);
            if (!Boolean.TRUE.equals(availability.getAvailable())) {
                return ProductResponseErrors.of("PRODUCT_UNAVAILABLE", availability.getUnavailableReason() == null
                        ? "商品当前不可购买" : availability.getUnavailableReason());
            }
            if (lockedStock == null || lockedStock.getStock() == null || resultingSkuCount > lockedStock.getStock()) {
                return ProductResponseErrors.of("OUT_OF_STOCK", "库存不足，当前可售库存为"
                        + (lockedStock == null || lockedStock.getStock() == null ? 0 : lockedStock.getStock()) + "件");
            }
        } else {
            com.mall4j.cloud.api.product.vo.SkuVO sku = skuService.getSkuBySkuId(skuId);
            if (sku == null || Objects.equals(sku.getStatus(), -1)
                    || !Objects.equals(sku.getSpuId(), param.getSpuId())) {
                return ProductResponseErrors.of("NOT_FOUND", "购物车商品规格不存在或与商品不匹配，请移除后重新选择");
            }
        }

        if (target == null) {
            if (availability == null) {
                return ServerResponseEntity.showFailMsg("商品当前不可购买，请刷新后重试");
            }
            ShopCartItem newItem = new ShopCartItem();
            newItem.setCount((int) targetLineCount);
            newItem.setSpuId(param.getSpuId());
            newItem.setShopId(availability.getShopId());
            newItem.setUserId(userId);
            newItem.setSkuId(skuId);
            newItem.setIsChecked(1);
            newItem.setPriceFee(availability.getSkuPriceFee());
            shopCartItemMapper.save(newItem);
        } else if (shopCartItemMapper.updateCountByIdAndUserId(target.getCartItemId(), userId,
                (int) targetLineCount) != 1) {
            return ServerResponseEntity.showFailMsg("购物车商品已变化，请刷新后重试");
        }
        return ServerResponseEntity.success();
    }

    private ServerResponseEntity<Void> changeSku(Long userId, ChangeShopCartItemDTO param) {
        if (param.getShopCartItemId() == null || param.getCount() < 1
                || Objects.equals(param.getOldSkuId(), param.getSkuId())) {
            return ProductResponseErrors.of("QUANTITY_INVALID", "切换商品规格参数无效");
        }

        List<Long> lockSkuIds = new ArrayList<>();
        lockSkuIds.add(param.getOldSkuId());
        lockSkuIds.add(param.getSkuId());
        lockSkuIds.stream().distinct().sorted(Comparator.naturalOrder())
                .forEach(skuStockMapper::getBySkuIdForUpdate);

        ShopCartItem source = shopCartItemMapper.getByIdAndUserIdForUpdate(param.getShopCartItemId(), userId);
        if (source == null) {
            return ServerResponseEntity.showFailMsg("购物车商品不存在或无权操作");
        }
        if (!Objects.equals(source.getSpuId(), param.getSpuId())
                || !Objects.equals(source.getSkuId(), param.getOldSkuId())) {
            return ServerResponseEntity.showFailMsg("购物车商品规格已变化，请刷新后重试");
        }
        if (!Objects.equals(source.getCount(), param.getCount())) {
            return ServerResponseEntity.showFailMsg("购物车数量已变化，请刷新后重试");
        }

        List<ShopCartItem> targetRows = shopCartItemMapper.listByUserIdAndSkuIdForUpdate(userId, param.getSkuId());
        long destinationCount = source.getCount();
        List<Long> destinationIds = targetRows.stream().map(ShopCartItem::getCartItemId).collect(Collectors.toList());
        for (ShopCartItem row : targetRows) {
            if (!Objects.equals(row.getSpuId(), param.getSpuId())) {
                return ServerResponseEntity.showFailMsg("商品规格与商品不匹配，无法切换");
            }
            destinationCount += row.getCount() == null ? 0 : row.getCount();
        }
        if (destinationCount > Integer.MAX_VALUE) {
            return ServerResponseEntity.showFailMsg("商品数量超出允许范围");
        }

        ProductAvailabilityVO availability = productAvailabilityService.checkAvailability(
                param.getSpuId(), param.getSkuId(), (int) destinationCount);
        if (!Boolean.TRUE.equals(availability.getAvailable())) {
            return ServerResponseEntity.showFailMsg(availability.getUnavailableReason() == null
                    ? "所选规格当前不可购买" : availability.getUnavailableReason());
        }
        if (shopCartItemMapper.updateSkuAndCountByIdAndUserId(source.getCartItemId(), userId,
                param.getSpuId(), availability.getShopId(), param.getOldSkuId(), param.getSkuId(),
                (int) destinationCount, availability.getSkuPriceFee()) != 1) {
            return ServerResponseEntity.showFailMsg("购物车商品已变化，请刷新后重试");
        }
        if (!destinationIds.isEmpty()) {
            int deleted = shopCartItemMapper.deleteShopCartItemsByShopCartItemIds(userId, destinationIds);
            if (deleted != destinationIds.size()) {
                throw new Mall4cloudException("购物车商品已变化，请重试");
            }
        }
        return ServerResponseEntity.success();
    }

    @Override
    @CacheEvict(cacheNames = CacheNames.SHOP_CART_ITEM_COUNT, key = "#userId")
    public void updateShopCartItem(Long userId,ShopCartItem shopCartItem) {
        shopCartItemMapper.update(shopCartItem);
    }

    @Override
    @CacheEvict(cacheNames = CacheNames.SHOP_CART_ITEM_COUNT, key = "#userId")
    public void deleteAllShopCartItems(Long userId) {
        shopCartItemMapper.deleteAllShopCartItems(userId);
    }

    @Override
    public List<ShopCartItemVO> getShopCartItems() {
        Long userId = AuthUserContext.get().getUserId();
        List<ShopCartItemVO> shopCartItems = shopCartItemMapper.getShopCartItems(userId, false, null);
        return attachAvailability(shopCartItems);
    }

    @Override
    public List<ShopCartItemVO> getShopCartExpiryItems() {
        Long userId = AuthUserContext.get().getUserId();
        List<ShopCartItemVO> shopCartItems = attachAvailability(shopCartItemMapper.getShopCartItems(userId, false, null));
        return shopCartItems.stream().filter(item -> !Boolean.TRUE.equals(item.getAvailable())).collect(Collectors.toList());
    }

    @Override
    @Cacheable(cacheNames = CacheNames.SHOP_CART_ITEM_COUNT, key = "#userId")
    public Integer getShopCartItemCount(Long userId) {
        return shopCartItemMapper.getShopCartItemCount(userId);
    }

    @Override
    public List<ShopCartItemVO> getCheckedShopCartItems(Long userId) {
        if (userId == null) {
            return Collections.emptyList();
        }
        return attachAvailability(shopCartItemMapper.getShopCartItems(userId, false, true));
    }

    @Override
    public List<ShopCartItemVO> getShopCartItemsByUserIdAndIds(Long userId, List<Long> cartItemIds) {
        if (userId == null || cartItemIds == null || cartItemIds.isEmpty()) {
            return Collections.emptyList();
        }
        if (cartItemIds.stream().anyMatch(Objects::isNull)) {
            throw new Mall4cloudException("购物车商品 ID 无效");
        }
        List<Long> distinctIds = cartItemIds.stream().distinct().collect(Collectors.toList());
        if (distinctIds.isEmpty()) {
            throw new Mall4cloudException("购物车商品不存在或无权操作");
        }
        List<ShopCartItemVO> items = shopCartItemMapper.getShopCartItemsByIds(userId, distinctIds);
        if (items.size() != distinctIds.size()) {
            throw new Mall4cloudException("购物车商品不存在或无权操作");
        }
        return attachAvailability(items);
    }

    private List<ShopCartItemVO> attachAvailability(List<ShopCartItemVO> items) {
        for (ShopCartItemVO item : items) {
            ProductAvailabilityVO availability = productAvailabilityService.checkAvailability(
                    item.getSpuId(), item.getSkuId(), item.getCount());
            item.setAvailable(availability.getAvailable());
            item.setAvailableStock(availability.getAvailableStock());
            item.setUnavailableReason(availability.getUnavailableReason());
            if (availability.getShopId() != null && !Objects.equals(item.getShopId(), availability.getShopId())) {
                item.setAvailable(false);
                item.setUnavailableReason("商品所属店铺已变化，请刷新购物车后重试");
            }
            Long currentPrice = availability.getSkuPriceFee();
            if(Boolean.TRUE.equals(availability.getAvailable()))currentPrice=consumerPrices.sku(item.getUserId(),item.getSkuId(),item.getCount()).effectivePriceFee();
            item.setSkuPriceFee(currentPrice == null ? item.getPriceFee() : currentPrice);
            item.setTotalAmount(item.getSkuPriceFee() == null ? 0L
                    : Math.multiplyExact(item.getSkuPriceFee(), item.getCount().longValue()));
        }
        return items;
    }

    @Override
    public void removeShopCartItemCache(Long spuId) {
        List<String> userIds = shopCartItemMapper.listUserIdBySpuId(spuId);
        if (CollectionUtil.isEmpty(userIds)) {
            return;
        }
        for (String userId : userIds) {
            cacheManagerUtil.evictCache(CacheNames.SHOP_CART_ITEM_COUNT, userId);
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ServerResponseEntity<Void> checkShopCartItems(Long userId, List<CheckShopCartItemDTO> params) {
        if (userId == null || params == null) {
            return ServerResponseEntity.showFailMsg("消费者身份或购物车数据无效");
        }
        if (params.isEmpty()) {
            return ServerResponseEntity.success();
        }
        if (params.stream().anyMatch(item -> item == null || item.getIsChecked() == null
                || (item.getIsChecked() != 0 && item.getIsChecked() != 1))) {
            return ServerResponseEntity.showFailMsg("购物车勾选状态参数无效");
        }
        List<Long> ids = params.stream().map(CheckShopCartItemDTO::getShopCartItemId).collect(Collectors.toList());
        if (ids.stream().anyMatch(Objects::isNull) || ids.stream().distinct().count() != ids.size()) {
            return ProductResponseErrors.of("VALIDATION_FAILED", "购物车商品 ID 无效或重复");
        }
        for (Long id : ids.stream().sorted().collect(Collectors.toList())) {
            if (shopCartItemMapper.getByIdAndUserIdForUpdate(id, userId) == null) {
                return ServerResponseEntity.showFailMsg("购物车商品不存在或无权操作");
            }
        }
        shopCartItemMapper.checkShopCartItems(userId, params);
        return ServerResponseEntity.success();
    }

}
