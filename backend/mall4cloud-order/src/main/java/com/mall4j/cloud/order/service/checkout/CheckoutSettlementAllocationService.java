package com.mall4j.cloud.order.service.checkout;

import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.order.dto.app.CheckoutQuoteSnapshot;
import com.mall4j.cloud.order.mapper.CheckoutMapper;
import com.mall4j.cloud.order.model.Order;
import com.mall4j.cloud.order.model.OrderItem;
import com.mall4j.cloud.order.model.OrderItemSettlementSnapshot;
import com.mall4j.cloud.order.model.OrderSettlementSnapshot;
import com.mall4j.cloud.order.model.OrderItemMarketingAllocation;
import com.mall4j.cloud.order.mapper.OrderItemMarketingAllocationMapper;
import com.mall4j.cloud.api.user.dto.PointsReservationLineDTO;
import com.mall4j.cloud.order.service.OrderItemService;
import com.mall4j.cloud.order.service.OrderService;
import com.mall4j.cloud.api.product.feign.SpuFeignClient;
import com.mall4j.cloud.api.multishop.feign.ShopHeadInfoFeignClient;
import com.mall4j.cloud.api.product.vo.SpuVO;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.math.BigInteger;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Queue;
import java.util.function.ToLongFunction;
import java.util.stream.Collectors;

/** Persists the quote-backed fee split alongside the committed child orders. */
@Service
public class CheckoutSettlementAllocationService {
    private static final String SOURCE = "SERVER_CHECKOUT_SNAPSHOT";

    private final CheckoutMapper checkoutMapper;
    private final OrderService orderService;
    private final OrderItemService orderItemService;
    private final OrderItemMarketingAllocationMapper marketingAllocationMapper;
    @Autowired private SpuFeignClient spuFeignClient;
    @Autowired private ShopHeadInfoFeignClient shopHeadInfoFeignClient;
    @Autowired private CheckoutPolicyReadExecutor policyReads;

    public CheckoutSettlementAllocationService(CheckoutMapper checkoutMapper, OrderService orderService,
                                                OrderItemService orderItemService,
                                                OrderItemMarketingAllocationMapper marketingAllocationMapper) {
        this.checkoutMapper = checkoutMapper;
        this.orderService = orderService;
        this.orderItemService = orderItemService;
        this.marketingAllocationMapper=marketingAllocationMapper;
    }

    public List<PointsReservationLineDTO> persist(Long userId,CheckoutQuoteSnapshot quote,List<Long> orderIds){return persist(userId,quote,orderIds,false);}
    public List<PointsReservationLineDTO> persistReplacement(Long userId,CheckoutQuoteSnapshot quote,List<Long> orderIds){return persist(userId,quote,orderIds,true);}
    private List<PointsReservationLineDTO> persist(Long userId, CheckoutQuoteSnapshot quote, List<Long> orderIds,boolean replacement) {
        if (userId == null || quote == null || quote.quoteId() == null || orderIds == null
                || orderIds.size() != quote.shops().size()) {
            throw new CheckoutException("CHECKOUT_INTERNAL_ERROR", "订单费用分摊与报价子单数量不一致");
        }
        List<PointsReservationLineDTO> points=new ArrayList<>();
        for (int i = 0; i < orderIds.size(); i++) points.addAll(persistShop(userId, quote.quoteId(), quote.shops().get(i), orderIds.get(i),replacement));
        return List.copyOf(points);
    }

