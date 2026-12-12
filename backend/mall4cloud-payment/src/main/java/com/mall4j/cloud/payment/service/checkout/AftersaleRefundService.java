package com.mall4j.cloud.payment.service.checkout;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.api.auth.constant.SysTypeEnum;
import com.mall4j.cloud.api.leaf.feign.SegmentFeignClient;
import com.mall4j.cloud.api.order.dto.AftersaleRefundAuthorizationQueryDTO;
import com.mall4j.cloud.api.order.feign.OrderFeignClient;
import com.mall4j.cloud.api.order.feign.OrderRefundFeignClient;
import com.mall4j.cloud.api.order.vo.AftersaleRefundAuthorizationVO;
import com.mall4j.cloud.api.order.vo.AftersaleRefundVO;
import com.mall4j.cloud.api.order.vo.MarketingRefundResultVO;
import com.mall4j.cloud.api.order.vo.CheckoutPaymentGroupVO;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.payment.dto.NormalizedRefundEvent;
import com.mall4j.cloud.payment.mapper.AftersaleRefundMapper;
import com.mall4j.cloud.payment.mapper.CheckoutPaymentAttemptMapper;
import com.mall4j.cloud.payment.model.AftersaleRefund;
import com.mall4j.cloud.payment.model.CheckoutPaymentAttempt;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.scheduling.annotation.Scheduled;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import java.time.ZoneOffset;

/** Ordinary approved aftersale refunds. Exceptional late-payment refunds remain on their legacy ledger. */
@Service
public class AftersaleRefundService {
    private static final Logger log = LoggerFactory.getLogger(AftersaleRefundService.class);
    private static final Pattern REFUND_ID = Pattern.compile("[1-9][0-9]{0,18}");
    private static final Pattern BUSINESS_KEY = Pattern.compile("aftersale:([1-9][0-9]{0,18})");
    private static final Set<String> PROVIDER_STATES = Set.of("PENDING", "PROCESSING", "SUCCEEDED", "FAILED", "UNKNOWN");
    private static final Set<String> CHANNELS = Set.of("ALIPAY", "WECHAT", "PAYPAL", "BALANCE");
    private static final long MAX_FEE = 1_000_000_000_000L;

    @Autowired private AftersaleRefundLedger ledger;
    @Autowired private AftersaleRefundMapper refundMapper;
    @Autowired private CheckoutPaymentAttemptMapper attemptMapper;
    @Autowired private OrderFeignClient orderFeignClient;
    @Autowired private OrderRefundFeignClient orderRefundFeignClient;
    @Autowired private SegmentFeignClient segmentFeignClient;
    @Autowired private PaymentAdapter paymentAdapter;
    @Autowired private ObjectMapper objectMapper;

    /** Recovery is independent of browser polling and always queries the persisted original refund. */
    @Scheduled(fixedDelayString = "${morrow.payment.refund-recovery-poll-ms:5000}")
    public void recoverUnresolved() {
        for (AftersaleRefund candidate : refundMapper.listUnresolvedRefunds(100)) {
            try {
                AftersaleRefund current = ledger.get(candidate.getRefundId());
                if (current != null) queryIfUnresolved(current);
            } catch (RuntimeException ex) {
                log.warn("售后退款原单查询暂未确认，保留台账继续恢复；refundId={}", candidate.getRefundId());
            }
        }
    }

