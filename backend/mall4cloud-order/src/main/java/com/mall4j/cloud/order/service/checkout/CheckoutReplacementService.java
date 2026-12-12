package com.mall4j.cloud.order.service.checkout;

import com.mall4j.cloud.api.order.feign.CheckoutPaymentFeignClient;
import com.mall4j.cloud.api.order.vo.CheckoutPaymentGroupVO;
import com.mall4j.cloud.api.order.vo.PaymentGroupFreezeVO;
import com.mall4j.cloud.api.user.feign.UserAddrFeignClient;
import com.mall4j.cloud.api.user.feign.PointsFeignClient;
import com.mall4j.cloud.api.user.dto.PointsSettlementRequest;
import com.mall4j.cloud.api.multishop.dto.MarketingCouponSettlementRequest;
import com.mall4j.cloud.api.multishop.feign.CouponFeignClient;
import com.mall4j.cloud.common.order.vo.UserAddrVO;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.order.dto.app.CheckoutQuoteRequest;
import com.mall4j.cloud.order.dto.app.CheckoutQuoteSnapshot;
import com.mall4j.cloud.order.dto.app.CheckoutReplacementQuoteRequest;
import com.mall4j.cloud.order.mapper.CheckoutMapper;
import com.mall4j.cloud.order.model.Order;
import com.mall4j.cloud.order.model.OrderItem;
import com.mall4j.cloud.order.service.OrderItemService;
import com.mall4j.cloud.order.service.OrderService;
import com.mall4j.cloud.order.service.checkout.CheckoutException;
import com.mall4j.cloud.order.vo.app.CheckoutQuoteVO;
import com.mall4j.cloud.order.vo.app.CheckoutCancellationVO;
import com.mall4j.cloud.api.order.constant.OrderStatus;
import io.seata.spring.annotation.GlobalTransactional;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.*;

@Service
public class CheckoutReplacementService {
    @Autowired private CheckoutMapper checkoutMapper;
    @Autowired private CheckoutPaymentFeignClient paymentFeignClient;
    @Autowired private UserAddrFeignClient userAddrFeignClient;
    @Autowired private PointsFeignClient pointsFeignClient;
    @Autowired private CouponFeignClient couponFeignClient;
    @Value("${morrow.marketing.transactions-enabled:false}") private boolean marketingTransactionsEnabled;
    @Autowired private OrderService orderService;
    @Autowired private OrderItemService orderItemService;
    @Autowired private CheckoutQuoteFactory quoteFactory;
    @Autowired private FreightPricingService freightPricing;
    @Autowired private CheckoutPricingService pricing;
    @Autowired private ReplacementRecoveryJournal recovery;
    @Autowired private org.springframework.jdbc.core.JdbcTemplate jdbc;
    private boolean hasRights(CheckoutPaymentGroupVO group){
        Long count=jdbc.queryForObject("SELECT COUNT(*) FROM checkout_payment_group_order g JOIN effective_order_item_marketing_allocation m ON m.order_id=g.order_id WHERE g.payment_group_id=? AND (m.points_fee>0 OR m.shop_coupon_fee>0 OR m.platform_coupon_fee>0)",Long.class,group.getPaymentGroupId());
        return count!=null&&count>0;
    }

    /** Freeze and verify the shared attempt before cancelling one child order. Remaining children
     * stay attached to the stable trade until a replacement quote is explicitly confirmed. */
    @GlobalTransactional(name = "morrow-checkout-cancel-child", rollbackFor = Exception.class)
    @Transactional(rollbackFor = Exception.class)
    public CheckoutCancellationVO cancelAndRecompose(Long userId, Long orderId) {
        return cancelAndRecompose(userId, orderId, null);
    }

