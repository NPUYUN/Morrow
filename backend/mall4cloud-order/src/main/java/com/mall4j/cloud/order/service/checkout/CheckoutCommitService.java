package com.mall4j.cloud.order.service.checkout;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.api.order.vo.CheckoutPaymentGroupVO;
import com.mall4j.cloud.api.product.feign.SkuStockLockFeignClient;
import com.mall4j.cloud.api.product.feign.StockConsumptionResult;
import com.mall4j.cloud.api.user.feign.UserAddrFeignClient;
import com.mall4j.cloud.common.order.vo.UserAddrVO;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.util.BeanUtil;
import com.mall4j.cloud.common.order.vo.ShopCartOrderVO;
import com.mall4j.cloud.order.dto.app.CheckoutQuoteRequest;
import com.mall4j.cloud.order.dto.app.CheckoutQuoteSnapshot;
import com.mall4j.cloud.order.mapper.CheckoutMapper;
import com.mall4j.cloud.order.model.CheckoutQuoteEntity;
import com.mall4j.cloud.order.model.CheckoutPaymentGroupOrder;
import com.mall4j.cloud.order.model.CheckoutTrade;
import com.mall4j.cloud.order.model.Order;
import com.mall4j.cloud.order.model.OrderAddr;
import com.mall4j.cloud.order.service.OrderAddrService;
import com.mall4j.cloud.order.service.OrderService;
import com.mall4j.cloud.order.service.CartCleanupPolicy;
import com.mall4j.cloud.order.vo.app.CheckoutSubmitVO;
import io.seata.spring.annotation.GlobalTransactional;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class CheckoutCommitService {
    @Autowired private CheckoutMapper checkoutMapper;
    @Autowired private CheckoutQuoteFactory quoteFactory;
    @Autowired private CheckoutPricingService pricingService;
    @Autowired private OrderService orderService;
    @Autowired private CheckoutSettlementAllocationService settlementAllocationService;
    @Autowired private OrderAddrService orderAddrService;
    @Autowired private UserAddrFeignClient userAddrFeignClient;
    @Autowired private SkuStockLockFeignClient skuStockLockFeignClient;
    @Autowired private ObjectMapper objectMapper;

    @GlobalTransactional(name = "morrow-checkout-submit", rollbackFor = Exception.class)
    @Transactional(rollbackFor = Exception.class)
    public CheckoutSubmitVO commit(Long userId, String quoteId, String idempotencyKey) {
        CheckoutQuoteEntity quote = checkoutMapper.getQuote(quoteId, userId);
        if (quote == null) throw new CheckoutException("QUOTE_NOT_FOUND", "报价不存在或已失效，请重新报价");
        if (!"CREATED".equals(quote.getStatus())) throw new CheckoutException("QUOTE_ALREADY_SUBMITTED", "该报价已提交，请查询原提交结果");
        if (quote.getExpiresAtEpochMs() == null || quote.getExpiresAtEpochMs() <= Instant.now().toEpochMilli()) {
            throw new CheckoutException("QUOTE_EXPIRED", "报价已过期，请重新确认价格后提交");
        }
        CheckoutQuoteSnapshot oldSnapshot = quoteFactory.readSnapshot(quote.getSnapshotJson());
        if ("REPLACEMENT".equals(oldSnapshot.quoteType())) {
            CheckoutQuoteRequest request = quoteFactory.readRequest(quote.getRequestJson());
            return commitReplacement(userId, quote, idempotencyKey, request, oldSnapshot);
        }
        CheckoutPricingResult current;
        CartCleanupPolicy cleanupPolicy;
        if ("BUY_NOW".equals(oldSnapshot.quoteType())) {
            current = pricingService.priceBuyNow(userId, quoteFactory.readBuyNowRequest(quote.getRequestJson()),
                    quoteId, quote.getSubmitToken());
            cleanupPolicy = CartCleanupPolicy.NONE;
        } else if (oldSnapshot.quoteType() == null || "CART".equals(oldSnapshot.quoteType())) {
            current = pricingService.price(userId, quoteFactory.readRequest(quote.getRequestJson()),
                    quoteId, quote.getSubmitToken());
            cleanupPolicy = CartCleanupPolicy.DELETE_PURCHASED_ITEMS;
        } else {
            throw new CheckoutException("INVALID_QUOTE_TYPE", "报价来源无效，请重新报价");
        }
        if (!oldSnapshot.equals(current.snapshot())) {
            throw new CheckoutException("PRICE_CHANGED", "商品、价格或可售状态已变化，请确认最新报价后再提交");
        }

        if (checkoutMapper.markQuoteSubmitted(quoteId, userId) != 1) {
            throw new CheckoutException("QUOTE_ALREADY_SUBMITTED", "该报价已被提交，请查询原提交结果");
        }

        List<Long> orderIds = orderService.submit(userId, current.merger(), cleanupPolicy);
        if (orderIds == null || orderIds.isEmpty() || orderIds.size() != oldSnapshot.shops().size()) {
            throw new CheckoutException("CHECKOUT_INTERNAL_ERROR", "订单拆分结果异常，提交已回滚");
        }

        String groupId = UUID.randomUUID().toString();
        Instant expiresAt = Instant.now().plus(30, ChronoUnit.MINUTES);
        CheckoutTrade trade = new CheckoutTrade();
        trade.setUserId(userId);
        trade.setExpiresAtEpochMs(expiresAt.toEpochMilli());
        trade.setStatus("PENDING");
        checkoutMapper.insertTrade(trade);
        CheckoutPaymentGroupVO group = new CheckoutPaymentGroupVO();
        group.setPaymentGroupId(groupId);
        group.setTradeId(trade.getTradeId());
        group.setUserId(userId);
        group.setPayableFee(oldSnapshot.payableFee());
        group.setExpiresAtEpochMs(expiresAt.toEpochMilli());
        group.setStatus("OPEN");
        group.setOrderIds(orderIds);
        checkoutMapper.insertPaymentGroup(group);
        if (orderIds.size() != oldSnapshot.shops().size()) {
            throw new CheckoutException("CHECKOUT_INTERNAL_ERROR", "支付组金额分摊与拆单结果数量不一致");
        }
        List<CheckoutPaymentGroupOrder> allocations = new ArrayList<>();
        for (int i = 0; i < orderIds.size(); i++) {
            allocations.add(new CheckoutPaymentGroupOrder(orderIds.get(i), oldSnapshot.shops().get(i).payableFee()));
        }
        checkoutMapper.insertPaymentGroupOrders(groupId, allocations);
        settlementAllocationService.persist(userId, oldSnapshot, orderIds);
        String status = settleFreePayment(userId, group, orderIds);
        checkoutMapper.setTradeActiveGroup(trade.getTradeId(), groupId, status);

        List<CheckoutSubmitVO.ShopOrder> shopOrders = new ArrayList<>();
        for (int i = 0; i < orderIds.size(); i++) {
            CheckoutQuoteSnapshot.Shop shop = oldSnapshot.shops().get(i);
            shopOrders.add(new CheckoutSubmitVO.ShopOrder(String.valueOf(orderIds.get(i)), shop.shopId(), shop.payableFee()));
        }
        CheckoutSubmitVO result = new CheckoutSubmitVO(String.valueOf(trade.getTradeId()), groupId, shopOrders,
                oldSnapshot.payableFee(), expiresAt, status);
        try {
            String resultJson = objectMapper.writeValueAsString(result);
            if (checkoutMapper.completeSubmission(userId, idempotencyKey, resultJson) != 1) {
                throw new CheckoutException("CHECKOUT_INTERNAL_ERROR", "提交记录未能完成，结果可通过提交令牌查询");
            }
        } catch (CheckoutException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new CheckoutException("CHECKOUT_INTERNAL_ERROR", "提交结果保存失败，请通过提交令牌查询");
        }
        return result;
    }

    private CheckoutSubmitVO commitReplacement(Long userId, CheckoutQuoteEntity quote, String idempotencyKey,
                                               CheckoutQuoteRequest request, CheckoutQuoteSnapshot snapshot) {
        // Different replacement quotes must serialize on the same source group. Locking reads
        // also observe the latest active links after waiting under MySQL REPEATABLE READ.
        CheckoutPaymentGroupVO oldGroup = checkoutMapper.lockPaymentGroup(snapshot.sourcePaymentGroupId());
        if (oldGroup == null || !userId.equals(oldGroup.getUserId())
                || !("FROZEN".equals(oldGroup.getStatus()) || "REPLACED".equals(oldGroup.getStatus()))) {
            throw new CheckoutException("PAYMENT_GROUP_CLOSED", "原支付组状态已变化，请重新报价");
        }
        if (snapshot.replacementPaymentDeadlineEpochMs() == null
                || snapshot.replacementPaymentDeadlineEpochMs() <= Instant.now().toEpochMilli()) {
            throw new CheckoutException("QUOTE_EXPIRED", "原支付截止时间已过，不能重建支付组");
        }
        Long addressId = CheckoutPricingService.parseAddressId(request.getAddressId());
        ServerResponseEntity<UserAddrVO> address = userAddrFeignClient.getUserAddrByAddrId(addressId);
        if (address == null || !address.isSuccess() || address.getData() == null) {
            throw new CheckoutException("ADDRESS_REQUIRED", "收货地址不存在或无权使用，请重新报价");
        }
        List<Long> sourceOrderIds;
        try { sourceOrderIds = snapshot.sourceOrderIds().stream().map(Long::parseLong).toList(); }
        catch (RuntimeException ex) { throw new CheckoutException("CHECKOUT_INTERNAL_ERROR", "替换报价关联的订单信息异常"); }
        List<Long> activeIds = checkoutMapper.lockPaymentGroupOrderIds(oldGroup.getPaymentGroupId());
        if (!sourceOrderIds.equals(activeIds)) throw new CheckoutException("PRICE_CHANGED", "剩余子订单已变化，请重新报价");

        long currentAmount = 0;
        List<CheckoutPaymentGroupOrder> allocations = new ArrayList<>();
        for (Long orderId : sourceOrderIds) {
            Order order = orderService.getOrderByOrderIdAndUserId(orderId, userId);
            if (order.getStatus() == null || order.getStatus() != 1 || Objects.equals(order.getIsPayed(), 1)) {
                throw new CheckoutException("ORDER_NOT_PAYABLE", "剩余子订单已变化，不能重建支付组");
            }
            currentAmount = Math.addExact(currentAmount, order.getTotal());
            allocations.add(new CheckoutPaymentGroupOrder(orderId, order.getTotal()));
        }
        if (currentAmount != snapshot.payableFee()) throw new CheckoutException("PRICE_CHANGED", "剩余订单金额已变化，请重新报价");

        // Claim the frozen group before changing any order rows. A competing cancel/replacement
        // then loses the status CAS and rolls back without changing the shared child orders.
        if ("FROZEN".equals(oldGroup.getStatus())
                && checkoutMapper.transitionPaymentGroup(oldGroup.getPaymentGroupId(), userId, "FROZEN", "REPLACED", null) != 1) {
            throw new CheckoutException("PAYMENT_GROUP_CLOSED", "原支付组已被其他操作更新，请刷新后重试");
        }

        OrderAddr orderAddr = BeanUtil.map(address.getData(), OrderAddr.class);
        orderAddr.setOrderAddrId(null);
        orderAddr.setUserId(userId);
        orderAddrService.save(orderAddr);
        for (Long orderId : sourceOrderIds) {
            Order order = new Order();
            order.setOrderId(orderId);
            order.setOrderAddrId(orderAddr.getOrderAddrId());
            orderService.update(order);
        }

        String groupId = UUID.randomUUID().toString();
        CheckoutPaymentGroupVO group = new CheckoutPaymentGroupVO();
        group.setPaymentGroupId(groupId);
        group.setTradeId(oldGroup.getTradeId());
        group.setUserId(userId);
        group.setPayableFee(snapshot.payableFee());
        group.setExpiresAtEpochMs(snapshot.replacementPaymentDeadlineEpochMs());
        group.setStatus("OPEN");
        group.setOrderIds(sourceOrderIds);
        checkoutMapper.insertPaymentGroup(group);
        checkoutMapper.deactivatePaymentGroupOrders(oldGroup.getPaymentGroupId(), sourceOrderIds);
        checkoutMapper.insertPaymentGroupOrders(groupId, allocations);
        String status = settleFreePayment(userId, group, sourceOrderIds);
        checkoutMapper.setTradeActiveGroup(oldGroup.getTradeId(), groupId, status);
        if (checkoutMapper.markQuoteSubmitted(quote.getQuoteId(), userId) != 1) {
            throw new CheckoutException("QUOTE_ALREADY_SUBMITTED", "该替换报价已提交，请查询原结果");
        }

        List<CheckoutSubmitVO.ShopOrder> shopOrders = new ArrayList<>();
        if (snapshot.shops().size() != sourceOrderIds.size()) throw new CheckoutException("CHECKOUT_INTERNAL_ERROR", "替换报价拆单信息异常");
        for (int i = 0; i < sourceOrderIds.size(); i++) {
            CheckoutQuoteSnapshot.Shop shop = snapshot.shops().get(i);
            shopOrders.add(new CheckoutSubmitVO.ShopOrder(String.valueOf(sourceOrderIds.get(i)), shop.shopId(), shop.payableFee()));
        }
        CheckoutSubmitVO result = new CheckoutSubmitVO(String.valueOf(oldGroup.getTradeId()), groupId, shopOrders,
                snapshot.payableFee(), Instant.ofEpochMilli(snapshot.replacementPaymentDeadlineEpochMs()), status);
        try {
            String resultJson = objectMapper.writeValueAsString(result);
            if (checkoutMapper.completeSubmission(userId, idempotencyKey, resultJson) != 1) {
                throw new CheckoutException("CHECKOUT_INTERNAL_ERROR", "替换支付组提交结果未能保存");
            }
        } catch (CheckoutException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new CheckoutException("CHECKOUT_INTERNAL_ERROR", "替换支付组提交结果未能保存");
        }
        return result;
    }

    private String settleFreePayment(Long userId, CheckoutPaymentGroupVO group, List<Long> orderIds) {
        if (!Long.valueOf(0).equals(group.getPayableFee())) return "PENDING";

        ServerResponseEntity<StockConsumptionResult> stock = skuStockLockFeignClient.consume(orderIds);
        if (stock == null || !stock.isSuccess() || stock.getData() == null || stock.getData().getOrders() == null) {
            throw new CheckoutException("STOCK_STATE_CONFLICT", "零元订单库存未能完成结算，提交已回滚");
        }
        Set<String> consumedIds = stock.getData().getOrders().stream()
                .filter(result -> result != null && ("CONSUMED".equals(result.getStatus())
                        || "ALREADY_CONSUMED".equals(result.getStatus())))
                .map(StockConsumptionResult.OrderResult::getOrderId)
                .collect(Collectors.toSet());
        if (!consumedIds.equals(orderIds.stream().map(String::valueOf).collect(Collectors.toSet()))) {
            throw new CheckoutException("STOCK_STATE_CONFLICT", "零元订单包含已关闭或未预占的库存，提交已回滚");
        }

        // The zero-settlement marker fits the existing CHAR(36) field and identifies this
        // internal settlement without creating an external payment attempt or cash receipt.
        String settlementId = "zero" + group.getPaymentGroupId().replace("-", "");
        if (checkoutMapper.transitionPaymentGroup(group.getPaymentGroupId(), userId, "OPEN", "PAID", settlementId) != 1) {
            throw new CheckoutException("PAYMENT_RESULT_CONFLICT", "零元支付组状态已变化，提交已回滚");
        }
        orderService.completeZeroAmountOrders(orderIds);
        return "SUCCEEDED";
    }
}