    /** Creates one stable aftersale:{id} intention, then only recovers the same provider refund on replay. */
    public AftersaleRefundVO createOrRecover(String businessKey, String requestedAuthorizationId) {
        MatcherKey key = validateBusinessKey(businessKey);
        if (!validOpaqueId(requestedAuthorizationId, 80)) throw invalid("authorizationId");
        AftersaleRefund existing = ledger.getByBusinessKey(businessKey);
        if (existing != null) {
            if (!Objects.equals(existing.getAuthorizationId(), requestedAuthorizationId)) {
                throw new CheckoutPaymentException("IDEMPOTENCY_CONFLICT", "售后业务键已绑定到另一退款授权");
            }
            return toView(queryIfUnresolved(existing));
        }
        ensureAdapterAvailable();
        AftersaleRefundAuthorizationVO authorization = queryAuthorization(businessKey, requestedAuthorizationId);
        long aftersaleId = key.aftersaleId();
        validateAuthorization(authorization, businessKey, requestedAuthorizationId, aftersaleId);

        CheckoutPaymentAttempt attempt = attemptMapper.getByIdInternal(authorization.paymentAttemptId());
        verifyPaidAllocation(authorization, attempt);
        if (!CHANNELS.contains(attempt.getChannel())) throw unavailable("原支付渠道不支持退款");
        if (!paymentAdapter.supports(attempt.getChannel(), attempt.getMode())) {
            throw new CheckoutPaymentException("PAYMENT_CHANNEL_UNAVAILABLE", "原支付渠道没有与支付模式匹配的退款适配器");
        }

        AftersaleRefund candidate = snapshot(authorization, attempt, authorizationDigest(authorization), nextRefundId());
        AftersaleRefundLedger.Reservation reservation = ledger.reserve(candidate);
        AftersaleRefund refund = reservation.refund();
        if (reservation.created()) {
            PaymentProviderResult provider;
            try {
                provider = paymentAdapter.refund(attempt, refund.getRefundId(), refund.getAmountFee(), refund.getCurrency());
            } catch (RuntimeException ex) {
                provider = unknown("退款请求结果未确认，请查询原退款单");
            }
            refund = applyProviderResult(refund, provider);
        } else {
            // Lost response/replay: querying is safe; this branch never sends a second refund request.
            refund = queryOriginal(refund);
        }
        return toView(refund);
    }

    /** Consumer AFTER-009; cross-user lookup intentionally returns the same not-found response. */
    public AftersaleRefundVO getMine(UserInfoInTokenBO identity, String rawRefundId) {
        String refundId = validRefundId(rawRefundId);
        if (identity == null || !Objects.equals(identity.getSysType(), SysTypeEnum.ORDINARY.value())
                || !positive(identity.getUserId())) {
            throw new CheckoutPaymentException("FORBIDDEN", "仅消费者可查询本人退款");
        }
        Long userId = identity.getUserId();
        AftersaleRefund refund = ledger.get(refundId);
        if (refund == null || userId == null || !Objects.equals(userId, refund.getUserId())) throw notFound();
        return toView(queryIfUnresolved(refund));
    }

    /** Merchant query never dispatches a refund; foreign and missing IDs are indistinguishable. */
    public AftersaleRefundVO getMerchant(UserInfoInTokenBO identity, String rawRefundId) {
        String refundId = validRefundId(rawRefundId);
        if (identity == null || !positive(identity.getUserId())
                || !Objects.equals(identity.getSysType(), SysTypeEnum.MULTISHOP.value())
                || !positive(identity.getTenantId())) {
            throw new CheckoutPaymentException("FORBIDDEN", "仅所属店铺商家可查询该退款");
        }
        AftersaleRefund refund = ledger.get(refundId);
        if (refund == null || !Objects.equals(identity.getTenantId(), refund.getShopId())) throw notFound();
        return toView(queryIfUnresolved(refund));
    }

    /** Internal order-side recovery lookup by stable aftersale business key. */
    public AftersaleRefundVO getByBusinessKey(String businessKey) {
        validateBusinessKey(businessKey);
        AftersaleRefund refund = ledger.getByBusinessKey(businessKey);
        if (refund == null) throw notFound();
        return toView(queryIfUnresolved(refund));
    }

    /** Internal order-side query by the public refund identifier. */
    public AftersaleRefundVO getInternal(String rawRefundId) {
        AftersaleRefund refund = ledger.get(validRefundId(rawRefundId));
        if (refund == null) throw notFound();
        return toView(queryIfUnresolved(refund));
    }