    @GlobalTransactional(name = "morrow-checkout-cancel-child", rollbackFor = Exception.class)
    @Transactional(rollbackFor = Exception.class)
    public CheckoutCancellationVO cancelAndRecompose(Long userId, Long orderId, Long expectedVersion) {
        Order target = orderService.getOrderByOrderIdAndUserId(orderId, userId);
        if (expectedVersion != null && !expectedVersion.equals(target.getVersion())) {
            throw new CheckoutException("VERSION_CONFLICT", "订单版本已变化，请刷新后重试");
        }
        if (!Objects.equals(target.getStatus(), OrderStatus.UNPAY.value()) || Objects.equals(target.getIsPayed(), 1)) {
            throw new CheckoutException("ORDER_NOT_PAYABLE", "只有未支付订单可以取消");
        }
        CheckoutPaymentGroupVO group = checkoutMapper.getPaymentGroupByOrder(orderId, userId);
        if (group == null) {
            // Pre-BE-06 orders have no group. Preserve their legacy cancel route.
            if (expectedVersion == null) orderService.cancelOrderAndGetCancelOrderIds(List.of(orderId));
            else orderService.cancelOrderAtVersion(orderId, userId, expectedVersion);
            // Seata 2.0 clears thread hooks when a nested participant returns.
            // Register on this owning boundary, after that cleanup has finished.
            orderService.notifyStockReleaseAfterCommit(List.of(orderId));
            return new CheckoutCancellationVO(String.valueOf(orderId), null, "CANCELLED", null,
                    List.of(), false, null);
        }
        if(recovery.sourceBusy(group.getPaymentGroupId()))throw new CheckoutException("REQUEST_IN_PROGRESS","原重报价提交正在恢复，请查询原提交意图");
        verifyFrozenUnpaid(userId, group.getPaymentGroupId());
        group=checkoutMapper.lockPaymentGroup(group.getPaymentGroupId());
        if(group==null||!userId.equals(group.getUserId())||!Set.of("FROZEN","REPLACED").contains(group.getStatus()))throw new CheckoutException("PAYMENT_GROUP_CLOSED","原支付组状态已变化");
        if(recovery.sourceBusy(group.getPaymentGroupId()))throw new CheckoutException("REQUEST_IN_PROGRESS","原重报价提交正在恢复，请查询原提交意图");
        List<Long> activeIds = checkoutMapper.lockPaymentGroupOrderIds(group.getPaymentGroupId());
        if (activeIds == null || !activeIds.contains(orderId)) {
            throw new CheckoutException("PAYMENT_GROUP_CLOSED", "订单已不属于当前支付组，请刷新后重试");
        }
        boolean groupExpired = group.getExpiresAtEpochMs() == null
                || group.getExpiresAtEpochMs() <= Instant.now().toEpochMilli();
        List<Long> remainingIds = new ArrayList<>();
        for (Long activeId : activeIds) {
            Order child = orderService.getOrderByOrderIdAndUserId(activeId, userId);
            if (!Objects.equals(child.getStatus(), OrderStatus.UNPAY.value()) || Objects.equals(child.getIsPayed(), 1)) {
                throw new CheckoutException("ORDER_NOT_PAYABLE", "支付组内订单状态已变化，请刷新后重试");
            }
            if (!groupExpired && !activeId.equals(orderId)) {
                remainingIds.add(activeId);
            }
        }

        if(groupExpired||remainingIds.isEmpty()){releasePointsAfterConfirmedClose(userId,group);releaseCouponsAfterConfirmedClose(userId,group);}
        String nextStatus = groupExpired ? "EXPIRED" : "REPLACED";
        if (checkoutMapper.transitionPaymentGroup(group.getPaymentGroupId(), userId, group.getStatus(), nextStatus, null) != 1) {
            throw new CheckoutException("PAYMENT_GROUP_CLOSED", "旧支付组状态已变化，请刷新后重试");
        }

        // Claim the group before cancelling any child. Product-side lock status keeps the
        // unlock idempotent when the delayed expiry message races with this request.
        List<Long> cancelIds = groupExpired ? activeIds : List.of(orderId);
        if (expectedVersion == null) {
            orderService.cancelOrderAndGetCancelOrderIds(cancelIds);
        } else if (cancelIds.contains(orderId)) {
            orderService.cancelOrderAtVersion(orderId, userId, expectedVersion);
            List<Long> otherIds = cancelIds.stream().filter(id -> !id.equals(orderId)).toList();
            if (!otherIds.isEmpty()) orderService.cancelOrderAndGetCancelOrderIds(otherIds);
        }
        checkoutMapper.deactivatePaymentGroupOrders(group.getPaymentGroupId(), groupExpired ? activeIds : List.of(orderId));

        // Keep the standalone helper's global transaction for legacy callers, but
        // register again here after all nested global participants have returned.
        // Only this outer transaction's confirmed commit may publish the event.
        orderService.notifyStockReleaseAfterCommit(cancelIds);

        if (groupExpired) {
            return new CheckoutCancellationVO(String.valueOf(orderId), group.getPaymentGroupId(), "EXPIRED",
                    null, List.of(), false, null);
        }

        String replacementGroupId = null;
        return new CheckoutCancellationVO(String.valueOf(orderId), group.getPaymentGroupId(), "REPLACED",
                replacementGroupId, remainingIds.stream().map(String::valueOf).toList(), !remainingIds.isEmpty(), null);
    }

