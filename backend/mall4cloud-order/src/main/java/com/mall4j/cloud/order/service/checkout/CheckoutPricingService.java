package com.mall4j.cloud.order.service.checkout;

import com.mall4j.cloud.api.product.feign.ProductFeignClient;
import com.mall4j.cloud.api.product.feign.ShopCartFeignClient;
import com.mall4j.cloud.api.product.manager.ShopCartAdapter;
import com.mall4j.cloud.api.product.vo.ProductAvailabilityVO;
import com.mall4j.cloud.api.user.feign.UserAddrFeignClient;
import com.mall4j.cloud.common.order.vo.ShopCartItemVO;
import com.mall4j.cloud.common.order.vo.ShopCartOrderMergerVO;
import com.mall4j.cloud.common.order.vo.ShopCartOrderVO;
import com.mall4j.cloud.common.order.vo.ShopCartVO;
import com.mall4j.cloud.common.order.vo.UserAddrVO;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.order.dto.app.CheckoutQuoteRequest;
import com.mall4j.cloud.order.dto.app.CheckoutQuoteSnapshot;
import com.mall4j.cloud.order.vo.app.CheckoutErrorData;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.stream.Collectors;

@Service
public class CheckoutPricingService {
    @Autowired private ShopCartAdapter shopCartAdapter;
    @Autowired private ShopCartFeignClient shopCartFeignClient;
    @Autowired private ProductFeignClient productFeignClient;
    @Autowired private UserAddrFeignClient userAddrFeignClient;