    /** Merchant M-AFTER-05. Permission is checked at the route and tenant is checked again here. */
    public AftersaleRefundVO retry(UserInfoInTokenBO identity, String rawRefundId, long expectedVersion,
                                   String idempotencyKey) {
        String refundId = validRefundId(rawRefundId);
        if (identity == null || !positive(identity.getUserId())
                || !Objects.equals(identity.getSysType(), SysTypeEnum.MULTISHOP.value())
                || identity.getTenantId() == null || identity.getTenantId() <= 0) {
            throw new CheckoutPaymentException("FORBIDDEN", "仅所属店铺商家可重试该退款");
        }
        validateIdempotencyKey(idempotencyKey);
        AftersaleRefund initial = ledger.get(refundId);
        if (initial == null || !Objects.equals(initial.getShopId(), identity.getTenantId())) {
            throw new CheckoutPaymentException("FORBIDDEN", "当前商家无权操作该退款单");
        }
        String path = "/mall4cloud_payment/m/refunds/" + refundId + "/retry";
        String digest = sha256("POST\n" + path + "\n{\"version\":" + expectedVersion + "}");
        String previousDigest = attemptMapper.getOperationDigest(identity.getUserId(), path, idempotencyKey);
        if (previousDigest != null && !previousDigest.equals(digest)) {
            throw new CheckoutPaymentException("IDEMPOTENCY_CONFLICT", "该幂等键已用于不同的退款重试请求");
        }
        if (previousDigest == null) {
            attemptMapper.insertOperationIgnore(identity.getUserId(), path, idempotencyKey, digest);
            previousDigest = attemptMapper.getOperationDigest(identity.getUserId(), path, idempotencyKey);
            if (!digest.equals(previousDigest)) throw new CheckoutPaymentException("IDEMPOTENCY_CONFLICT", "退款重试幂等键冲突");
        }
        String storedResult = attemptMapper.getOperationResult(identity.getUserId(), path, idempotencyKey);
        if (storedResult != null) {
            AftersaleRefund latest = ledger.get(refundId);
            if (latest == null) throw notFound();
            // The key identifies one retry operation, not a frozen response snapshot. Replays
            // query the same provider refund and may expose a newer verified result, never retry it.
            return toView(queryIfUnresolved(latest));
        }
        AftersaleRefund current = ledger.get(refundId);
        if (current == null || !Objects.equals(current.getShopId(), identity.getTenantId())) {
            throw new CheckoutPaymentException("FORBIDDEN", "当前商家无权操作该退款单");
        }
        if (!Objects.equals(current.getVersion(), expectedVersion)) throw versionConflict();
        if ("SUCCEEDED".equals(current.getStatus())) return completeOperation(identity, path, idempotencyKey, toView(current));

        CheckoutPaymentAttempt attempt = attemptMapper.getByIdInternal(current.getAttemptId());
        if (attempt == null) throw unavailable("原支付尝试不可用");
        PaymentProviderResult observed = queryProvider(attempt, current);
        String observedStatus = providerStatus(observed, current);
        current = applyProviderResult(current, observed);
        if (!"FAILED".equals(observedStatus) || !"FAILED".equals(current.getStatus())) {
            return isFinal(current) ? completeOperation(identity, path, idempotencyKey, toView(current)) : toView(current);
        }

        // A definitive provider FAILED is the only transition which permits retry, on the same refundId.
        current = ledger.markRetrying(refundId, current.getVersion());
        if (!"PROCESSING".equals(current.getStatus())) {
            return completeOperation(identity, path, idempotencyKey, toView(current));
        }
        PaymentProviderResult retried;
        try {
            retried = paymentAdapter.refund(attempt, current.getRefundId(), current.getAmountFee(), current.getCurrency());
        } catch (RuntimeException ex) {
            retried = unknown("原退款单重试结果未确认，请查询同一退款单");
        }
        current = applyProviderResult(current, retried);
        AftersaleRefundVO response = toView(current);
        // Persist a replay marker even for PROCESSING/UNKNOWN. A repeated key then only
        // queries this refundId and cannot dispatch the provider refund again.
        return completeOperation(identity, path, idempotencyKey, response);
    }