    private void releasePointsAfterConfirmedClose(Long userId,CheckoutPaymentGroupVO group) {
        if (!marketingTransactionsEnabled&&!hasRights(group)) return;
        String closeId="unpaid-close-"+group.getPaymentGroupId()+"-"+Objects.toString(group.getVersion(),"0");
        ServerResponseEntity<Map<String,Object>> response=pointsFeignClient.releaseUnpaid(new PointsSettlementRequest(userId,group.getPaymentGroupId(),closeId));
        if(response==null||!response.isSuccess()||response.getData()==null) {
            throw new CheckoutException("SERVICE_UNAVAILABLE","未付款关单后的积分释放未确认；请使用原取消意图恢复");
        }
    }

    private void releaseCouponsAfterConfirmedClose(Long userId,CheckoutPaymentGroupVO group) {
        if (!marketingTransactionsEnabled&&!hasRights(group)) return;
        String closeId="coupon-unpaid-close-"+group.getPaymentGroupId()+"-"+Objects.toString(group.getVersion(),"0");
        ServerResponseEntity<Map<String,Object>> response=couponFeignClient.releaseUnpaid(
                new MarketingCouponSettlementRequest(userId,group.getPaymentGroupId(),closeId));
        if(response==null||!response.isSuccess()||response.getData()==null) {
            throw new CheckoutException("SERVICE_UNAVAILABLE","未付款关单后的优惠券释放未确认；请使用原取消意图恢复");
        }
    }

    public CheckoutQuoteVO replacementQuote(Long userId, String paymentGroupId, CheckoutReplacementQuoteRequest request) {
        return replacementQuote(userId, paymentGroupId, request, false);
    }