    private List<PointsReservationLineDTO> persistShop(Long userId, String quoteId, CheckoutQuoteSnapshot.Shop shop, Long orderId,boolean replacement) {
        Order order = orderService.getOrderByOrderIdAndUserId(orderId, userId);
        long shopId = parseId(shop.shopId());
        if (!Objects.equals(order.getShopId(), shopId)) {
            throw new CheckoutException("CHECKOUT_INTERNAL_ERROR", "订单店铺与服务器报价快照不匹配");
        }
        List<OrderItem> persistedItems = orderItemService.listOrderItemsByOrderId(orderId);
        List<CheckoutQuoteSnapshot.Item> quoteItems = shop.items() == null ? List.of() : shop.items();
        if (persistedItems == null || persistedItems.isEmpty() || persistedItems.size() != quoteItems.size()) {
            throw new CheckoutException("CHECKOUT_INTERNAL_ERROR", "订单明细与服务器报价快照不匹配");
        }

        Map<Long, String> priorReturnPolicies = Map.of();
        if (replacement) {
            List<OrderItemSettlementSnapshot> previous = checkoutMapper.getOrderItemSettlementSnapshots(orderId, userId);
            if (previous != null) {
                priorReturnPolicies = previous.stream().filter(Objects::nonNull)
                        .filter(row -> row.getOrderItemId() != null)
                        .filter(row -> row.getReturnPolicySnapshotJson() != null)
                        .collect(Collectors.toMap(OrderItemSettlementSnapshot::getOrderItemId,
                                OrderItemSettlementSnapshot::getReturnPolicySnapshotJson, (left, right) -> left));
            }
        }

        Map<String, Queue<CheckoutQuoteSnapshot.Item>> quoteItemsByKey = new HashMap<>();
        for (CheckoutQuoteSnapshot.Item item : quoteItems) {
            quoteItemsByKey.computeIfAbsent(lineKey(item.spuId(), item.skuId(), item.count(), item.itemTotalFee()),
                    ignored -> new ArrayDeque<>()).add(item);
        }
        List<LineBasis> basis = new ArrayList<>(persistedItems.size());
        for (OrderItem item : persistedItems) {
            String key = lineKey(text(item.getSpuId()), text(item.getSkuId()), item.getCount(), item.getSpuTotalAmount());
            Queue<CheckoutQuoteSnapshot.Item> candidates = quoteItemsByKey.get(key);
            if (candidates == null || candidates.isEmpty()) {
                throw new CheckoutException("CHECKOUT_INTERNAL_ERROR", "订单明细价格无法关联到服务器报价快照");
            }
            CheckoutQuoteSnapshot.Item quoteItem = candidates.remove();
            basis.add(new LineBasis(item, quoteItem, quoteItem.itemTotalFee()));
        }
        if (quoteItemsByKey.values().stream().anyMatch(items -> !items.isEmpty())) {
            throw new CheckoutException("CHECKOUT_INTERNAL_ERROR", "服务器报价快照存在未落入订单的商品明细");
        }

        long goodsFee = nonNegative(shop.goodsFee());
        long discountFee = nonNegative(shop.discountFee());
        long pointsFee = nonNegative(shop.pointsFee());
        long freightFee = nonNegative(shop.freightFee());
        long payableFee = nonNegative(shop.payableFee());
        long grossLineSum = basis.stream().mapToLong(LineBasis::grossFee).reduce(0L, Math::addExact);
        if (goodsFee != grossLineSum || discountFee + pointsFee > goodsFee
                || Math.addExact(Math.subtractExact(goodsFee, Math.addExact(discountFee, pointsFee)), freightFee) != payableFee) {
            throw new CheckoutException("CHECKOUT_INTERNAL_ERROR", "服务器报价的费用分项不守恒，订单提交已回滚");
        }

        if(Math.addExact(shop.shopCouponFee(),shop.platformCouponFee())!=discountFee)
            throw new CheckoutException("CHECKOUT_INTERNAL_ERROR","店铺券和平台券分摊金额不一致");
        Map<Long,Long> shopCoupons=allocateByBasis(shop.shopCouponFee(),basis,LineBasis::shopCouponBasis);
        Map<Long,Long> platformCoupons=allocateByBasis(shop.platformCouponFee(),basis,LineBasis::platformCouponBasis);
        Map<Long,Long> postCoupon=new HashMap<>();
        for(LineBasis line:basis) {
            long used=Math.addExact(shopCoupons.get(line.orderItem().getOrderItemId()),platformCoupons.get(line.orderItem().getOrderItemId()));
            if(used>line.grossFee())throw new CheckoutException("CHECKOUT_INTERNAL_ERROR","营销优惠超过商品实付基数");
            postCoupon.put(line.orderItem().getOrderItemId(),line.grossFee()-used);
        }
        long postCouponGoods=postCoupon.values().stream().mapToLong(Long::longValue).reduce(0L,Math::addExact);
        if(pointsFee>postCouponGoods/2)throw new CheckoutException("CHECKOUT_INTERNAL_ERROR","积分抵扣超过券后商品金额的50%");
        Map<Long,Long> points=allocateByBasis(pointsFee,basis,line->postCoupon.get(line.orderItem().getOrderItemId()));
        Map<Long,Long> paidGoods=new HashMap<>();
        for(LineBasis line:basis) {
            long id=line.orderItem().getOrderItemId();
            paidGoods.put(id,Math.subtractExact(postCoupon.get(id),points.get(id)));
        }
        long netGoodsFee = goodsFee - discountFee - pointsFee;
        if(paidGoods.values().stream().mapToLong(Long::longValue).reduce(0L,Math::addExact)!=netGoodsFee)
            throw new CheckoutException("CHECKOUT_INTERNAL_ERROR","商品权益分摊未守恒");
        OrderSettlementSnapshot snapshot = new OrderSettlementSnapshot();
        snapshot.setOrderId(orderId); snapshot.setUserId(userId); snapshot.setShopId(shopId); snapshot.setQuoteId(quoteId);
        snapshot.setGoodsFee(goodsFee); snapshot.setDiscountFee(discountFee); snapshot.setPointsFee(pointsFee);
        snapshot.setFreightFee(freightFee); snapshot.setPayableFee(payableFee); snapshot.setSource(SOURCE);
        if (shop.freightBasis()==null || shop.freightBasis().freightFee()!=freightFee) throw new CheckoutException("CHECKOUT_INTERNAL_ERROR","运费计算依据缺失");
        try { snapshot.setFreightBasisJson(new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(shop.freightBasis())); }
        catch (Exception ex) { throw new CheckoutException("CHECKOUT_INTERNAL_ERROR","运费计算依据无法保存"); }
        if ((replacement?checkoutMapper.insertReplacementSettlementSnapshot(snapshot):checkoutMapper.insertOrderSettlementSnapshot(snapshot)) != 1) {
            throw new CheckoutException("CHECKOUT_INTERNAL_ERROR", "订单费用快照保存失败，提交已回滚");
        }

        List<OrderItemSettlementSnapshot> rows = new ArrayList<>(basis.size());
        // Repeated lines for the same SPU share the same purchase-time policy.
        // This cache lives only for this child order's current commit.
        Map<Long, String> returnPolicies = new HashMap<>();
        for (LineBasis line : basis) {
            OrderItem item = line.orderItem();
            OrderItemSettlementSnapshot allocation = new OrderItemSettlementSnapshot();
            allocation.setOrderItemId(item.getOrderItemId()); allocation.setOrderId(orderId);
            Long itemId=item.getOrderItemId();
            allocation.setUserId(userId); allocation.setShopId(shopId); allocation.setQuantity(item.getCount());
            allocation.setGrossGoodsFee(line.grossFee()); allocation.setPaidGoodsFee(paidGoods.get(itemId));
            allocation.setQuoteId(quoteId); allocation.setSource(SOURCE);
            allocation.setReturnPolicySnapshotJson(replacement ? priorReturnPolicies.get(itemId)
                    : returnPolicies.computeIfAbsent(item.getSpuId(), ignored -> captureReturnPolicy(item, shopId, order.getDeliveryType())));
            rows.add(allocation);
        }
        if ((replacement?checkoutMapper.insertReplacementItemSettlementSnapshots(rows):checkoutMapper.insertOrderItemSettlementSnapshots(rows)) != rows.size()) {
            throw new CheckoutException("CHECKOUT_INTERNAL_ERROR", "订单行成交分摊保存失败，提交已回滚");
        }
        List<OrderItemMarketingAllocation> marketingRows=new ArrayList<>(basis.size());
        for(LineBasis line:basis) {
            OrderItem item=line.orderItem();long itemId=item.getOrderItemId();CheckoutQuoteSnapshot.Item quoted=line.quoteItem();
            OrderItemMarketingAllocation row=new OrderItemMarketingAllocation();row.setOrderItemId(itemId);row.setOrderId(orderId);row.setUserId(userId);row.setShopId(shopId);row.setQuoteId(quoteId);
            row.setGoodsFee(line.grossFee());row.setShopCouponFee(shopCoupons.get(itemId));row.setPlatformCouponFee(platformCoupons.get(itemId));row.setPointsFee(points.get(itemId));row.setPaidGoodsFee(paidGoods.get(itemId));
            row.setShopCouponInstanceId(quoted.shopCouponInstanceId());row.setPlatformCouponInstanceId(quoted.platformCouponInstanceId());marketingRows.add(row);
        }
        if((replacement?marketingAllocationMapper.insertReplacementBatch(marketingRows):marketingAllocationMapper.insertBatch(marketingRows))!=marketingRows.size())throw new CheckoutException("CHECKOUT_INTERNAL_ERROR","商品营销明细快照保存失败");
        return basis.stream().map(line->{long itemId=line.orderItem().getOrderItemId();return new PointsReservationLineDTO(Long.toString(itemId),points.get(itemId));})
                .filter(line->line.points()!=null&&line.points()>0).toList();
    }