    /** Called only after the existing signed provider-event boundary validates the event. */
    public boolean applyVerifiedChannelEvent(NormalizedRefundEvent event) {
        AftersaleRefund refund = refundMapper.getByRefundId(event.refundId());
        if (refund == null) return false;
        if (!Objects.equals(refund.getAmountFee(), event.amountFee())
                || !Objects.equals(refund.getCurrency(), event.currency())
                || (refund.getProviderRefundId() != null && !Objects.equals(refund.getProviderRefundId(), event.providerRefundId()))) {
            throw new CheckoutPaymentException("CALLBACK_AMOUNT_MISMATCH", "退款事件金额、币种或原渠道退款号与退款授权不匹配");
        }
        PaymentProviderResult provider = new PaymentProviderResult(event.status(), event.currency(), event.amountFee(),
                event.providerRefundId(), java.util.Date.from(event.occurredAt()), null);
        applyProviderResult(refund, provider);
        return true;
    }

    private AftersaleRefund queryIfUnresolved(AftersaleRefund refund) {
        if (refund == null || Set.of("SUCCEEDED", "FAILED").contains(refund.getStatus())) return refund;
        return queryOriginal(refund);
    }

    private AftersaleRefund queryOriginal(AftersaleRefund refund) {
        CheckoutPaymentAttempt attempt = attemptMapper.getByIdInternal(refund.getAttemptId());
        if (attempt == null) return ledger.transition(refund.getRefundId(), "UNKNOWN", refund.getProviderRefundId(),
                "原支付尝试不可用，退款状态待恢复", false);
        return applyProviderResult(refund, queryProvider(attempt, refund));
    }

    private PaymentProviderResult queryProvider(CheckoutPaymentAttempt attempt, AftersaleRefund refund) {
        if (!matchesOriginalAttempt(attempt, refund)
                || !paymentAdapter.supports(attempt.getChannel(), attempt.getMode())) {
            return unknown("原支付渠道退款查询适配器当前不可用，请继续保留退款占用");
        }
        try { return paymentAdapter.queryRefund(attempt, refund.getRefundId(), refund.getAmountFee(), refund.getCurrency()); }
        catch (RuntimeException ex) { return unknown("渠道退款查询暂不可用，请继续查询原退款单"); }
    }

    private boolean matchesOriginalAttempt(CheckoutPaymentAttempt attempt, AftersaleRefund refund) {
        return attempt != null && Objects.equals(attempt.getAttemptId(), refund.getAttemptId())
                && Objects.equals(attempt.getPaymentGroupId(), refund.getPaymentGroupId())
                && Objects.equals(attempt.getUserId(), refund.getUserId())
                && Objects.equals(attempt.getChannel(), refund.getChannel())
                && Objects.equals(attempt.getMode(), refund.getMode())
                && "SUCCEEDED".equals(attempt.getStatus()) && "CNY".equals(attempt.getCurrency())
                && attempt.getPaidFee() != null && attempt.getPaidFee() >= refund.getAmountFee()
                && Objects.equals(attempt.getPaidFee(), attempt.getPayableFee());
    }

    private AftersaleRefund applyProviderResult(AftersaleRefund refund, PaymentProviderResult provider) {
        String status = providerStatus(provider, refund);
        String failure = switch (status) {
            case "FAILED" -> "渠道已明确返回退款失败，可重试同一退款单";
            case "PENDING", "PROCESSING" -> "渠道仍在处理退款，请继续查询原退款单";
            case "UNKNOWN" -> "渠道退款结果暂不可用，请继续查询原退款单";
            default -> null;
        };
        String providerRefundId = providerReferenceForStorage(provider, refund);
        // Provider or callback UNKNOWN never triggers refund(); this method only records a verified result.
        return ledger.transition(refund.getRefundId(), status, providerRefundId, failure, false);
    }