    public CheckoutQuoteVO replacementQuote(Long userId, String paymentGroupId, CheckoutReplacementQuoteRequest request,
                                             boolean requireV1Contract) {
        if (paymentGroupId == null || !Objects.equals(paymentGroupId, request.getPaymentGroupId()) && requireV1Contract) {
            throw new CheckoutException("PAYMENT_GROUP_NOT_FOUND", "支付组不存在或请求路径与正文不一致");
        }
        if (requireV1Contract && (request.getVersion() == null || request.getOrderIds() == null || request.getOrderIds().isEmpty())) {
            throw new CheckoutException("VALIDATION_ERROR", "TRD-004 必须提供支付组版本和全部剩余订单 ID");
        }
        CheckoutPaymentGroupVO group = checkoutMapper.getPaymentGroup(paymentGroupId);
        if (group == null || !Objects.equals(group.getUserId(), userId)) {
            throw new CheckoutException("PAYMENT_GROUP_NOT_FOUND", "支付组不存在");
        }
        if (group.getExpiresAtEpochMs() == null || group.getExpiresAtEpochMs() <= Instant.now().toEpochMilli()) {
            throw new CheckoutException("QUOTE_EXPIRED", "原支付截止时间已过，剩余订单不能重组");
        }
        if (requireV1Contract && !Objects.equals(group.getVersion(), request.getVersion())) {
            throw new CheckoutException("VERSION_CONFLICT", "支付组版本已变化，请重新读取剩余订单");
        }
        if(recovery.sourceBusy(paymentGroupId))throw new CheckoutException("REQUEST_IN_PROGRESS","原重报价提交正在恢复，请查询原提交意图");
        verifyFrozenUnpaid(userId, paymentGroupId);

        Long addressId = CheckoutPricingService.parseAddressId(request.getAddressId());
        ServerResponseEntity<UserAddrVO> address = userAddrFeignClient.getUserAddrByAddrId(addressId);
        if (address == null || !address.isSuccess() || address.getData() == null) {
            throw new CheckoutException("ADDRESS_REQUIRED", "请选择本人有效的收货地址");
        }

        List<Long> orderIds = checkoutMapper.getPaymentGroupOrderIds(paymentGroupId);
        if (orderIds == null || orderIds.isEmpty()) throw new CheckoutException("PAYMENT_GROUP_CLOSED", "支付组没有可重组的待支付子订单");
        if (requireV1Contract) {
            List<Long> requested;
            try { requested = request.getOrderIds().stream().map(Long::parseLong).distinct().sorted().toList(); }
            catch (RuntimeException ex) { throw new CheckoutException("VALIDATION_ERROR", "orderIds 必须为正整数 ID"); }
            if (!requested.equals(orderIds.stream().distinct().sorted().toList())) {
                throw new CheckoutException("VERSION_CONFLICT", "orderIds 必须与当前交易全部剩余子订单一致");
            }
        }
        List<CheckoutQuoteSnapshot.Shop> shops = new ArrayList<>();
        long amount = 0, goodsTotal = 0, freightTotal = 0, discountTotal = 0, pointsTotal = 0;
        for (Long orderId : orderIds) {
            Order order = orderService.getOrderByOrderIdAndUserId(orderId, userId);
            if (order.getStatus() == null || order.getStatus() != 1 || Objects.equals(order.getIsPayed(), 1)) {
                throw new CheckoutException("ORDER_NOT_PAYABLE", "剩余子订单已变化，不能重建支付组");
            }
            List<CheckoutQuoteSnapshot.Item> items = new ArrayList<>();
            long originalGoods=0;
            for (OrderItem item : orderItemService.listOrderItemsByOrderId(orderId)) {
                originalGoods=Math.addExact(originalGoods,item.getSpuTotalAmount()==null?Math.multiplyExact(item.getPrice(),item.getCount().longValue()):item.getSpuTotalAmount());
                var commercial=pricing.commercialPrice(userId,item.getSkuId(),item.getCount(),List.of(item.getOrderItemId()));
                if(!commercial.shopId().equals(String.valueOf(order.getShopId())))throw new CheckoutException("PRICE_CHANGED","商品所属店铺已变化");
                long lineTotal = Math.multiplyExact(commercial.effectivePriceFee(),item.getCount().longValue());
                items.add(new CheckoutQuoteSnapshot.Item(null, String.valueOf(item.getSpuId()),
                        String.valueOf(item.getSkuId()), item.getSpuName(), item.getSkuName(), item.getPic(),
                        item.getCount(), commercial.effectivePriceFee(), lineTotal, null, commercial.priceSource(),commercial));
            }
            var settled=checkoutMapper.getOrderSettlementSnapshot(orderId,userId);
            long itemTotal=items.stream().mapToLong(CheckoutQuoteSnapshot.Item::itemTotalFee).reduce(0L,Math::addExact);
            if(settled==null || settled.getGoodsFee()==null || settled.getDiscountFee()==null || settled.getPointsFee()==null || settled.getPayableFee()==null
                    || settled.getGoodsFee()!=originalGoods || !Objects.equals(order.getTotal(),settled.getPayableFee()))
                throw new CheckoutException("SERVICE_UNAVAILABLE","原订单结算依据不完整，暂不能重报价");
            if (!marketingTransactionsEnabled && (settled.getDiscountFee()!=0 || settled.getPointsFee()!=0))
                throw new CheckoutException("COUPON_UNAVAILABLE","营销交易尚未开放");
            var delivery=freightPricing.require(order.getShopId(),address.getData().getProvinceId(),itemTotal);
            long shopAmount=Math.addExact(itemTotal,delivery.fee());
            var basis=new CheckoutQuoteSnapshot.FreightBasis(delivery.ruleVersion(),delivery.provinceId(),delivery.basisFee(),delivery.thresholdFee(),delivery.fee());
            amount = Math.addExact(amount, shopAmount); goodsTotal=Math.addExact(goodsTotal,itemTotal); freightTotal=Math.addExact(freightTotal,delivery.fee());
            shops.add(new CheckoutQuoteSnapshot.Shop(String.valueOf(order.getShopId()), order.getShopName(), items,
                    itemTotal, 0, 0, delivery.fee(), shopAmount,0,0,basis));
        }

        CheckoutQuoteRequest storedRequest = new CheckoutQuoteRequest();
        storedRequest.setAddressId(String.valueOf(addressId));
        storedRequest.setCartItemIds(List.of());
        storedRequest.setPlatformCouponId(request.getPlatformCouponId());
        storedRequest.setShopCouponIds(request.getShopCouponIds());
        storedRequest.setPoints(request.getPoints());
        storedRequest.setInvoice(request.getInvoice());
        storedRequest.setRemarksByShop(request.getRemarksByShop());
        var terms=pricing.replacementTerms(userId,paymentGroupId,storedRequest,shops);
        CheckoutQuoteSnapshot source = new CheckoutQuoteSnapshot(null, null, String.valueOf(addressId), List.of(), terms.shops(),
                terms.goodsFee(), terms.discountFee(), terms.pointsFee(), terms.freightFee(), terms.payableFee(), terms.availableCoupons(), terms.availablePoints(), terms.remarksByShop(), terms.invoice(), "REPLACEMENT", paymentGroupId,
                orderIds.stream().map(String::valueOf).toList(), group.getExpiresAtEpochMs());
        Instant expiresAt = Instant.ofEpochMilli(Math.min(Instant.now().plusSeconds(300).toEpochMilli(), group.getExpiresAtEpochMs()));
        return quoteFactory.createReplacement(userId, storedRequest, source, expiresAt, address.getData());
    }

