package com.mall4j.cloud.order.service.checkout;

import com.mall4j.cloud.api.product.feign.ProductFeignClient;
import com.mall4j.cloud.api.product.feign.SkuFeignClient;
import com.mall4j.cloud.api.product.feign.ShopCartFeignClient;
import com.mall4j.cloud.api.product.manager.ShopCartAdapter;
import com.mall4j.cloud.api.product.bo.EsProductBO;
import com.mall4j.cloud.api.product.vo.ProductAvailabilityVO;
import com.mall4j.cloud.api.product.vo.SkuVO;
import com.mall4j.cloud.api.user.feign.UserAddrFeignClient;
import com.mall4j.cloud.api.user.feign.PointsFeignClient;
import com.mall4j.cloud.api.user.dto.PointsPreviewRequest;
import com.mall4j.cloud.api.multishop.dto.MarketingCouponLine;
import com.mall4j.cloud.api.multishop.dto.MarketingCouponQuoteRequest;
import com.mall4j.cloud.api.multishop.feign.CouponFeignClient;
import com.mall4j.cloud.common.order.vo.ShopCartItemVO;
import com.mall4j.cloud.common.order.vo.ShopCartOrderMergerVO;
import com.mall4j.cloud.common.order.vo.ShopCartOrderVO;
import com.mall4j.cloud.common.order.vo.ShopCartVO;
import com.mall4j.cloud.common.order.vo.UserAddrVO;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.order.dto.app.CheckoutQuoteRequest;
import com.mall4j.cloud.order.dto.app.BuyNowQuoteRequest;
import com.mall4j.cloud.order.dto.app.CheckoutQuoteSnapshot;
import com.mall4j.cloud.order.vo.app.CheckoutErrorData;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.stream.Collectors;

@Service
public class CheckoutPricingService {
    @Autowired private com.mall4j.cloud.api.product.feign.CommercialPricingFeignClient commercialPrices;
    @Autowired private ShopCartAdapter shopCartAdapter;
    @Autowired private ShopCartFeignClient shopCartFeignClient;
    @Autowired private ProductFeignClient productFeignClient;
    @Autowired private SkuFeignClient skuFeignClient;
    @Autowired private UserAddrFeignClient userAddrFeignClient;
    @Autowired private PointsFeignClient pointsFeignClient;
    @Autowired private CouponFeignClient couponFeignClient;
    @Autowired private FreightPricingService freightPricing;
    // Marketing refund/replacement compensation is not integrated yet. Keep cash checkout independent.
    @Value("${morrow.marketing.transactions-enabled:false}") private boolean marketingTransactionsEnabled;