    private CheckoutPaymentGroupVO verifyPaidAllocation(AftersaleRefundAuthorizationVO auth,
                                                         CheckoutPaymentAttempt attempt) {
        if (attempt == null || !Objects.equals(attempt.getAttemptId(), auth.paymentAttemptId())
                || !Objects.equals(attempt.getPaymentGroupId(), auth.paymentGroupId())
                || !Objects.equals(attempt.getUserId(), auth.userId())
                || !"SUCCEEDED".equals(attempt.getStatus()) || !"CNY".equals(attempt.getCurrency())
                || attempt.getPaidFee() == null || !Objects.equals(attempt.getPaidFee(), attempt.getPayableFee())) {
            throw new CheckoutPaymentException("REFUND_EXCEEDS_PAID", "退款授权未绑定到已确认的原支付尝试");
        }
        ServerResponseEntity<CheckoutPaymentGroupVO> result = orderFeignClient.getCheckoutPaymentGroupByOrder(auth.orderId(), auth.userId());
        CheckoutPaymentGroupVO group = data(result, "原支付组不可用");
        if (!Objects.equals(group.getPaymentGroupId(), attempt.getPaymentGroupId())
                || !Objects.equals(group.getUserId(), auth.userId())
                || !"PAID".equals(group.getStatus())
                || !Objects.equals(group.getSettlementAttemptId(), attempt.getAttemptId())
                || group.getOrderIds() == null || group.getOrderIds().isEmpty()
                || !group.getOrderIds().contains(auth.orderId())
                || group.getOrderPayableFee() == null
                || !Objects.equals(group.getOrderPayableFee(), auth.orderPayableFee())) {
            throw new CheckoutPaymentException("REFUND_EXCEEDS_PAID", "退款授权与已付款订单分摊不匹配");
        }

        long allocationTotal = 0;
        List<Long> seen = new ArrayList<>();
        for (Long childOrderId : group.getOrderIds()) {
            if (childOrderId == null || childOrderId <= 0 || seen.contains(childOrderId)) {
                throw unavailable("支付组订单分摊快照无效");
            }
            seen.add(childOrderId);
            CheckoutPaymentGroupVO child = data(orderFeignClient.getCheckoutPaymentGroupByOrder(childOrderId, auth.userId()),
                    "支付组订单分摊不可用");
            if (!Objects.equals(child.getPaymentGroupId(), group.getPaymentGroupId())
                    || !Objects.equals(child.getUserId(), auth.userId()) || child.getOrderPayableFee() == null
                    || child.getOrderPayableFee() < 0 || child.getOrderPayableFee() > MAX_FEE) {
                throw new CheckoutPaymentException("REFUND_EXCEEDS_PAID", "支付组子订单金额分摊不可信");
            }
            try { allocationTotal = Math.addExact(allocationTotal, child.getOrderPayableFee()); }
            catch (ArithmeticException ex) { throw new CheckoutPaymentException("REFUND_EXCEEDS_PAID", "支付组金额分摊溢出"); }
        }
        if (allocationTotal != attempt.getPaidFee() || !Objects.equals(group.getPayableFee(), attempt.getPaidFee())) {
            throw new CheckoutPaymentException("REFUND_EXCEEDS_PAID", "子订单分摊合计与原渠道实收不一致");
        }
        return group;
    }

    private AftersaleRefundAuthorizationVO queryAuthorization(String businessKey, String authorizationId) {
        ServerResponseEntity<AftersaleRefundAuthorizationVO> response = orderRefundFeignClient.getRefundAuthorization(
                new AftersaleRefundAuthorizationQueryDTO(businessKey, authorizationId));
        return data(response, "订单服务未返回有效的已审核退款授权");
    }