    /** Capture the effective consumer promise while the original order is committed. */
    String captureReturnPolicy(OrderItem item, long shopId, Integer deliveryType) {
        if (spuFeignClient == null || shopHeadInfoFeignClient == null) {
            throw new CheckoutException("CHECKOUT_INTERNAL_ERROR", "下单时退货政策服务未配置，无法保存成交快照");
        }
        ServerResponseEntity<SpuVO> productResult;
        ServerResponseEntity<Map<String, Object>> shopResult;
        java.util.concurrent.Future<ServerResponseEntity<Map<String, Object>>> shopRead = null;
        java.util.concurrent.Future<ServerResponseEntity<SpuVO>> productRead = null;
        try {
            if (policyReads != null) {
                long deadline = policyReads.deadlineNanos();
                shopRead = policyReads.submit(() -> shopHeadInfoFeignClient.getShopHeadInfo(
                        Long.toString(shopId), Long.toString(item.getSpuId())));
                productRead = policyReads.submit(() -> spuFeignClient.consumerPolicy(item.getSpuId()));
                productResult = policyReads.await(productRead, deadline);
                shopResult = policyReads.await(shopRead, deadline);
            } else {
                productResult = spuFeignClient.consumerPolicy(item.getSpuId());
                shopResult = shopHeadInfoFeignClient.getShopHeadInfo(Long.toString(shopId), Long.toString(item.getSpuId()));
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new CheckoutException("SERVICE_UNAVAILABLE", "暂时无法确认成交时的退货政策，请稍后重试");
        } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException | RuntimeException ex) {
            throw new CheckoutException("SERVICE_UNAVAILABLE", "暂时无法确认成交时的退货政策，请稍后重试");
        } finally {
            if (shopRead != null && !shopRead.isDone()) shopRead.cancel(true);
            if (productRead != null && !productRead.isDone()) productRead.cancel(true);
        }
        SpuVO product = productResult == null || !productResult.isSuccess() ? null : productResult.getData();
        Map<String, Object> shop = shopResult == null || !shopResult.isSuccess() ? null : shopResult.getData();
        if (product == null || !Objects.equals(product.getSpuId(), item.getSpuId())
                || !Objects.equals(product.getShopId(), shopId) || product.getSupportsSevenDay() == null
                || shop == null || !Objects.equals(String.valueOf(shop.get("shopId")), Long.toString(shopId))) {
            throw new CheckoutException("SERVICE_UNAVAILABLE", "暂时无法确认成交时的退货政策，请稍后重试");
        }
        Object rawPromises = shop.get("servicePromises");
        if (!(rawPromises instanceof List<?> promises)) {
            throw new CheckoutException("SERVICE_UNAVAILABLE", "店铺退货政策响应无效，请稍后重试");
        }
        boolean shopSevenDayPromise = promises.stream().anyMatch(value -> value instanceof Map<?, ?> promise
                && "RETURN_7D".equals(promise.get("code")));
        boolean excludedDelivery = Objects.equals(deliveryType, 3);
        boolean effective = Boolean.TRUE.equals(product.getSupportsSevenDay()) && shopSevenDayPromise && !excludedDelivery;
        String exclusions = excludedDelivery ? "[\"VIRTUAL_DELIVERY\"]" : "[]";
        return "{\"version\":1,\"source\":\"SERVER_PURCHASE_POLICY\",\"productSupportsSevenDay\":"
                + product.getSupportsSevenDay() + ",\"shopSevenDayPromise\":" + shopSevenDayPromise
                + ",\"effective\":" + effective + ",\"evidenceComplete\":true,\"exclusions\":" + exclusions + ",\"capturedAt\":\""
                + java.time.Instant.now() + "\"}";
    }