    public PaymentGroupFreezeVO verifyFrozenUnpaid(Long userId, String paymentGroupId) {
        ServerResponseEntity<PaymentGroupFreezeVO> response = paymentFeignClient.freezeGroup(paymentGroupId, userId);
        if (response == null || !response.isSuccess() || response.getData() == null) {
            throw new CheckoutException("PAYMENT_RESULT_UNKNOWN", "旧支付组无法完成关单核验，请稍后查询");
        }
        String result = response.getData().getResult();
        if ("PAID".equals(result)) throw new CheckoutException("ORDER_PAYED", "支付渠道已确认款项到账，请刷新订单");
        if (!"UNPAID".equals(result)) throw new CheckoutException("PAYMENT_RESULT_UNKNOWN", "旧支付尝试结果未知，暂不能取消或重组");
        return response.getData();
    }

    public PaymentGroupFreezeVO resumeReplacement(Long userId, String paymentGroupId) {
        CheckoutPaymentGroupVO group = checkoutMapper.getPaymentGroup(paymentGroupId);
        if (group == null || !Objects.equals(group.getUserId(), userId)) {
            throw new CheckoutException("PAYMENT_GROUP_NOT_FOUND", "支付组不存在");
        }
        if (group.getExpiresAtEpochMs() == null || group.getExpiresAtEpochMs() <= Instant.now().toEpochMilli()) {
            throw new CheckoutException("QUOTE_EXPIRED", "原支付截止时间已过，不能恢复支付组");
        }
        if(!"FROZEN".equals(group.getStatus()))throw new CheckoutException("PAYMENT_GROUP_CLOSED","已取消子订单的支付组必须重新报价");
        ServerResponseEntity<PaymentGroupFreezeVO> response = paymentFeignClient.resumeGroup(paymentGroupId, userId);
        if (response == null || !response.isSuccess() || response.getData() == null) {
            throw new CheckoutException("PAYMENT_RESULT_UNKNOWN", "无法确认旧支付尝试，支付组保持冻结");
        }
        String result = response.getData().getResult();
        if ("PAID".equals(result)) throw new CheckoutException("ORDER_PAYED", "支付渠道已确认款项到账，请刷新订单");
        if ("UNKNOWN".equals(result)) throw new CheckoutException("PAYMENT_RESULT_UNKNOWN", "旧支付尝试结果未知，支付组保持冻结");
        if (!"UNPAID".equals(result)) throw new CheckoutException("PAYMENT_GROUP_CLOSED", "支付组已过期或状态已变化");
        return response.getData();
    }
}