    private void validateAuthorization(AftersaleRefundAuthorizationVO a, String businessKey,
                                       String authorizationId, long aftersaleId) {
        if (!Objects.equals(a.businessKey(), businessKey) || !Objects.equals(a.authorizationId(), authorizationId)
                || !"APPROVED".equals(a.status()) || !Objects.equals(a.aftersaleId(), Long.toString(aftersaleId))
                || a.approvalVersion() == null || a.approvalVersion() <= 0
                || !positive(a.userId()) || !positive(a.shopId()) || !positive(a.orderId())
                || !validOpaqueId(a.paymentGroupId(), 80) || !validOpaqueId(a.paymentAttemptId(), 80)
                || a.orderPayableFee() == null || a.orderPayableFee() <= 0 || a.orderPayableFee() > MAX_FEE
                || a.refundFreightFee() == null || a.refundFreightFee() < 0 || a.refundFreightFee() > MAX_FEE
                || a.amountFee() == null || a.amountFee() <= 0 || a.amountFee() > MAX_FEE
                || !"CNY".equals(a.currency()) || !a.financialSnapshotComplete() || (!a.pureCashOnly()&&!a.marketingRefundSupported())
                || a.authorizedAt() == null || a.items() == null) {
            throw unavailable("售后授权状态、版本或财务快照不完整，当前无法安全退款");
        }
        long amount = a.refundFreightFee();
        Set<Long> orderItemIds = new java.util.HashSet<>();
        for (AftersaleRefundAuthorizationVO.Line line : a.items()) {
            if (line == null || !positive(line.orderItemId()) || !orderItemIds.add(line.orderItemId())
                    || line.quantity() == null || line.quantity() < 1 || line.quantity() > 999
                    || line.amountFee() == null || line.amountFee() < 0 || line.amountFee() > MAX_FEE) {
                throw unavailable("退款授权的明细金额或数量无效");
            }
            try { amount = Math.addExact(amount, line.amountFee()); }
            catch (ArithmeticException ex) { throw new CheckoutPaymentException("REFUND_EXCEEDS_PAID", "授权退款金额溢出"); }
        }
        if (amount != a.amountFee() || a.items().isEmpty() && a.refundFreightFee() <= 0) {
            throw new CheckoutPaymentException("REFUND_EXCEEDS_PAID", "授权总额与明细及运费拆分不一致");
        }
    }

    private AftersaleRefund snapshot(AftersaleRefundAuthorizationVO a, CheckoutPaymentAttempt attempt,
                                     String digest, String refundId) {
        AftersaleRefund result = new AftersaleRefund();
        result.setRefundId(refundId);
        result.setAuthorizationId(a.authorizationId()); result.setBusinessKey(a.businessKey());
        result.setAftersaleId(a.aftersaleId()); result.setAuthorizationVersion(a.approvalVersion());
        result.setAuthorizationDigest(digest); result.setAttemptId(attempt.getAttemptId());
        result.setPaymentGroupId(attempt.getPaymentGroupId()); result.setUserId(a.userId()); result.setShopId(a.shopId());
        result.setOrderId(a.orderId()); result.setOrderPayableFee(a.orderPayableFee()); result.setAmountFee(a.amountFee());
        result.setCurrency(a.currency()); result.setChannel(attempt.getChannel()); result.setMode(attempt.getMode());
        result.setPureCashOnly(a.pureCashOnly());
        try { result.setAuthorizationSnapshotJson(objectMapper.writeValueAsString(a)); }
        catch (Exception ex) { throw unavailable("退款授权快照无法持久化"); }
        return result;
    }

    private String nextRefundId() {
        for (int tries = 0; tries < 5; tries++) {
            ServerResponseEntity<Long> response = segmentFeignClient.getSegmentId("mall4cloud-payment-aftersale-refund");
            if (response == null || !response.isSuccess() || response.getData() == null || response.getData() <= 0) {
                throw unavailable("退款编号服务暂不可用");
            }
            String id = Long.toString(response.getData());
            if (refundMapper.getByRefundId(id) == null && attemptMapper.getRefundById(id) == null) return id;
        }
        throw unavailable("退款编号暂时冲突，请稍后重试");
    }