    public CheckoutPricingResult priceBuyNow(Long userId, BuyNowQuoteRequest request, String quoteId, String submitToken) {
        CheckoutRequestValidation.validateBuyNow(request);
        CheckoutQuoteRequest options = request.pricingOptions();
        validateCouponSelection(options);
        validatePoints(options.getPoints());
        requireMarketingCapability(options);
        Map<String, Object> invoiceSnapshot = validateAndSnapshotInvoice(options.getInvoice());

        Long skuId = parsePositiveId(request.getSkuId(), "skuId");
        Long addressId = parseAddressId(request.getAddressId());
        int count = Math.toIntExact(request.getCount());
        ServerResponseEntity<UserAddrVO> addressResult = userAddrFeignClient.getUserAddrByAddrId(addressId);
        if (addressResult == null || !addressResult.isSuccess()) {
            throw new CheckoutException("SERVICE_UNAVAILABLE", "暂时无法核验收货地址，请稍后重试");
        }
        if (addressResult.getData() == null) {
            throw new CheckoutException("NOT_FOUND", "收货地址不存在或无权使用");
        }

        ServerResponseEntity<SkuVO> skuResult = skuFeignClient.getById(skuId);
        if (skuResult == null || !skuResult.isSuccess()) {
            throw new CheckoutException("SERVICE_UNAVAILABLE", "暂时无法核验商品，请稍后重试");
        }
        SkuVO sku = skuResult.getData();
        if (sku == null || !Objects.equals(sku.getSkuId(), skuId) || sku.getSpuId() == null) {
            throw new CheckoutException("NOT_FOUND", "商品规格不存在");
        }
        ServerResponseEntity<ProductAvailabilityVO> availabilityResult =
                productFeignClient.getAvailability(sku.getSpuId(), skuId, count);
        if (availabilityResult == null || !availabilityResult.isSuccess()) {
            throw new CheckoutException("SERVICE_UNAVAILABLE", "暂时无法核验商品价格与库存，请稍后重试");
        }
        ProductAvailabilityVO product = availabilityResult.getData();
        if (product == null) throw new CheckoutException("SERVICE_UNAVAILABLE", "暂时无法核验商品价格与库存，请稍后重试");
        if (!Objects.equals(product.getSpuId(), sku.getSpuId())
                || !Objects.equals(product.getSkuId(), skuId) || product.getShopId() == null) {
            throw unavailable(skuId, count, "商品当前不可售，请重新选择商品");
        }
        if (product.isOutOfStock()) {
            throw new CheckoutException("OUT_OF_STOCK", "商品库存不足，请调整数量后重新报价",
                    new CheckoutErrorData("OUT_OF_STOCK", String.valueOf(skuId), count,
                            product.getAvailableStock(), null, Map.of("spuId", String.valueOf(sku.getSpuId()))));
        }
        if (!Boolean.TRUE.equals(product.getAvailable())) {
            throw unavailable(skuId, count, product.getUnavailableReason());
        }
        Long priceFee = product.getSkuPriceFee();
        if (priceFee == null || priceFee < 0 || priceFee > 1_000_000_000_000L) {
            throw unavailable(skuId, count, "商品价格暂不可确认");
        }

        var commercial=commercialPrice(userId,skuId,count,List.of());
        if(commercial.basePriceFee()!=priceFee || !commercial.shopId().equals(product.getShopId().toString()))throw new CheckoutException("PRICE_CHANGED","商品价格已变化，请重新报价");
        priceFee=commercial.effectivePriceFee();

        ServerResponseEntity<EsProductBO> detailResult = productFeignClient.loadEsProductBO(sku.getSpuId());
        if (detailResult == null || !detailResult.isSuccess()) {
            throw new CheckoutException("SERVICE_UNAVAILABLE", "暂时无法读取商品信息，请稍后重试");
        }
        EsProductBO detail = detailResult.getData();
        if (detail == null) throw new CheckoutException("NOT_FOUND", "商品不存在或不可访问");
        if (!Objects.equals(detail.getSpuId(), sku.getSpuId()) || !Objects.equals(detail.getShopId(), product.getShopId())) {
            throw unavailable(skuId, count, "商品信息暂不可确认，请稍后重试");
        }
        String imageUrl = isHttpUrl(sku.getImgUrl()) ? sku.getImgUrl() : detail.getMainImgUrl();
        if (detail.getSpuName() == null || detail.getSpuName().isBlank() || sku.getSkuName() == null || sku.getSkuName().isBlank()
                || detail.getShopName() == null || detail.getShopName().isBlank() || !isHttpUrl(imageUrl)
                || detail.getSpuName().length() > 100 || sku.getSkuName().length() > 100
                || detail.getShopName().length() > 100 || imageUrl.length() > 2048) {
            throw unavailable(skuId, count, "商品展示信息暂不可确认，请稍后重试");
        }
        Map<String, String> remarks = validateRemarks(options.getRemarksByShop(), product.getShopId());

        long itemTotal;
        try { itemTotal = Math.multiplyExact(priceFee, (long) count); }
        catch (ArithmeticException ex) { throw new CheckoutException("AMOUNT_OVERFLOW", "订单金额超出允许范围"); }
        if (itemTotal > 1_000_000_000_000L) throw new CheckoutException("AMOUNT_OVERFLOW", "订单金额超出允许范围");

        ShopCartItemVO line = new ShopCartItemVO();
        line.setCartItemId(null);
        line.setUserId(userId);
        line.setShopId(product.getShopId());
        line.setSpuId(sku.getSpuId());
        line.setSkuId(skuId);
        line.setCount(count);
        line.setIsChecked(1);
        line.setPriceFee(priceFee);
        line.setSkuPriceFee(priceFee);
        line.setTotalAmount(itemTotal);
        line.setSpuName(detail.getSpuName());
        line.setSkuName(sku.getSkuName());
        line.setImgUrl(imageUrl);
        line.setAvailable(true);
        line.setAvailableStock(product.getAvailableStock());

        ShopCartOrderVO shopOrder = new ShopCartOrderVO();
        shopOrder.setShopId(product.getShopId());
        shopOrder.setShopName(detail.getShopName());
        shopOrder.setTotal(itemTotal);
        shopOrder.setTotalCount(count);
        shopOrder.setShopCartItemVO(List.of(line));
        CheckoutQuoteSnapshot.Item item = new CheckoutQuoteSnapshot.Item(null, String.valueOf(sku.getSpuId()),
                String.valueOf(skuId), detail.getSpuName(), sku.getSkuName(), line.getImgUrl(), count,
                priceFee, itemTotal, product.getAvailableStock(), commercial.priceSource(),commercial);
        CheckoutQuoteSnapshot.Shop shop = new CheckoutQuoteSnapshot.Shop(String.valueOf(product.getShopId()),
                detail.getShopName(), List.of(item), itemTotal, 0, 0, 0, itemTotal);
        shop = withFreight(shop, addressResult.getData().getProvinceId(),
                FreightPricingService.Dimensions.forSku(sku.getWeight(), sku.getVolume(), count));
        CouponQuote couponQuote=applyCoupons(userId,options,List.of(shop));
        PointsQuote pointsQuote=applyPoints(userId,options.getPoints(),couponQuote,List.of(shopOrder));
        shopOrder.setTotal(pointsQuote.shops().get(0).payableFee());
        ShopCartOrderMergerVO merger = new ShopCartOrderMergerVO();
        merger.setDvyType(com.mall4j.cloud.api.order.constant.DeliveryType.EXPRESS.value());
        merger.setTotal(pointsQuote.payableFee());
        merger.setTotalCount(count);
        merger.setShopCartOrders(pointsQuote.orders());
        merger.setUserAddr(addressResult.getData());
        CheckoutQuoteSnapshot snapshot = new CheckoutQuoteSnapshot(quoteId, submitToken, String.valueOf(addressId),
                List.of(), pointsQuote.shops(), itemTotal, couponQuote.discountFee(), pointsQuote.pointsFee(), pointsQuote.shops().stream().mapToLong(CheckoutQuoteSnapshot.Shop::freightFee).reduce(0L,Math::addExact), pointsQuote.payableFee(), couponQuote.availableCoupons(), pointsQuote.availablePoints(), remarks,
                invoiceSnapshot, "BUY_NOW", null, List.of(), null);
        return new CheckoutPricingResult(snapshot, merger);
    }

