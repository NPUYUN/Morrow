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
        validateCouponSelection(request);
        Map<String, Object> invoiceSnapshot = validateAndSnapshotInvoice(request.getInvoice());
        if (request.getPoints() != null && (request.getPoints() < 0 || request.getPoints() > Integer.MAX_VALUE)) {
            throw new CheckoutException("VALIDATION_FAILED", "积分数量超出允许范围",
                    new CheckoutErrorData("VALIDATION_FAILED", null, null, null, null,
                            Map.of("fieldErrors", Map.of("points", "积分数量超出允许范围"))));
        }
        if (request.getPoints() != null && request.getPoints() > 0) {
            throw new CheckoutException("POINTS_INSUFFICIENT", "积分服务尚未接入，当前不可使用积分抵扣");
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
                    priceFee, itemTotal, product.getAvailableStock(), "BASE"));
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
                invoiceSnapshot, "CART", null, List.of(), null);
        return new CheckoutPricingResult(snapshot, merger);
    }

    private void validateCouponSelection(CheckoutQuoteRequest request) {
        String couponId = request.getCouponId();
        List<String> couponIds = request.getCouponIds();
        boolean hasSingle = couponId != null && !couponId.isBlank();
        boolean hasV1 = request.getPlatformCouponId() != null && !request.getPlatformCouponId().isBlank()
                || request.getShopCouponIds() != null && !request.getShopCouponIds().isEmpty();
        if (hasSingle && hasV1) {
            throw new CheckoutException("VALIDATION_FAILED", "旧版 couponId 与 platformCouponId/shopCouponIds 不能同时使用",
                    new CheckoutErrorData("VALIDATION_FAILED", null, null, null, null,
                            Map.of("fieldErrors", Map.of("couponId", "旧版 couponId 不能与 v1 优惠券字段同时使用"))));
        }
        if (request.isCouponIdsPresent()) {
            throw new CheckoutException("VALIDATION_FAILED", "couponIds 不属于 v1 请求，请改用 platformCouponId 和 shopCouponIds",
                    new CheckoutErrorData("VALIDATION_FAILED", null, null, null, null,
                            Map.of("fieldErrors", Map.of("couponIds", "v1 不接受 couponIds"))));
        }
        if (hasSingle || hasV1) {
            throw new CheckoutException("COUPON_UNAVAILABLE", "优惠券服务尚未接入，请移除优惠券后重新报价");
        }
    }

    private Map<String, Object> validateAndSnapshotInvoice(Map<String, Object> invoice) {
        if (invoice == null || invoice.isEmpty()) return Map.of("type", "NONE");
        Object rawType = invoice.get("type");
        if (!(rawType instanceof String type)) {
            throw invoiceError("invoice.type", "请选择有效的发票类型");
        }
        type = type.trim().toUpperCase(Locale.ROOT);
        if (!Set.of("NONE", "ORDINARY", "VAT").contains(type)) {
            throw new CheckoutException("INVOICE_TYPE_INVALID", "发票类型仅支持 NONE、ORDINARY 或 VAT",
                    new CheckoutErrorData("INVOICE_TYPE_INVALID", null, null, null, null,
                            Map.of("fieldErrors", Map.of("invoice.type", "请选择有效的发票类型"))));
        }
        Set<String> allowedFields = switch (type) {
            case "NONE" -> Set.of("type");
            case "ORDINARY" -> Set.of("type", "title", "taxNumber");
            case "VAT" -> Set.of("type", "title", "taxNumber", "bankName", "bankAccount", "companyAddress", "companyPhone");
            default -> Set.of();
        };
        for (String field : invoice.keySet()) {
            if (!allowedFields.contains(field)) {
                throw invoiceError("invoice." + field, "该发票类型不接受此字段");
            }
        }
        Map<String, Object> normalized = new LinkedHashMap<>();
        normalized.put("type", type);
        if ("NONE".equals(type)) return Map.copyOf(normalized);
        putRequiredInvoiceField(invoice, normalized, "title", 100);
        putRequiredInvoiceField(invoice, normalized, "taxNumber", 32);
        if ("VAT".equals(type)) {
            putRequiredInvoiceField(invoice, normalized, "bankName", 100);
            putRequiredInvoiceField(invoice, normalized, "bankAccount", 64);
            putRequiredInvoiceField(invoice, normalized, "companyAddress", 256);
            putRequiredInvoiceField(invoice, normalized, "companyPhone", 32);
        }
        return Map.copyOf(normalized);
    }

    private void putRequiredInvoiceField(Map<String, Object> source, Map<String, Object> target,
                                         String field, int maxLength) {
        Object rawValue = source.get(field);
        if (!(rawValue instanceof String value) || value.isBlank()) {
            throw invoiceError("invoice." + field, "请填写" + invoiceFieldName(field));
        }
        String trimmed = value.trim();
        if (trimmed.length() > maxLength) throw invoiceError("invoice." + field, invoiceFieldName(field) + "长度超出限制");
        target.put(field, trimmed);
    }

    private String invoiceFieldName(String field) {
        return switch (field) {
            case "title" -> "发票抬头";
            case "taxNumber" -> "纳税人识别号";
            case "bankName" -> "开户银行";
            case "bankAccount" -> "银行账户";
            case "companyAddress" -> "企业地址";
            case "companyPhone" -> "企业电话";
            default -> "发票信息";
        };
    }

    private CheckoutException invoiceError(String field, String message) {
        return new CheckoutException("INVOICE_FIELD_INVALID", message,
                new CheckoutErrorData("INVOICE_FIELD_INVALID", null, null, null, null,
                        Map.of("fieldErrors", Map.of(field, message))));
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
