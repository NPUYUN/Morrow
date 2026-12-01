package com.mall4j.cloud.order.service.checkout;

import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.order.dto.app.CheckoutQuoteSnapshot;
import com.mall4j.cloud.order.mapper.CheckoutMapper;
import com.mall4j.cloud.order.model.Order;
import com.mall4j.cloud.order.model.OrderItem;
import com.mall4j.cloud.order.model.OrderItemSettlementSnapshot;
import com.mall4j.cloud.order.model.OrderSettlementSnapshot;
import com.mall4j.cloud.order.service.OrderItemService;
import com.mall4j.cloud.order.service.OrderService;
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

/** Persists the quote-backed fee split alongside the committed child orders. */
@Service
public class CheckoutSettlementAllocationService {
    private static final String SOURCE = "SERVER_CHECKOUT_SNAPSHOT";

    private final CheckoutMapper checkoutMapper;
    private final OrderService orderService;
    private final OrderItemService orderItemService;

    public CheckoutSettlementAllocationService(CheckoutMapper checkoutMapper, OrderService orderService,
                                                OrderItemService orderItemService) {
        this.checkoutMapper = checkoutMapper;
        this.orderService = orderService;
        this.orderItemService = orderItemService;
    }

    public void persist(Long userId, CheckoutQuoteSnapshot quote, List<Long> orderIds) {
        if (userId == null || quote == null || quote.quoteId() == null || orderIds == null
                || orderIds.size() != quote.shops().size()) {
            throw new CheckoutException("CHECKOUT_INTERNAL_ERROR", "订单费用分摊与报价子单数量不一致");
        }
        for (int i = 0; i < orderIds.size(); i++) {
            persistShop(userId, quote.quoteId(), quote.shops().get(i), orderIds.get(i));
        }
    }

    private void persistShop(Long userId, String quoteId, CheckoutQuoteSnapshot.Shop shop, Long orderId) {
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
            basis.add(new LineBasis(item, quoteItem.itemTotalFee()));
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

        long netGoodsFee = goodsFee - discountFee - pointsFee;
        Map<Long, Long> allocations = allocateGoodsFee(netGoodsFee, basis);
        OrderSettlementSnapshot snapshot = new OrderSettlementSnapshot();
        snapshot.setOrderId(orderId); snapshot.setUserId(userId); snapshot.setShopId(shopId); snapshot.setQuoteId(quoteId);
        snapshot.setGoodsFee(goodsFee); snapshot.setDiscountFee(discountFee); snapshot.setPointsFee(pointsFee);
        snapshot.setFreightFee(freightFee); snapshot.setPayableFee(payableFee); snapshot.setSource(SOURCE);
        if (checkoutMapper.insertOrderSettlementSnapshot(snapshot) != 1) {
            throw new CheckoutException("CHECKOUT_INTERNAL_ERROR", "订单费用快照保存失败，提交已回滚");
        }

        List<OrderItemSettlementSnapshot> rows = new ArrayList<>(basis.size());
        for (LineBasis line : basis) {
            OrderItem item = line.orderItem();
            OrderItemSettlementSnapshot allocation = new OrderItemSettlementSnapshot();
            allocation.setOrderItemId(item.getOrderItemId()); allocation.setOrderId(orderId);
            allocation.setUserId(userId); allocation.setShopId(shopId); allocation.setQuantity(item.getCount());
            allocation.setGrossGoodsFee(line.grossFee()); allocation.setPaidGoodsFee(allocations.get(item.getOrderItemId()));
            allocation.setQuoteId(quoteId); allocation.setSource(SOURCE);
            rows.add(allocation);
        }
        if (checkoutMapper.insertOrderItemSettlementSnapshots(rows) != rows.size()) {
            throw new CheckoutException("CHECKOUT_INTERNAL_ERROR", "订单行成交分摊保存失败，提交已回滚");
        }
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

    record LineBasis(OrderItem orderItem, long grossFee) { }
    private record Remainder(Long orderItemId, BigInteger remainder) { }
}