    private String authorizationDigest(AftersaleRefundAuthorizationVO a) {
        try {
            List<AftersaleRefundAuthorizationVO.Line> lines = a.items().stream()
                    .sorted(Comparator.comparing(AftersaleRefundAuthorizationVO.Line::orderItemId)).toList();
            StringBuilder canonical = new StringBuilder();
            canonical.append(a.authorizationId()).append('|').append(a.businessKey()).append('|').append(a.status())
                    .append('|').append(a.aftersaleId()).append('|').append(a.approvalVersion()).append('|')
                    .append(a.userId()).append('|').append(a.shopId()).append('|').append(a.orderId()).append('|')
                    .append(a.paymentGroupId()).append('|').append(a.paymentAttemptId()).append('|')
                    .append(a.orderPayableFee()).append('|').append(a.refundFreightFee()).append('|')
                    .append(a.amountFee()).append('|').append(a.currency()).append('|')
                    .append(a.financialSnapshotComplete()).append('|').append(a.pureCashOnly()).append('|')
                    .append(a.authorizedAt());
            for (var line : lines) canonical.append('|').append(line.orderItemId()).append(':')
                    .append(line.quantity()).append(':').append(line.amountFee());
            // Preserve the old pure-cash digest byte-for-byte; bind the explicit new capability when present.
            if(a.marketingRefundSupported())canonical.append("|marketing-refund-supported");
            return sha256(canonical.toString());
        } catch (RuntimeException ex) { throw unavailable("退款授权摘要计算失败"); }
    }

    private AftersaleRefundVO toView(AftersaleRefund r) {
        if (r == null) throw unavailable("退款资金快照不可用");
        MarketingRefundResultVO marketing=new MarketingRefundResultVO("NOT_REQUIRED",0L,0L,List.of());
        if(!Boolean.TRUE.equals(r.getPureCashOnly())) {
            marketing=new MarketingRefundResultVO("UNKNOWN",null,null,null);
            try {
                ServerResponseEntity<MarketingRefundResultVO> response=orderRefundFeignClient.getMarketingRefundResult(r.getRefundId(),r.getUserId());
                if(response!=null&&response.isSuccess()&&response.getData()!=null)marketing=response.getData();
            }catch(RuntimeException ignored){ /* Cash result stays visible while rights recovery is unavailable. */ }
        }
        return new AftersaleRefundVO(r.getRefundId(), r.getAftersaleId(), String.valueOf(r.getOrderId()),
                r.getAmountFee(), r.getCurrency(), r.getChannel(), publicStatus(r.getStatus()), marketing.refundedPoints(), marketing.reversedRewardPoints(),
                marketing.returnedCouponIds(), r.getCreatedAt() == null ? null : r.getCreatedAt().toInstant(ZoneOffset.UTC),
                r.getCompletedAt() == null ? null : r.getCompletedAt().toInstant(ZoneOffset.UTC),
                r.getFailureReason(), r.getVersion(),marketing.status());
    }

    private AftersaleRefundVO completeOperation(UserInfoInTokenBO identity, String path, String key, AftersaleRefundVO result) {
        try {
            if (attemptMapper.completeOperation(identity.getUserId(), path, key, objectMapper.writeValueAsString(result)) != 1) {
                throw new CheckoutPaymentException("PAYMENT_IN_PROGRESS", "退款重试结果正在恢复，请使用同一幂等键查询");
            }
        }
        catch (Exception ex) { throw new CheckoutPaymentException("PAYMENT_IN_PROGRESS", "退款重试结果正在恢复，请使用同一幂等键查询"); }
        return result;
    }