    public CheckoutPricingResult price(Long userId, CheckoutQuoteRequest request, String quoteId, String submitToken) {
        validateCouponSelection(request);
        Map<String, Object> invoiceSnapshot = validateAndSnapshotInvoice(request.getInvoice());
        validatePoints(request.getPoints());
        requireMarketingCapability(request);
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
        Map<Long, FreightPricingService.Dimensions> dimensionsByShop = new HashMap<>();
        Map<Long, List<CheckoutQuoteSnapshot.Item>> snapshotItemsByShop = new HashMap<>();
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
            var commercial=commercialPrice(userId,item.getSkuId(),item.getCount(),List.of());
            if(commercial.basePriceFee()!=priceFee || !commercial.shopId().equals(product.getShopId().toString()))throw new CheckoutException("PRICE_CHANGED","商品价格已变化，请重新报价");
            priceFee=commercial.effectivePriceFee();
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
            dimensionsByShop.merge(product.getShopId(),
                    FreightPricingService.Dimensions.forSku(product.getWeightKg(), product.getVolumeM3(), item.getCount()),
                    FreightPricingService.Dimensions::plus);
            CheckoutQuoteSnapshot.Item snapshotItem = new CheckoutQuoteSnapshot.Item(String.valueOf(cartItemId), String.valueOf(item.getSpuId()),
                    String.valueOf(item.getSkuId()), item.getSpuName(), item.getSkuName(), item.getImgUrl(), item.getCount(),
                    priceFee, itemTotal, product.getAvailableStock(), commercial.priceSource(),commercial);
            // The product-availability response is checked against the cart shop above. Group
            // snapshots as they are built so multi-shop quotes do not rescan every cart line for
            // every item while preserving request order within each shop.
            snapshotItemsByShop.computeIfAbsent(product.getShopId(), ignored -> new ArrayList<>()).add(snapshotItem);
        }

        List<CheckoutQuoteSnapshot.Shop> shopSnapshots = new ArrayList<>();
        List<ShopCartOrderVO> shopOrders = new ArrayList<>();
        List<ShopCartVO> grouped = shopCartAdapter.conversionShopCart(currentItems);
        for (ShopCartVO shop : grouped) {
            long shopGoods = shop.getTotal();
            String shopId = String.valueOf(shop.getShopId());
            List<CheckoutQuoteSnapshot.Item> items = List.copyOf(snapshotItemsByShop.getOrDefault(shop.getShopId(), List.of()));
            shopSnapshots.add(new CheckoutQuoteSnapshot.Shop(shopId, shop.getShopName(), items, shopGoods, 0, 0, 0, shopGoods));
            ShopCartOrderVO orderShop = new ShopCartOrderVO();
            orderShop.setShopId(shop.getShopId());
            orderShop.setShopName(shop.getShopName());
            orderShop.setTotal(shopGoods);
            orderShop.setTotalCount(shop.getTotalCount());
            orderShop.setShopCartItemVO(shop.getshopCartItem());
            shopOrders.add(orderShop);
        }

        shopSnapshots = shopSnapshots.stream().map(shop -> withFreight(shop, addressResult.getData().getProvinceId(),
                dimensionsByShop.get(Long.valueOf(shop.shopId())))).toList();
        CouponQuote couponQuote=applyCoupons(userId,request,shopSnapshots);
        shopSnapshots=new ArrayList<>(couponQuote.shops());
        PointsQuote pointsQuote=applyPoints(userId,request.getPoints(),couponQuote,shopOrders);
        shopSnapshots=new ArrayList<>(pointsQuote.shops());
        for (int i=0;i<shopOrders.size();i++) shopOrders.get(i).setTotal(pointsQuote.shops().get(i).payableFee());
        ShopCartOrderMergerVO merger = new ShopCartOrderMergerVO();
        merger.setDvyType(com.mall4j.cloud.api.order.constant.DeliveryType.EXPRESS.value());
        merger.setTotal(pointsQuote.payableFee());
        merger.setTotalCount(itemCount);
        merger.setShopCartOrders(pointsQuote.orders());
        merger.setUserAddr(addressResult.getData());