    static Map<Long,Long> allocateByBasis(long amount,List<LineBasis> lines,ToLongFunction<LineBasis> basisFn) {
        if(amount<0||lines==null||lines.isEmpty())throw new IllegalArgumentException("invalid allocation input");
        long total=lines.stream().mapToLong(basisFn).reduce(0L,Math::addExact);
        if(total==0){if(amount!=0)throw new CheckoutException("CHECKOUT_INTERNAL_ERROR","优惠分摊没有符合条件的商品");return lines.stream().collect(Collectors.toUnmodifiableMap(l->l.orderItem().getOrderItemId(),l->0L));}
        if(amount>total)throw new CheckoutException("CHECKOUT_INTERNAL_ERROR","优惠分摊超过符合条件商品金额");
        Map<Long,Long> out=new HashMap<>();List<Remainder> remainders=new ArrayList<>();long allocated=0;
        BigInteger divisor=BigInteger.valueOf(total);
        for(LineBasis line:lines){long weight=basisFn.applyAsLong(line);var split=BigInteger.valueOf(amount).multiply(BigInteger.valueOf(weight)).divideAndRemainder(divisor);long floor=split[0].longValueExact();long id=line.orderItem().getOrderItemId();out.put(id,floor);allocated=Math.addExact(allocated,floor);remainders.add(new Remainder(id,split[1]));}
        remainders.sort(Comparator.comparing(Remainder::remainder).reversed().thenComparing(Remainder::orderItemId));
        for(int i=0;i<amount-allocated;i++){Long id=remainders.get(i).orderItemId();out.put(id,out.get(id)+1);}
        return Map.copyOf(out);
    }