    public CheckoutPricingResult price(Long userId, CheckoutQuoteRequest request, String quoteId, String submitToken) {
        if (request.getCouponIds() != null && request.getCouponIds().stream().anyMatch(Objects::nonNull)) {
            throw new CheckoutException("COUPON_UNAVAILABLE", "优惠券服务尚未接入，请移除优惠券后重新报价");
        }
        if (request.getPoints() != null && request.getPoints() > 0) {
            throw new CheckoutException("POINTS_UNAVAILABLE", "积分抵扣服务尚未接入，请重新报价");
        }
        if (request.getPoints() != null && request.getPoints() < 0) {
            throw new CheckoutException("INVALID_POINTS", "积分数量不能为负数");
        }
        if (request.getSourcePaymentGroupId() != null || request.getSourceOrderIds() != null) {
            throw new CheckoutException("INVALID_QUOTE_TYPE", "不能通过普通商品报价请求指定已有支付组或订单");
        }

        List<Long> cartItemIds = parseCartIds(request.getCartItemIds());
        Long addressId = parseAddressId(request.getAddressId());
        ServerResponseEntity<UserAddrVO> addressResult = userAddrFeignClient.getUserAddrByAddrId(addressId);
        if (addressResult == null || !addressResult.isSuccess() || addressResult.getData() == null) {
            throw new CheckoutException("ADDRESS_REQUIRED", "收货地址不存在或无权使用，请重新选择地址");
        }

        ServerResponseEntity<List<ShopCartItemVO>> cartResult =
                shopCartFeignClient.getShopCartItemsByCartItemIds(userId, cartItemIds);
        if (cartResult == null || !cartResult.isSuccess() || cartResult.getData() == null) {
            throw new CheckoutException("CART_ITEM_INVALID", "购物车商品已变化，请重新选择商品");
        }
        Map<Long, ShopCartItemVO> checkedById = cartResult.getData().stream()
                .filter(item -> item.getCartItemId() != null && Objects.equals(item.getIsChecked(), 1))
                .collect(Collectors.toMap(ShopCartItemVO::getCartItemId, item -> item, (a, b) -> a));

        List<ShopCartItemVO> currentItems = new ArrayList<>();
        List<CheckoutQuoteSnapshot.Item> snapshotItems = new ArrayList<>();
        long goodsFee = 0;
        int itemCount = 0;
        for (Long cartItemId : cartItemIds) {
            ShopCartItemVO item = checkedById.get(cartItemId);
            if (item == null) {
                throw new CheckoutException("CART_ITEM_INVALID", "指定购物车商品不存在、未勾选或不属于当前用户，请刷新购物车");
            }
            if (item.getCount() == null || item.getCount() <= 0) {
                throw new CheckoutException("CART_ITEM_INVALID", "商品数量无效，请刷新购物车");
            }

            ServerResponseEntity<ProductAvailabilityVO> productResult =
                    productFeignClient.getAvailability(item.getSpuId(), item.getSkuId(), item.getCount());
            ProductAvailabilityVO product = productResult != null && productResult.isSuccess() ? productResult.getData() : null;
            if (product == null || !Objects.equals(product.getShopId(), item.getShopId())) {
                throw new CheckoutException("PRODUCT_UNAVAILABLE", "商品已下架或不可售，请从结算中移除后重新报价",
                        new CheckoutErrorData("PRODUCT_UNAVAILABLE", String.valueOf(item.getSkuId()), item.getCount(), null, null, null));
            }
            if (product.isOutOfStock()) {
                throw new CheckoutException("OUT_OF_STOCK", "商品库存不足，请调整数量后重新报价",
                        new CheckoutErrorData("OUT_OF_STOCK", String.valueOf(item.getSkuId()), item.getCount(), product.getAvailableStock(), null,
                                Map.of("spuId", String.valueOf(item.getSpuId()))));
            }
            if (!Boolean.TRUE.equals(product.getAvailable())) {
                throw new CheckoutException("PRODUCT_UNAVAILABLE", product.getUnavailableReason(),
                        new CheckoutErrorData("PRODUCT_UNAVAILABLE", String.valueOf(item.getSkuId()), item.getCount(),
                                product.getAvailableStock(), null, null));
            }
            Long priceFee = product.getSkuPriceFee();
            if (priceFee == null || priceFee < 0) {
                throw new CheckoutException("PRODUCT_UNAVAILABLE", "商品价格无效，请稍后重试");
            }
            long itemTotal;
            try {
                itemTotal = Math.multiplyExact(priceFee, item.getCount().longValue());
                goodsFee = Math.addExact(goodsFee, itemTotal);
                itemCount = Math.addExact(itemCount, item.getCount());
            } catch (ArithmeticException ex) {
                throw new CheckoutException("AMOUNT_OVERFLOW", "订单金额超出允许范围，请减少商品数量");
            }

            item.setAvailable(true);
            item.setSkuPriceFee(priceFee);
            item.setTotalAmount(itemTotal);
            currentItems.add(item);
            snapshotItems.add(new CheckoutQuoteSnapshot.Item(String.valueOf(cartItemId), String.valueOf(item.getSpuId()),
                    String.valueOf(item.getSkuId()), item.getSpuName(), item.getSkuName(), item.getImgUrl(), item.getCount(),
                    priceFee, itemTotal));
        }

        List<CheckoutQuoteSnapshot.Shop> shopSnapshots = new ArrayList<>();
        List<ShopCartOrderVO> shopOrders = new ArrayList<>();
        List<ShopCartVO> grouped = shopCartAdapter.conversionShopCart(currentItems);
        for (ShopCartVO shop : grouped) {
            long shopGoods = shop.getTotal();
            String shopId = String.valueOf(shop.getShopId());
            List<CheckoutQuoteSnapshot.Item> items = snapshotItems.stream()
                    .filter(i -> currentItems.stream().anyMatch(cart -> String.valueOf(cart.getCartItemId()).equals(i.cartItemId())
                            && Objects.equals(String.valueOf(cart.getShopId()), shopId)))
                    .toList();
            shopSnapshots.add(new CheckoutQuoteSnapshot.Shop(shopId, shop.getShopName(), items, shopGoods, 0, 0, 0, shopGoods));
            ShopCartOrderVO orderShop = new ShopCartOrderVO();
            orderShop.setShopId(shop.getShopId());
            orderShop.setShopName(shop.getShopName());
            orderShop.setTotal(shopGoods);
            orderShop.setTotalCount(shop.getTotalCount());
            orderShop.setShopCartItemVO(shop.getshopCartItem());
            shopOrders.add(orderShop);
        }

        ShopCartOrderMergerVO merger = new ShopCartOrderMergerVO();
        merger.setDvyType(3);
        merger.setTotal(goodsFee);
        merger.setTotalCount(itemCount);
        merger.setShopCartOrders(shopOrders);
        merger.setUserAddr(addressResult.getData());

        CheckoutQuoteSnapshot snapshot = new CheckoutQuoteSnapshot(quoteId, submitToken, String.valueOf(addressId),
                cartItemIds.stream().map(String::valueOf).toList(), shopSnapshots, goodsFee, 0, 0, 0, goodsFee,
                List.of(), 0, request.getRemarksByShop() == null ? Map.of() : request.getRemarksByShop(),
                request.getInvoice() == null ? Map.of() : request.getInvoice(), "CART", null, List.of(), null);
        return new CheckoutPricingResult(snapshot, merger);
    }

    public static List<Long> parseCartIds(List<String> rawIds) {
        if (rawIds == null || rawIds.isEmpty() || rawIds.size() > 100) {
            throw new CheckoutException("CART_ITEM_INVALID", "请至少选择一件商品，单次最多结算 100 件");
        }
        LinkedHashSet<Long> ids = new LinkedHashSet<>();
        try {
            for (String raw : rawIds) {
                long id = Long.parseLong(raw);
                if (id <= 0 || !ids.add(id)) throw new NumberFormatException();
            }
        } catch (RuntimeException ex) {
            throw new CheckoutException("CART_ITEM_INVALID", "购物车商品 ID 无效或重复");
        }
        return new ArrayList<>(ids);
    }

    public static Long parseAddressId(String raw) {
        try {
            long id = Long.parseLong(raw);
            if (id <= 0) throw new NumberFormatException();
            return id;
        } catch (RuntimeException ex) {
            throw new CheckoutException("ADDRESS_REQUIRED", "请选择有效的收货地址");
        }
    }
}