        CheckoutQuoteSnapshot snapshot = new CheckoutQuoteSnapshot(quoteId, submitToken, String.valueOf(addressId),
                cartItemIds.stream().map(String::valueOf).toList(), pointsQuote.shops(), goodsFee, couponQuote.discountFee(), pointsQuote.pointsFee(), pointsQuote.shops().stream().mapToLong(CheckoutQuoteSnapshot.Shop::freightFee).reduce(0L,Math::addExact), pointsQuote.payableFee(),
                couponQuote.availableCoupons(), pointsQuote.availablePoints(), request.getRemarksByShop() == null ? Map.of() : request.getRemarksByShop(),
                invoiceSnapshot, "CART", null, List.of(), null);
        return new CheckoutPricingResult(snapshot, merger);
    }

    private CheckoutQuoteSnapshot.Shop withFreight(CheckoutQuoteSnapshot.Shop shop, Long provinceId,
                                                    FreightPricingService.Dimensions dimensions) {
        var result = freightPricing.require(parsePositiveId(shop.shopId(), "shopId"), provinceId, shop.goodsFee(), () -> dimensions);
        return new CheckoutQuoteSnapshot.Shop(shop.shopId(), shop.shopName(), shop.items(), shop.goodsFee(),
                shop.discountFee(), shop.pointsFee(), result.fee(), Math.addExact(shop.payableFee(), result.fee()),
                shop.shopCouponFee(), shop.platformCouponFee(), result.snapshot());
    }

    FreightPricingService.Dimensions storedDimensions(List<CheckoutQuoteSnapshot.Item> items) {
        FreightPricingService.Dimensions dimensions = null;
        for (CheckoutQuoteSnapshot.Item item : items) {
            long skuId = parsePositiveId(item.skuId(), "skuId");
            long spuId = parsePositiveId(item.spuId(), "spuId");
            ServerResponseEntity<SkuVO> response;
            try {
                response = skuFeignClient.getById(skuId);
            } catch (RuntimeException unavailable) {
                throw new CheckoutException("SERVICE_UNAVAILABLE", "暂时无法确认商品配送规格，请稍后重试");
            }
            if (response == null || !response.isSuccess()) {
                throw new CheckoutException("SERVICE_UNAVAILABLE", "暂时无法确认商品配送规格，请稍后重试");
            }
            SkuVO sku = response.getData();
            if (sku == null || !Objects.equals(sku.getSpuId(), spuId) || !Objects.equals(sku.getSkuId(), skuId)) {
                throw new CheckoutException("PRODUCT_UNAVAILABLE", "原商品配送规格已无法确认，请重新选择商品");
            }
            var line = FreightPricingService.Dimensions.forSku(sku.getWeight(), sku.getVolume(), item.count());
            dimensions = dimensions == null ? line : dimensions.plus(line);
        }
        return dimensions;
    }

    private final ThreadLocal<String> replacementSource=new ThreadLocal<>();
    public CheckoutQuoteSnapshot replacementTerms(Long user,String source,CheckoutQuoteRequest options,List<CheckoutQuoteSnapshot.Shop> gross){
        validateCouponSelection(options);validatePoints(options.getPoints());requireMarketingCapability(options);
        try{replacementSource.set(source);
            var coupons=applyCoupons(user,options,gross);
            var orders=gross.stream().map(shop->{var order=new ShopCartOrderVO();order.setShopId(Long.valueOf(shop.shopId()));order.setTotal(shop.goodsFee());return order;}).toList();
            var points=applyPoints(user,options.getPoints(),coupons,orders);
            return new CheckoutQuoteSnapshot(null,null,options.getAddressId(),List.of(),points.shops(),gross.stream().mapToLong(CheckoutQuoteSnapshot.Shop::goodsFee).reduce(0L,Math::addExact),coupons.discountFee(),points.pointsFee(),gross.stream().mapToLong(CheckoutQuoteSnapshot.Shop::freightFee).reduce(0L,Math::addExact),points.payableFee(),coupons.availableCoupons(),points.availablePoints(),options.getRemarksByShop()==null?Map.of():options.getRemarksByShop(),validateAndSnapshotInvoice(options.getInvoice()),"REPLACEMENT",source,List.of(),null);
        }finally{replacementSource.remove();}
    }

    private void validateCouponSelection(CheckoutQuoteRequest request) {
        String couponId = request.getCouponId();
        List<String> couponIds = request.getCouponIds();
        boolean hasSingle = couponId != null && !couponId.isBlank();
        boolean hasV1 = request.getPlatformCouponId() != null && !request.getPlatformCouponId().isBlank()
                || request.getShopCouponIds() != null && !request.getShopCouponIds().isEmpty();
        Map<String, String> fieldErrors = new LinkedHashMap<>();
        validateOptionalId(couponId, "couponId", fieldErrors);
        validateOptionalId(request.getPlatformCouponId(), "platformCouponId", fieldErrors);
        Map<String, String> shopCoupons = request.getShopCouponIds();
        if (shopCoupons != null) {
            if (shopCoupons.size() > 100) fieldErrors.put("shopCouponIds", "最多支持 100 个店铺键");
            shopCoupons.forEach((shopId, couponInstanceId) -> {
                if(shopId==null||shopId.isBlank())fieldErrors.put("shopCouponIds", "店铺键不能为空");
                if(couponInstanceId==null||couponInstanceId.isBlank())fieldErrors.put("shopCouponIds."+shopId, "券实例ID不能为空");
                validateOptionalId(shopId, "shopCouponIds." + shopId, fieldErrors);
                validateOptionalId(couponInstanceId, "shopCouponIds." + shopId, fieldErrors);
            });
        }
        if (!fieldErrors.isEmpty()) throw fieldValidation("优惠券字段格式无效", fieldErrors);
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
    }

    private void validateOptionalId(String raw, String field, Map<String, String> errors) {
        if (raw == null) return;
        try {
            if (!raw.matches("[1-9][0-9]{0,18}") || Long.parseLong(raw) <= 0) {
                errors.put(field, "必须是 Long 范围内的正十进制字符串");
            }
        } catch (NumberFormatException ex) {
            errors.put(field, "必须是 Long 范围内的正十进制字符串");
        }
    }

    private CheckoutException fieldValidation(String message, Map<String, String> errors) {
        return new CheckoutException("VALIDATION_FAILED", message,
                new CheckoutErrorData("VALIDATION_FAILED", null, null, null, null,
                        Map.of("fieldErrors", Map.copyOf(errors))));
    }

    private void validatePoints(Long points) {
        if (points != null && (points < 0 || points > Integer.MAX_VALUE)) {
            throw new CheckoutException("VALIDATION_FAILED", "积分数量超出允许范围",
                    new CheckoutErrorData("VALIDATION_FAILED", null, null, null, null,
                            Map.of("fieldErrors", Map.of("points", "积分数量超出允许范围"))));
        }
    }

    private void requireMarketingCapability(CheckoutQuoteRequest request) {
        if (marketingTransactionsEnabled) return;
        if (request.getCouponId() != null && !request.getCouponId().isBlank()
                || request.getPlatformCouponId() != null && !request.getPlatformCouponId().isBlank()
                || request.getShopCouponIds() != null && !request.getShopCouponIds().isEmpty()) {
            throw new CheckoutException("COUPON_UNAVAILABLE", "优惠券交易暂未开放，营销退款及重组补偿接通后再启用");
        }
        if (request.getPoints() != null && request.getPoints() > 0) {
            throw new CheckoutException("POINTS_INSUFFICIENT", "积分抵扣暂未开放，营销退款及重组补偿接通后再启用");
        }
    }

    private CouponQuote applyCoupons(Long userId, CheckoutQuoteRequest request, List<CheckoutQuoteSnapshot.Shop> sourceShops) {
        if (!marketingTransactionsEnabled) {
            return new CouponQuote(List.copyOf(sourceShops), 0, List.of(), Map.of(), Map.of(), Map.of());
        }
        List<CheckoutQuoteSnapshot.Item> items=sourceShops.stream().flatMap(s->s.items().stream()).toList();
        List<MarketingCouponLine> lines=new ArrayList<>(items.size());
        for(int i=0;i<sourceShops.size();i++) {
            CheckoutQuoteSnapshot.Shop shop=sourceShops.get(i);
            for(CheckoutQuoteSnapshot.Item item:shop.items()) lines.add(new MarketingCouponLine(
                    parsePositiveId(shop.shopId(),"shopId"),parsePositiveId(item.spuId(),"spuId"),parsePositiveId(item.skuId(),"skuId"),item.count(),item.itemTotalFee()));
        }
        ServerResponseEntity<Map<String,Object>> response;
        try { var input=new MarketingCouponQuoteRequest(userId,request.getCouponId(),request.getPlatformCouponId(),request.getShopCouponIds(),lines);
            response=replacementSource.get()==null?couponFeignClient.preview(input):couponFeignClient.replacementPreview(new com.mall4j.cloud.api.multishop.dto.CouponReplacementPreviewRequest(replacementSource.get(),input)); }
        catch(RuntimeException ex) { throw new CheckoutException("SERVICE_UNAVAILABLE","暂时无法核验优惠券，请保留原请求稍后重试"); }
        if(response==null) throw new CheckoutException("SERVICE_UNAVAILABLE","暂时无法核验优惠券，请稍后重试");
        if(!response.isSuccess()) {
            String code=response.getCode();
            if(code==null||code.isBlank()||"00000".equals(code))code="SERVICE_UNAVAILABLE";
            throw new CheckoutException(code,"优惠券服务拒绝了当前报价，请检查选择后重试");
        }
        if(response.getData()==null) throw new CheckoutException("SERVICE_UNAVAILABLE","优惠券服务未返回报价，请稍后重试");
        Map<String,Object> data=response.getData(); long discount=number(data.get("discountFee"));
        if(discount<0||discount>sourceShops.stream().mapToLong(CheckoutQuoteSnapshot.Shop::goodsFee).sum())
            throw new CheckoutException("SERVICE_UNAVAILABLE","优惠券服务返回了无效金额");
        Map<String,Long> shopDiscount=longMap(data.get("discountByShop"));
        Map<String,Long> shopCouponFee=longMap(data.get("shopCouponFeeByShop"));
        Map<String,Long> platformCouponFee=longMap(data.get("platformCouponFeeByShop"));
        Map<String,Long> shopByLine=longMap(data.get("shopCouponDiscountByLine"));
        Map<String,Long> platformByLine=longMap(data.get("platformCouponDiscountByLine"));
        Map<String,Long> shopEligible=longMap(data.get("shopEligibleByLine"));
        Map<String,Long> platformEligible=longMap(data.get("platformEligibleByLine"));
        Map<String,String> shopCouponIds=new HashMap<>(); String platformCouponId=request.getPlatformCouponId();
        Object selectedRaw=data.get("selectedCoupons");
        Set<String> expectedIds=new HashSet<>();
        if(request.getCouponId()!=null&&!request.getCouponId().isBlank())expectedIds.add(request.getCouponId());
        if(request.getPlatformCouponId()!=null&&!request.getPlatformCouponId().isBlank())expectedIds.add(request.getPlatformCouponId());
        if(request.getShopCouponIds()!=null)expectedIds.addAll(request.getShopCouponIds().values());
        Set<String> returnedIds=new HashSet<>();
        if(selectedRaw instanceof List<?> selected) for(Object raw:selected) if(raw instanceof Map<?,?> coupon) {
            String instance=Objects.toString(coupon.get("couponInstanceId"),null);
            if(instance==null||!returnedIds.add(instance))throw new CheckoutException("SERVICE_UNAVAILABLE","优惠券服务返回了重复或无ID的券");
            if("PLATFORM".equals(coupon.get("scope"))) platformCouponId=instance;
            else if("SHOP".equals(coupon.get("scope"))&&coupon.get("shopId")!=null) shopCouponIds.put(coupon.get("shopId").toString(),instance);
            else throw new CheckoutException("SERVICE_UNAVAILABLE","优惠券服务返回了未知范围");
        }
        if(!returnedIds.equals(expectedIds))throw new CheckoutException("COUPON_UNAVAILABLE","所选优惠券未能按当前请求确认，请刷新后重试");
        Map<String,Long> byCoupon=longMap(data.get("discountByCouponInstance"));
        if(!byCoupon.keySet().equals(returnedIds)||byCoupon.values().stream().anyMatch(v->v<0)
                ||byCoupon.values().stream().mapToLong(Long::longValue).sum()!=discount)
            throw new CheckoutException("SERVICE_UNAVAILABLE","优惠券金额与券实例分摊不一致");
        List<CheckoutQuoteSnapshot.Shop> updated=new ArrayList<>(); int lineIndex=0;
        for(CheckoutQuoteSnapshot.Shop shop:sourceShops) {
            List<CheckoutQuoteSnapshot.Item> updatedItems=new ArrayList<>();
            for(CheckoutQuoteSnapshot.Item item:shop.items()) {
                long gross=item.itemTotalFee(); long shopFee=shopByLine.getOrDefault(Integer.toString(lineIndex),0L);
                long platformFee=platformByLine.getOrDefault(Integer.toString(lineIndex),0L);
                if(shopFee<0||platformFee<0||shopFee+platformFee>gross) throw new CheckoutException("SERVICE_UNAVAILABLE","优惠券分摊超出商品金额");
                updatedItems.add(new CheckoutQuoteSnapshot.Item(item.cartItemId(),item.spuId(),item.skuId(),item.name(),item.skuName(),
                        item.imageUrl(),item.count(),item.unitPriceFee(),gross,item.availableStock(),item.priceSource(),
                        shopEligible.getOrDefault(Integer.toString(lineIndex),0L),platformEligible.getOrDefault(Integer.toString(lineIndex),0L),
                        shopCouponIds.get(shop.shopId()),platformCouponId,shopFee,platformFee,item.commercialPrice()));
                lineIndex++;
            }
            long shopFee=shopDiscount.getOrDefault(shop.shopId(),0L);
            long shopOnly=shopCouponFee.getOrDefault(shop.shopId(),0L), platformOnly=platformCouponFee.getOrDefault(shop.shopId(),0L);
            if(shopFee!=shopOnly+platformOnly||shopFee>shop.goodsFee()) throw new CheckoutException("SERVICE_UNAVAILABLE","店铺优惠金额分摊不一致");
            updated.add(new CheckoutQuoteSnapshot.Shop(shop.shopId(),shop.shopName(),updatedItems,shop.goodsFee(),shopFee,0,
                    shop.freightFee(),shop.goodsFee()-shopFee+shop.freightFee(),shopOnly,platformOnly,shop.freightBasis()));
        }
        Object available=data.get("availableCoupons"); List<Object> availableCoupons=available instanceof List<?> list?new ArrayList<>(list):List.of();
        if(shopDiscount.values().stream().mapToLong(Long::longValue).sum()!=discount)
            throw new CheckoutException("SERVICE_UNAVAILABLE","优惠券店铺分摊不守恒");
        if(shopByLine.values().stream().mapToLong(Long::longValue).sum()!=shopCouponFee.values().stream().mapToLong(Long::longValue).sum()
                ||platformByLine.values().stream().mapToLong(Long::longValue).sum()!=platformCouponFee.values().stream().mapToLong(Long::longValue).sum())
            throw new CheckoutException("SERVICE_UNAVAILABLE","优惠券订单行分摊不守恒");
        return new CouponQuote(List.copyOf(updated),discount,List.copyOf(availableCoupons),Map.copyOf(shopDiscount),Map.copyOf(shopCouponFee),Map.copyOf(platformCouponFee));
    }

    private boolean pointsShortage(RuntimeException ex) {
        if (ex instanceof com.mall4j.cloud.common.exception.ApiV1Exception api && "POINTS_INSUFFICIENT".equals(api.getCode())) return true;
        try {
            String text = ex instanceof feign.FeignException feign ? feign.contentUTF8() : String.valueOf(ex.getMessage());
            return text != null && text.contains("POINTS_INSUFFICIENT");
        } catch (RuntimeException ignored) { return false; }
    }

    private PointsQuote applyPoints(Long userId,Long requested,CouponQuote coupon,List<ShopCartOrderVO> orders) {
        List<CheckoutQuoteSnapshot.Shop> shops=coupon.shops(); long goodsFee=shops.stream().mapToLong(CheckoutQuoteSnapshot.Shop::goodsFee).reduce(0L,Math::addExact);
        long points=requested==null?0:requested;
        long postCouponGoods=Math.subtractExact(goodsFee,coupon.discountFee());
        if (!marketingTransactionsEnabled) {
            long total = Math.addExact(postCouponGoods,
                    shops.stream().mapToLong(CheckoutQuoteSnapshot.Shop::freightFee).reduce(0L, Math::addExact));
            return new PointsQuote(List.copyOf(shops), List.copyOf(orders), 0, 0, total);
        }
        ServerResponseEntity<Map<String,Object>> result;
        try { result=replacementSource.get()==null?pointsFeignClient.preview(new PointsPreviewRequest(userId,points,postCouponGoods)):pointsFeignClient.replacementPreview(new com.mall4j.cloud.api.user.dto.PointsReplacementPreviewRequest(userId,replacementSource.get(),points,postCouponGoods)); }
        catch(RuntimeException ex) {
            if(pointsShortage(ex)) throw new CheckoutException("POINTS_INSUFFICIENT","可用积分不足，请减少积分抵扣数量");
            throw new CheckoutException("SERVICE_UNAVAILABLE","暂时无法核验积分，请保留原报价请求稍后重试");
        }
        if(result!=null && !result.isSuccess() && "POINTS_INSUFFICIENT".equals(result.getCode())) throw new CheckoutException("POINTS_INSUFFICIENT","可用积分不足，请减少积分抵扣数量");
        if(result==null||!result.isSuccess()||result.getData()==null) throw new CheckoutException("SERVICE_UNAVAILABLE","暂时无法核验积分，请稍后重试");
        Map<String,Object> data=result.getData();
        long fee=number(data.get("pointsFee")); long available=number(data.get("availablePoints"));
        if(fee!=points||fee<0||fee>postCouponGoods/2) throw new CheckoutException("SERVICE_UNAVAILABLE","积分服务返回了无效金额");
        if(shops.size()!=orders.size()) throw new CheckoutException("CHECKOUT_INTERNAL_ERROR","积分分摊基础金额不一致");
        if(fee==0) return new PointsQuote(List.copyOf(shops),List.copyOf(orders),0,available,postCouponGoods+shops.stream().mapToLong(CheckoutQuoteSnapshot.Shop::freightFee).sum());
        Map<String,Long> allocations=allocateShopPoints(fee,shops);
        List<CheckoutQuoteSnapshot.Shop> updatedShops=new ArrayList<>(shops.size());
        List<ShopCartOrderVO> updatedOrders=new ArrayList<>(orders.size());
        long payable=0;
        for(int i=0;i<shops.size();i++) {
            CheckoutQuoteSnapshot.Shop shop=shops.get(i); long shopPoints=allocations.get(shop.shopId());
            long shopPayable=Math.addExact(Math.subtractExact(Math.subtractExact(shop.goodsFee(),shop.discountFee()),shopPoints),shop.freightFee());
            updatedShops.add(new CheckoutQuoteSnapshot.Shop(shop.shopId(),shop.shopName(),shop.items(),shop.goodsFee(),shop.discountFee(),shopPoints,shop.freightFee(),shopPayable,shop.shopCouponFee(),shop.platformCouponFee(),shop.freightBasis()));
            ShopCartOrderVO order=orders.get(i); order.setTotal(shopPayable); updatedOrders.add(order); payable=Math.addExact(payable,shopPayable);
        }
        return new PointsQuote(List.copyOf(updatedShops),List.copyOf(updatedOrders),fee,available,payable);
    }

    private Map<String,Long> allocateShopPoints(long points,List<CheckoutQuoteSnapshot.Shop> shops) {
        long gross=shops.stream().mapToLong(s->Math.subtractExact(s.goodsFee(),s.discountFee())).reduce(0L,Math::addExact);
        Map<String,Long> result=new HashMap<>(); List<ShopRemainder> remainders=new ArrayList<>(); long allocated=0;
        java.math.BigInteger divisor=java.math.BigInteger.valueOf(gross);
        for(CheckoutQuoteSnapshot.Shop shop:shops) {
            var split=java.math.BigInteger.valueOf(points).multiply(java.math.BigInteger.valueOf(shop.goodsFee()-shop.discountFee())).divideAndRemainder(divisor);
            long floor=split[0].longValueExact(); result.put(shop.shopId(),floor); allocated=Math.addExact(allocated,floor);
            remainders.add(new ShopRemainder(shop.shopId(),split[1]));
        }
        remainders.sort(java.util.Comparator.comparing(ShopRemainder::remainder).reversed().thenComparingLong(x->Long.parseLong(x.shopId())));
        for(int i=0;i<points-allocated;i++) { String id=remainders.get(i).shopId(); result.put(id,result.get(id)+1); }
        return result;
    }

    private long number(Object value) { if(value instanceof Number n) return n.longValue(); throw new CheckoutException("SERVICE_UNAVAILABLE","积分服务返回了无效数据"); }
    private Map<String,Long> longMap(Object value) { if(!(value instanceof Map<?,?> map)) return Map.of(); Map<String,Long> out=new HashMap<>(); map.forEach((k,v)->{if(v instanceof Number n)out.put(Objects.toString(k),n.longValue());}); return out; }
    private record CouponQuote(List<CheckoutQuoteSnapshot.Shop> shops,long discountFee,List<Object> availableCoupons,
            Map<String,Long> discountByShop,Map<String,Long> shopCouponFeeByShop,Map<String,Long> platformCouponFeeByShop) { }
    private record PointsQuote(List<CheckoutQuoteSnapshot.Shop> shops,List<ShopCartOrderVO> orders,long pointsFee,long availablePoints,long payableFee) { }
    private record ShopRemainder(String shopId,java.math.BigInteger remainder) { }

    private Map<String, String> validateRemarks(Map<String, String> remarks, Long shopId) {
        if (remarks == null || remarks.isEmpty()) return Map.of();
        String shopKey = String.valueOf(shopId);
        Map<String, String> errors = new LinkedHashMap<>();
        if (remarks.size() > 100) errors.put("remarksByShop", "最多支持 100 个店铺键");
        remarks.forEach((key, value) -> {
            validateOptionalId(key, "remarksByShop." + key, errors);
            if (!shopKey.equals(key)) errors.put("remarksByShop." + key, "备注只能对应本次商品所属店铺");
            if (value == null || value.indexOf('\u0000') >= 0 || value.length() > 200) {
                errors.put("remarksByShop." + key, "备注必须是字符串且最多 200 个字符");
            }
        });
        if (!errors.isEmpty()) {
            throw new CheckoutException("VALIDATION_FAILED", "店铺备注无效",
                    new CheckoutErrorData("VALIDATION_FAILED", null, null, null, null,
                            Map.of("fieldErrors", errors)));
        }
        return Map.copyOf(remarks);
    }

    private CheckoutException unavailable(Long skuId, int count, String message) {
        return new CheckoutException("PRODUCT_UNAVAILABLE", message == null || message.isBlank()
                ? "商品当前不可售，请重新选择商品" : message,
                new CheckoutErrorData("PRODUCT_UNAVAILABLE", String.valueOf(skuId), count, null, null, null));
    }

    private boolean isHttpUrl(String value) {
        if (value == null || value.isBlank()) return false;
        try {
            java.net.URI uri = java.net.URI.create(value);
            return uri.isAbsolute() && ("https".equalsIgnoreCase(uri.getScheme())
                    || "http".equalsIgnoreCase(uri.getScheme())) && uri.getHost() != null;
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    public com.mall4j.cloud.api.product.vo.CommercialPrice commercialPrice(Long user,Long sku,int quantity,List<Long> retainedItems){
        var response=commercialPrices.price(new com.mall4j.cloud.api.product.dto.CommercialPriceRequest(user,sku,quantity,retainedItems));
        if(response==null || !response.isSuccess() || response.getData()==null)throw new CheckoutException(response!=null && Set.of("PRODUCT_UNAVAILABLE","PURCHASE_LIMIT","OUT_OF_STOCK","ACTIVITY_NOT_ACTIVE","PRICE_CHANGED").contains(response.getCode())?response.getCode():"SERVICE_UNAVAILABLE","商品优惠价格暂不可核验");
        var value=response.getData();if(!sku.toString().equals(value.skuId()) || value.effectivePriceFee()<0 || value.effectivePriceFee()>1_000_000_000_000L)throw new CheckoutException("SERVICE_UNAVAILABLE","商品价格投影无效");return value;
    }

    public static Long parsePositiveId(String raw, String field) {
        try {
            if (raw == null || !raw.matches("[1-9][0-9]{0,18}")) throw new NumberFormatException();
            long id = Long.parseLong(raw);
            if (id <= 0) throw new NumberFormatException();
            return id;
        } catch (RuntimeException ex) {
            throw new CheckoutException("VALIDATION_FAILED", field + " 必须是 Long 范围内的正十进制字符串",
                    new CheckoutErrorData("VALIDATION_FAILED", null, null, null, null,
                            Map.of("fieldErrors", Map.of(field, "必须是 Long 范围内的正十进制字符串"))));
        }
    }

    private Map<String, Object> validateAndSnapshotInvoice(Map<String, Object> invoice) {
        if (invoice == null) return Map.of("type", "NONE");
        if (invoice.isEmpty()) throw invoiceError("invoice.type", "请选择有效的发票类型");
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
        putRequiredInvoiceField(invoice, normalized, "taxNumber", 30);
        if ("VAT".equals(type)) {
            putRequiredInvoiceField(invoice, normalized, "bankName", 100);
            putRequiredInvoiceField(invoice, normalized, "bankAccount", 40);
            putRequiredInvoiceField(invoice, normalized, "companyAddress", 200);
            putRequiredInvoiceField(invoice, normalized, "companyPhone", 30);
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