    private boolean isFinal(AftersaleRefund r) { return Set.of("SUCCEEDED", "FAILED").contains(r.getStatus()); }
    private String providerStatus(PaymentProviderResult provider, AftersaleRefund refund) {
        if (provider == null || provider.status() == null) return "UNKNOWN";
        String status = provider.status().trim().toUpperCase(Locale.ROOT);
        if (!PROVIDER_STATES.contains(status)) return "UNKNOWN";
        if ((provider.amount() != null && !Objects.equals(provider.amount(), refund.getAmountFee()))
                || (provider.currency() != null && !"CNY".equals(provider.currency()))) return "UNKNOWN";
        String providerRefundId = provider.providerRefundNo();
        if (providerRefundId != null && refund.getProviderRefundId() != null
                && !Objects.equals(providerRefundId, refund.getProviderRefundId())) return "UNKNOWN";
        if ("SUCCEEDED".equals(status) || "FAILED".equals(status)) {
            if (!Objects.equals(provider.amount(), refund.getAmountFee()) || !"CNY".equals(provider.currency())
                    || providerRefundId == null || providerRefundId.isBlank() || providerRefundId.length() > 128
                    || !providerRefundId.matches("[A-Za-z0-9_-]+")) return "UNKNOWN";
        }
        return status;
    }
    private String providerReferenceForStorage(PaymentProviderResult provider, AftersaleRefund refund) {
        if (provider == null) return refund.getProviderRefundId();
        String candidate = provider.providerRefundNo();
        if (candidate == null || candidate.isBlank() || candidate.length() > 128
                || !candidate.matches("[A-Za-z0-9_-]+")
                || (provider.amount() != null && !Objects.equals(provider.amount(), refund.getAmountFee()))
                || (provider.currency() != null && !"CNY".equals(provider.currency()))) {
            return refund.getProviderRefundId();
        }
        if (refund.getProviderRefundId() != null && !Objects.equals(candidate, refund.getProviderRefundId())) {
            return refund.getProviderRefundId();
        }
        return candidate;
    }
    private String publicStatus(String status) { return PROVIDER_STATES.contains(status) ? status : "UNKNOWN"; }

    private void ensureAdapterAvailable() {
        if (!paymentAdapter.enabled()) throw new CheckoutPaymentException("PAYMENT_CHANNEL_UNAVAILABLE", "原支付渠道当前未配置可用退款适配器");
    }

    private <T> T data(ServerResponseEntity<T> response, String message) {
        if (response == null || !response.isSuccess() || response.getData() == null) throw unavailable(message);
        return response.getData();
    }

    private MatcherKey validateBusinessKey(String value) {
        var matcher = BUSINESS_KEY.matcher(value == null ? "" : value);
        if (!matcher.matches()) throw invalid("businessKey");
        try { return new MatcherKey(Long.parseLong(matcher.group(1))); }
        catch (NumberFormatException ex) { throw invalid("businessKey"); }
    }

    private String validRefundId(String value) {
        if (value == null || !REFUND_ID.matcher(value).matches()) throw invalid("refundId");
        try { Long.parseLong(value); return value; }
        catch (NumberFormatException ex) { throw invalid("refundId"); }
    }

    private boolean validOpaqueId(String value, int max) {
        return value != null && value.length() > 0 && value.length() <= max && value.matches("[A-Za-z0-9_-]+");
    }
    private boolean positive(Long value) { return value != null && value > 0; }
    private void validateIdempotencyKey(String key) {
        if (key == null || !key.matches("[A-Za-z0-9_-]{16,128}")) throw invalid("Idempotency-Key");
    }
    private PaymentProviderResult unknown(String reason) { return new PaymentProviderResult("UNKNOWN", null, null, null, null, reason); }
    private CheckoutPaymentException invalid(String field) {
        return new CheckoutPaymentException("VALIDATION_FAILED", "退款请求字段无效", java.util.Map.of("field", field));
    }
    private CheckoutPaymentException unavailable(String message) { return new CheckoutPaymentException("SERVICE_UNAVAILABLE", message); }
    private CheckoutPaymentException notFound() { return new CheckoutPaymentException("PAYMENT_ATTEMPT_NOT_FOUND", "退款单不存在"); }
    private CheckoutPaymentException versionConflict() { return new CheckoutPaymentException("VERSION_CONFLICT", "退款单版本已变化，请刷新后再试"); }
    private String sha256(String value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8))); }
        catch (Exception ex) { throw new IllegalStateException(ex); }
    }
    private record MatcherKey(long aftersaleId) { }
}
