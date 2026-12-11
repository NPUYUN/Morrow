package com.mall4j.cloud.order.service.checkout;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.api.order.vo.CheckoutPaymentGroupVO;
import com.mall4j.cloud.api.product.feign.SkuStockLockFeignClient;
import com.mall4j.cloud.api.product.feign.StockConsumptionResult;
import com.mall4j.cloud.api.user.feign.UserAddrFeignClient;
import com.mall4j.cloud.api.user.feign.PointsFeignClient;
import com.mall4j.cloud.api.user.dto.PointsReservationRequest;
import com.mall4j.cloud.api.multishop.dto.MarketingCouponReservationRequest;
import com.mall4j.cloud.api.multishop.feign.CouponFeignClient;
import com.mall4j.cloud.order.service.MarketingSettlementService;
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
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class CheckoutCommitService {
    @Autowired private com.mall4j.cloud.order.service.CommercialSettlementService commercialSettlement;
    @Autowired private org.springframework.jdbc.core.JdbcTemplate commercialJdbc;
    @Autowired private CheckoutMapper checkoutMapper;
    @Autowired private CheckoutQuoteFactory quoteFactory;
    @Autowired private CheckoutPricingService pricingService;
    @Autowired private OrderService orderService;
    @Autowired private CheckoutSettlementAllocationService settlementAllocationService;
    @Autowired private OrderAddrService orderAddrService;
    @Autowired private UserAddrFeignClient userAddrFeignClient;
    @Autowired private PointsFeignClient pointsFeignClient;
    @Autowired private CouponFeignClient couponFeignClient;
    @Autowired private MarketingSettlementService marketingSettlementService;
    @Autowired private SkuStockLockFeignClient skuStockLockFeignClient;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private FreightPricingService freightPricing;
    @Autowired private ReplacementRecoveryJournal recovery;
    @Autowired private com.mall4j.cloud.api.order.feign.CheckoutPaymentFeignClient recoveryPayments;
    @Value("${morrow.marketing.transactions-enabled:false}") private boolean marketingTransactionsEnabled;

    @GlobalTransactional(name = "morrow-checkout-submit", rollbackFor = Exception.class)
    @Transactional(rollbackFor = Exception.class)
    public CheckoutSubmitVO commit(Long userId, String quoteId, String idempotencyKey) {
        CheckoutQuoteEntity quote = checkoutMapper.lockQuote(quoteId, userId);
        if (quote == null) throw new CheckoutException("QUOTE_NOT_FOUND", "报价不存在或已失效，请重新报价");
        if (!"CREATED".equals(quote.getStatus())) throw new CheckoutException("QUOTE_ALREADY_SUBMITTED", "该报价已提交，请查询原提交结果");
        if (!recovery.prepared(quoteId) && (quote.getExpiresAtEpochMs() == null || quote.getExpiresAtEpochMs() <= Instant.now().toEpochMilli())) {
            throw new CheckoutException("QUOTE_EXPIRED", "报价已过期，请重新确认价格后提交");
        }
        CheckoutQuoteSnapshot oldSnapshot = quoteFactory.readSnapshot(quote.getSnapshotJson());
        if (!marketingTransactionsEnabled && !recovery.prepared(quoteId) && (oldSnapshot.discountFee() != 0 || oldSnapshot.pointsFee() != 0)) {
            throw new CheckoutException("COUPON_UNAVAILABLE", "营销交易暂未开放，请重新确认不含券和积分的报价");
        }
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
        if (!oldSnapshot.samePricing(current.snapshot())) {
            throw new CheckoutException("PRICE_CHANGED", "商品、价格或可售状态已变化，请确认最新报价后再提交");
        }

        if (checkoutMapper.markQuoteSubmitted(quoteId, userId) != 1) {
            throw new CheckoutException("QUOTE_ALREADY_SUBMITTED", "该报价已被提交，请查询原提交结果");
        }

        List<Long> orderIds = orderService.submit(userId, current.merger(), cleanupPolicy);
        if (orderIds == null || orderIds.isEmpty() || orderIds.size() != oldSnapshot.shops().size()) {
            throw new CheckoutException("CHECKOUT_INTERNAL_ERROR", "订单拆分结果异常，提交已回滚");
        }

        String groupId = stablePaymentGroupId(quoteId);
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
        reserveCoupons(userId,groupId,oldSnapshot);
        List<com.mall4j.cloud.api.user.dto.PointsReservationLineDTO> pointLines=settlementAllocationService.persist(userId, oldSnapshot, orderIds);
        reservePoints(userId,quoteId,groupId,oldSnapshot,pointLines);
        commercialSettlement.reserve(userId,groupId,null,oldSnapshot,orderIds);
        String status = settleFreePayment(userId, group, orderIds);
        checkoutMapper.setTradeActiveGroup(trade.getTradeId(), groupId, status);
        if (marketingTransactionsEnabled && "SUCCEEDED".equals(status)) marketingSettlementService.confirmPaid(orderIds);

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

    private void reserveCoupons(Long userId,String paymentGroupId,CheckoutQuoteSnapshot snapshot){reserveCoupons(userId,paymentGroupId,snapshot,null);}
    private void reserveCoupons(Long userId,String paymentGroupId,CheckoutQuoteSnapshot snapshot,String replacementSource) {
        Map<String,Long> byCoupon=new java.util.LinkedHashMap<>();
        Map<String,Long> byShop=new java.util.LinkedHashMap<>();
        Map<String,String> shopCouponIds=new java.util.LinkedHashMap<>();
        String platformCouponId=null;
        boolean selected=false;
        for(CheckoutQuoteSnapshot.Shop shop:snapshot.shops()) {
            byShop.put(shop.shopId(),shop.discountFee());
            for(CheckoutQuoteSnapshot.Item item:shop.items()) {
                if(item.shopCouponInstanceId()!=null&&!item.shopCouponInstanceId().isBlank()) {
                    selected=true;
                    String previous=shopCouponIds.putIfAbsent(shop.shopId(),item.shopCouponInstanceId());
                    if(previous!=null&&!previous.equals(item.shopCouponInstanceId()))
                        throw new CheckoutException("CHECKOUT_INTERNAL_ERROR","报价快照为同一店铺选择了多张店铺券");
                    byCoupon.merge(item.shopCouponInstanceId(),item.shopCouponFee(),Math::addExact);
                }
                if(item.platformCouponInstanceId()!=null&&!item.platformCouponInstanceId().isBlank()) {
                    selected=true;
                    if(platformCouponId!=null&&!platformCouponId.equals(item.platformCouponInstanceId()))
                        throw new CheckoutException("CHECKOUT_INTERNAL_ERROR","报价快照为支付组选择了多张平台券");
                    platformCouponId=item.platformCouponInstanceId();
                    byCoupon.merge(item.platformCouponInstanceId(),item.platformCouponFee(),Math::addExact);
                }
            }
        }
        if(!selected&&replacementSource==null) return;
        List<com.mall4j.cloud.api.multishop.dto.MarketingCouponLine> couponLines = new ArrayList<>();
        for (CheckoutQuoteSnapshot.Shop shop : snapshot.shops()) {
            for (CheckoutQuoteSnapshot.Item item : shop.items()) {
                couponLines.add(new com.mall4j.cloud.api.multishop.dto.MarketingCouponLine(
                        Long.valueOf(shop.shopId()), Long.valueOf(item.spuId()), Long.valueOf(item.skuId()),
                        item.count(), item.itemTotalFee()));
            }
        }
        try {
            byte[] serialized=objectMapper.writeValueAsBytes(snapshot);
            String digest=java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(serialized));
            var input=new MarketingCouponReservationRequest(userId,"coupon-checkout-"+snapshot.quoteId(),paymentGroupId,null,platformCouponId,shopCouponIds,byShop,byCoupon,digest,List.copyOf(couponLines));
            var response=replacementSource==null?couponFeignClient.reserve(input):couponFeignClient.replacementReserve(new com.mall4j.cloud.api.multishop.dto.CouponReplacementReserveRequest(replacementSource,input));
            if(response==null)throw new CheckoutException("SERVICE_UNAVAILABLE","优惠券预占结果未知，请查询原提交意图");
            if(!response.isSuccess()) {
                String code=response.getCode();
                if("COUPON_UNAVAILABLE".equals(code)||"NOT_FOUND".equals(code))throw new CheckoutException(code,"优惠券当前不可用，订单提交已回滚");
                throw new CheckoutException("SERVICE_UNAVAILABLE","优惠券预占结果未知，请查询原提交意图");
            }
            if(response.getData()==null||!(selected?java.util.Set.of("RESERVED"):java.util.Set.of("NOT_REQUIRED","NOT_FOUND")).contains(String.valueOf(response.getData().get("status"))))
                throw new CheckoutException("SERVICE_UNAVAILABLE","优惠券预占结果未知，请查询原提交意图");
        } catch(CheckoutException ex) { throw ex; }
        catch(Exception ex) { throw new CheckoutException("SERVICE_UNAVAILABLE","优惠券预占结果未知，请查询原提交意图"); }
    }

    private void reservePoints(Long userId,String quoteId,String paymentGroupId,CheckoutQuoteSnapshot snapshot,
                               List<com.mall4j.cloud.api.user.dto.PointsReservationLineDTO> lines){reservePoints(userId,quoteId,paymentGroupId,snapshot,lines,null);}
    private void reservePoints(Long userId,String quoteId,String paymentGroupId,CheckoutQuoteSnapshot snapshot,List<com.mall4j.cloud.api.user.dto.PointsReservationLineDTO> lines,String replacementSource) {
        if(snapshot.pointsFee()<=0&&replacementSource==null) return;
        try {
            byte[] serialized=objectMapper.writeValueAsBytes(snapshot);
            String digest=java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(serialized));
            long postCouponGoods=Math.subtractExact(snapshot.goodsFee(),snapshot.discountFee());
            var input=new PointsReservationRequest(userId,"checkout-"+quoteId,paymentGroupId,snapshot.pointsFee(),postCouponGoods,digest,lines);
            var response=replacementSource==null?pointsFeignClient.reserve(input):pointsFeignClient.replacementReserve(new com.mall4j.cloud.api.user.dto.PointsReplacementReserveRequest(replacementSource,input));
            if(response==null)throw new CheckoutException("SERVICE_UNAVAILABLE","积分预占结果未知，请查询原提交意图");
            if(!response.isSuccess()) {
                String code=response.getCode();
                if("POINTS_INSUFFICIENT".equals(code)||"POINTS_LIMIT_EXCEEDED".equals(code))throw new CheckoutException(code,"积分预占被明确拒绝，订单提交已回滚");
                throw new CheckoutException("SERVICE_UNAVAILABLE","积分预占结果未知，请查询原提交意图");
            }
            if(response.getData()==null||!(snapshot.pointsFee()>0?"RESERVED":"NOT_REQUIRED").equals(response.getData().get("status")))throw new CheckoutException("SERVICE_UNAVAILABLE","积分预占结果未知，请查询原提交意图");
        } catch(CheckoutException ex) { throw ex; }
        catch(Exception ex) { throw new CheckoutException("SERVICE_UNAVAILABLE","积分预占结果未知，请查询原提交意图"); }
    }

    static String stablePaymentGroupId(String quoteId) {
        return UUID.nameUUIDFromBytes(("morrow-payment-group:"+quoteId).getBytes(StandardCharsets.UTF_8)).toString();
    }

    private CheckoutSubmitVO commitReplacement(Long userId, CheckoutQuoteEntity quote, String idempotencyKey,
                                               CheckoutQuoteRequest request, CheckoutQuoteSnapshot snapshot) {
        // Different replacement quotes must serialize on the same source group. Locking reads
        // also observe the latest active links after waiting under MySQL REPEATABLE READ.
        boolean prepared=recovery.prepared(quote.getQuoteId());
        CheckoutPaymentGroupVO oldGroup = checkoutMapper.lockPaymentGroup(snapshot.sourcePaymentGroupId());
        if(recovery.sourceBusyExcept(snapshot.sourcePaymentGroupId(),quote.getQuoteId()))throw new CheckoutException("REQUEST_IN_PROGRESS","同一原支付组已有重报价正在恢复");
        if (oldGroup == null || !userId.equals(oldGroup.getUserId())
                || !("FROZEN".equals(oldGroup.getStatus()) || "REPLACED".equals(oldGroup.getStatus()) || prepared&&"EXPIRED".equals(oldGroup.getStatus()))) {
            throw new CheckoutException("PAYMENT_GROUP_CLOSED", "原支付组状态已变化，请重新报价");
        }
        if(snapshot.replacementPaymentDeadlineEpochMs()==null)throw new CheckoutException("QUOTE_EXPIRED","原支付截止时间缺失");
        if(snapshot.replacementPaymentDeadlineEpochMs()<=Instant.now().toEpochMilli()) {
            if(prepared)return closeExpiredRecovery(userId,quote,idempotencyKey,snapshot,oldGroup);
            throw new CheckoutException("QUOTE_EXPIRED","原支付截止时间已过，不能重建支付组");
        }
        Long addressId = CheckoutPricingService.parseAddressId(request.getAddressId());
        ServerResponseEntity<UserAddrVO> address;
        if(prepared){try{address=ServerResponseEntity.success(objectMapper.readValue(quote.getAddressSnapshotJson(),UserAddrVO.class));}catch(Exception ex){throw new CheckoutException("CHECKOUT_INTERNAL_ERROR","原收货快照无法恢复");}}
        else address=userAddrFeignClient.getUserAddrByAddrId(addressId);
        if (address == null || !address.isSuccess() || address.getData() == null) {
            throw new CheckoutException("ADDRESS_REQUIRED", "收货地址不存在或无权使用，请重新报价");
        }
        List<Long> sourceOrderIds;
        try { sourceOrderIds = snapshot.sourceOrderIds().stream().map(Long::parseLong).toList(); }
        catch (RuntimeException ex) { throw new CheckoutException("CHECKOUT_INTERNAL_ERROR", "替换报价关联的订单信息异常"); }
        List<Long> activeIds = checkoutMapper.lockPaymentGroupOrderIds(oldGroup.getPaymentGroupId());
        if (!sourceOrderIds.equals(activeIds)) throw new CheckoutException("PRICE_CHANGED", "剩余子订单已变化，请重新报价");

        if(snapshot.shops().size()!=sourceOrderIds.size()) throw new CheckoutException("CHECKOUT_INTERNAL_ERROR","替换报价拆单信息异常");
        List<CheckoutPaymentGroupOrder> allocations = new ArrayList<>();
        for (int i=0;i<sourceOrderIds.size();i++) {
            Long orderId=sourceOrderIds.get(i); var priced=snapshot.shops().get(i);
            Order order=orderService.getOrderByOrderIdAndUserId(orderId,userId);
            if(order.getStatus()==null || order.getStatus()!=1 || Objects.equals(order.getIsPayed(),1)) throw new CheckoutException("ORDER_NOT_PAYABLE","剩余子订单已变化");
            var previous=checkoutMapper.getOrderSettlementSnapshot(orderId,userId);
            if(previous==null || !Objects.equals(order.getTotal(),previous.getPayableFee()) || !Objects.equals(String.valueOf(order.getShopId()),priced.shopId())
                    || previous.getGoodsFee()==null || priced.freightBasis()==null)
                throw new CheckoutException("PRICE_CHANGED","订单结算依据已变化，请重新报价");
            var storedItems=commercialJdbc.queryForList("SELECT order_item_id,sku_id,`count`,price,spu_total_amount FROM order_item WHERE order_id=? AND user_id=? FOR UPDATE",orderId,userId);
            long originalGoods=storedItems.stream().mapToLong(row->((Number)row.get("spu_total_amount")).longValue()).reduce(0L,Math::addExact);
            if(previous.getGoodsFee()!=originalGoods || storedItems.size()!=priced.items().size())throw new CheckoutException("PRICE_CHANGED","原商品分摊依据已变化");
            for(var item:priced.items()){
                var matches=storedItems.stream().filter(row->row.get("sku_id").toString().equals(item.skuId())).toList();
                if(matches.size()!=1 || ((Number)matches.get(0).get("count")).intValue()!=item.count() || Math.multiplyExact(item.unitPriceFee(),(long)item.count())!=item.itemTotalFee())throw new CheckoutException("PRICE_CHANGED","剩余商品已变化");
                if(!prepared){var fact=pricingService.commercialPrice(userId,Long.valueOf(item.skuId()),item.count(),List.of(((Number)matches.get(0).get("order_item_id")).longValue()));
                    if(!fact.equals(item.commercialPrice()))throw new CheckoutException("PRICE_CHANGED","会员或活动价格已变化，请重新报价");}
            }
            if(!prepared){
            var current=freightPricing.require(order.getShopId(),address.getData().getProvinceId(),priced.goodsFee());
            var basis=new CheckoutQuoteSnapshot.FreightBasis(current.ruleVersion(),current.provinceId(),current.basisFee(),current.thresholdFee(),current.fee());
            if(!basis.equals(priced.freightBasis()) || priced.payableFee()!=Math.addExact(Math.subtractExact(Math.subtractExact(priced.goodsFee(),priced.discountFee()),priced.pointsFee()),current.fee()))
                throw new CheckoutException("PRICE_CHANGED","配送运费已变化，请重新报价");
            }
            allocations.add(new CheckoutPaymentGroupOrder(orderId,priced.payableFee()));
        }
        if(allocations.stream().mapToLong(CheckoutPaymentGroupOrder::getPayableFee).reduce(0L,Math::addExact)!=snapshot.payableFee())
            throw new CheckoutException("CHECKOUT_INTERNAL_ERROR","替换报价金额不一致");

        if(!prepared){
        var gross=snapshot.shops().stream().map(shop->new CheckoutQuoteSnapshot.Shop(shop.shopId(),shop.shopName(),shop.items(),shop.goodsFee(),0,0,shop.freightFee(),Math.addExact(shop.goodsFee(),shop.freightFee()),0,0,shop.freightBasis())).toList();
        var rechecked=pricingService.replacementTerms(userId,snapshot.sourcePaymentGroupId(),request,gross);
        if(!rechecked.shops().equals(snapshot.shops())||rechecked.discountFee()!=snapshot.discountFee()||rechecked.pointsFee()!=snapshot.pointsFee()||rechecked.payableFee()!=snapshot.payableFee())throw new CheckoutException("PRICE_CHANGED","权益或金额已变化，请重新报价");

            String journalXid=io.seata.core.context.RootContext.unbind();
            try{recovery.prepare(quote.getQuoteId());}finally{if(journalXid!=null)io.seata.core.context.RootContext.bind(journalXid);}
        }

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
        for (int i=0;i<sourceOrderIds.size();i++) {
            Long orderId=sourceOrderIds.get(i); var priced=snapshot.shops().get(i);
            Order existing=orderService.getOrderByOrderIdAndUserId(orderId,userId);
            if(checkoutMapper.updateUnpaidOrderTotal(orderId,userId,existing.getTotal(),priced.payableFee())!=1)throw new CheckoutException("PRICE_CHANGED","订单金额已变化，请重新报价");
            for(var item:priced.items())if(commercialJdbc.update("UPDATE order_item SET price=?,spu_total_amount=? WHERE order_id=? AND user_id=? AND sku_id=? AND `count`=?",item.unitPriceFee(),item.itemTotalFee(),orderId,userId,Long.valueOf(item.skuId()),item.count())!=1)throw new CheckoutException("PRICE_CHANGED","剩余商品已变化");
            Order order = new Order(); order.setOrderId(orderId); order.setOrderAddrId(orderAddr.getOrderAddrId()); orderService.update(order);
        }

        String groupId = stablePaymentGroupId(quote.getQuoteId());
        CheckoutPaymentGroupVO group = new CheckoutPaymentGroupVO();
        group.setPaymentGroupId(groupId);
        group.setTradeId(oldGroup.getTradeId());
        group.setUserId(userId);
        group.setPayableFee(snapshot.payableFee());
        group.setExpiresAtEpochMs(snapshot.replacementPaymentDeadlineEpochMs());
        group.setStatus("OPEN");
        group.setOrderIds(sourceOrderIds);
        checkoutMapper.insertPaymentGroup(group);
        var replacementLines=settlementAllocationService.persistReplacement(userId,snapshot,sourceOrderIds);
        commercialSettlement.reserve(userId,groupId,oldGroup.getPaymentGroupId(),snapshot,sourceOrderIds);
        if(marketingTransactionsEnabled||prepared||snapshot.discountFee()>0||snapshot.pointsFee()>0){
            reserveCoupons(userId,groupId,snapshot,oldGroup.getPaymentGroupId());
            reservePoints(userId,quote.getQuoteId(),groupId,snapshot,replacementLines,oldGroup.getPaymentGroupId());
        }
        checkoutMapper.deactivatePaymentGroupOrders(oldGroup.getPaymentGroupId(), sourceOrderIds);
        checkoutMapper.insertPaymentGroupOrders(groupId, allocations);
        String status = settleFreePayment(userId, group, sourceOrderIds);
        if("SUCCEEDED".equals(status))marketingSettlementService.confirmPaid(sourceOrderIds);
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

    private CheckoutSubmitVO closeExpiredRecovery(Long user,CheckoutQuoteEntity quote,String key,CheckoutQuoteSnapshot snapshot,CheckoutPaymentGroupVO oldGroup){
        String target=stablePaymentGroupId(quote.getQuoteId());
        for(String group:List.of(oldGroup.getPaymentGroupId(),target)){
            var verified=group.equals(target)?recoveryPayments.fenceOrphan(group,user):recoveryPayments.freezeGroup(group,user);
            if(verified==null||!verified.isSuccess()||verified.getData()==null||!"UNPAID".equals(verified.getData().getResult()))throw new CheckoutException("PAYMENT_RESULT_UNKNOWN","支付组未能证实未付，权益恢复继续等待");
        }
        var active=checkoutMapper.lockPaymentGroupOrderIds(oldGroup.getPaymentGroupId());
        var shopOrders=new ArrayList<CheckoutSubmitVO.ShopOrder>();long total=0;
        var toCancel=new ArrayList<Long>();
        for(Long orderId:active){var order=orderService.getOrderByOrderIdAndUserId(orderId,user);if(!Set.of(1,6).contains(order.getStatus())||Integer.valueOf(1).equals(order.getIsPayed()))throw new CheckoutException("ORDER_NOT_PAYABLE","原子订单状态已变化");if(Integer.valueOf(1).equals(order.getStatus()))toCancel.add(orderId);shopOrders.add(new CheckoutSubmitVO.ShopOrder(orderId.toString(),order.getShopId().toString(),order.getTotal()));total=Math.addExact(total,order.getTotal());}
        for(String group:List.of(target,oldGroup.getPaymentGroupId())){
            var coupons=couponFeignClient.releaseUnpaid(new com.mall4j.cloud.api.multishop.dto.MarketingCouponSettlementRequest(user,group,"recover-expired-"+quote.getQuoteId()));
            var points=pointsFeignClient.releaseUnpaid(new com.mall4j.cloud.api.user.dto.PointsSettlementRequest(user,group,"recover-expired-"+quote.getQuoteId()));
            if(coupons==null||!coupons.isSuccess()||points==null||!points.isSuccess())throw new CheckoutException("SERVICE_UNAVAILABLE","权益到期释放未能确认");
        }
        if(!toCancel.isEmpty())orderService.cancelOrderAndGetCancelOrderIds(toCancel);
        if(!active.isEmpty())checkoutMapper.deactivatePaymentGroupOrders(oldGroup.getPaymentGroupId(),active);
        if(!"EXPIRED".equals(oldGroup.getStatus())&&checkoutMapper.transitionPaymentGroup(oldGroup.getPaymentGroupId(),user,oldGroup.getStatus(),"EXPIRED",null)!=1)throw new CheckoutException("PAYMENT_GROUP_CLOSED","原支付组状态已变化");
        checkoutMapper.setTradeActiveGroup(oldGroup.getTradeId(),oldGroup.getPaymentGroupId(),"CLOSED");
        var result=new CheckoutSubmitVO(oldGroup.getTradeId().toString(),oldGroup.getPaymentGroupId(),shopOrders,total,Instant.ofEpochMilli(snapshot.replacementPaymentDeadlineEpochMs()),"CLOSED");
        try{if(checkoutMapper.markQuoteSubmitted(quote.getQuoteId(),user)!=1||checkoutMapper.completeSubmission(user,key,objectMapper.writeValueAsString(result))!=1)throw new CheckoutException("CHECKOUT_INTERNAL_ERROR","恢复结果无法保存");}catch(com.fasterxml.jackson.core.JsonProcessingException ex){throw new CheckoutException("CHECKOUT_INTERNAL_ERROR","恢复结果无法保存");}
        // The nested cancellation participant clears Seata's thread hooks on
        // return. Register only after the owning recovery has completed its writes.
        if(!toCancel.isEmpty())orderService.notifyStockReleaseAfterCommit(toCancel);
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