    /** R05 largest-remainder allocation. Ties are stable on the persisted order item ID. */
    static Map<Long, Long> allocateGoodsFee(long amount, List<LineBasis> lines) {
        if (amount < 0 || lines == null || lines.isEmpty()) throw new IllegalArgumentException("invalid allocation input");
        long grossTotal = lines.stream().mapToLong(LineBasis::grossFee).reduce(0L, Math::addExact);
        if (grossTotal == 0) {
            if (amount != 0) throw new IllegalArgumentException("nonzero allocation against zero goods");
            Map<Long, Long> zero = new HashMap<>();
            lines.forEach(line -> zero.put(line.orderItem().getOrderItemId(), 0L));
            return Map.copyOf(zero);
        }
        if (amount > grossTotal) throw new IllegalArgumentException("allocated goods fee exceeds gross goods fee");
        Map<Long, Long> result = new HashMap<>();
        List<Remainder> remainders = new ArrayList<>(lines.size());
        long allocated = 0;
        BigInteger divisor = BigInteger.valueOf(grossTotal);
        for (LineBasis line : lines) {
            BigInteger numerator = BigInteger.valueOf(amount).multiply(BigInteger.valueOf(line.grossFee()));
            BigInteger[] split = numerator.divideAndRemainder(divisor);
            long floor = split[0].longValueExact();
            result.put(line.orderItem().getOrderItemId(), floor);
            allocated = Math.addExact(allocated, floor);
            remainders.add(new Remainder(line.orderItem().getOrderItemId(), split[1]));
        }
        long remaining = amount - allocated;
        remainders.sort(Comparator.comparing(Remainder::remainder).reversed().thenComparing(Remainder::orderItemId));
        for (int i = 0; i < remaining; i++) {
            Long orderItemId = remainders.get(i).orderItemId();
            result.put(orderItemId, result.get(orderItemId) + 1);
        }
        return Map.copyOf(result);
    }

    private long nonNegative(long value) {
        if (value < 0 || value > 1_000_000_000_000L) throw new CheckoutException("CHECKOUT_INTERNAL_ERROR", "报价费用分项超出允许范围");
        return value;
    }

    private long parseId(String id) {
        try {
            if (id == null || !id.matches("[1-9][0-9]{0,18}")) throw new NumberFormatException();
            return Long.parseLong(id);
        } catch (NumberFormatException ex) {
            throw new CheckoutException("CHECKOUT_INTERNAL_ERROR", "报价店铺 ID 无效");
        }
    }

    private String text(Long id) { return id == null ? null : Long.toString(id); }
    private String lineKey(String spuId, String skuId, Integer count, Long amount) {
        return String.valueOf(spuId) + ':' + skuId + ':' + count + ':' + amount;
    }

    record LineBasis(OrderItem orderItem, CheckoutQuoteSnapshot.Item quoteItem, long grossFee) {
        LineBasis(OrderItem orderItem,long grossFee) {
            this(orderItem,new CheckoutQuoteSnapshot.Item(null,"1","1","test","test","https://test.invalid/item",1,grossFee,grossFee,null,"BASE"),grossFee);
        }
        long shopCouponBasis(){return quoteItem.shopCouponEligibleFee();}
        long platformCouponBasis(){return quoteItem.platformCouponEligibleFee();}
    }
    private record Remainder(Long orderItemId, BigInteger remainder) { }
}
