package com.mall4j.cloud.payment.service.checkout;

import com.mall4j.cloud.api.order.feign.OrderFeignClient;
import com.mall4j.cloud.api.order.vo.CheckoutPaymentGroupVO;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.payment.mapper.CheckoutPaymentAttemptMapper;
import com.mall4j.cloud.payment.model.CheckoutPaymentAttempt;
import com.mall4j.cloud.payment.model.CheckoutPaymentFence;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Objects;

/**
 * Commits a durable create intent before dispatch. Dispatch and close then serialize on the
 * same database row lock. A crashed dispatch leaves CREATING, which is unresolved, never unpaid.
 */
@Service
public class CheckoutPaymentIntentService {
    @Autowired private CheckoutPaymentAttemptMapper mapper;
    @Autowired private OrderFeignClient orderFeignClient;
    @Autowired private PaymentAdapter paymentAdapter;
    @Autowired private CheckoutPaymentSettlementService settlementService;

    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public CheckoutPaymentAttempt reserve(CheckoutPaymentAttempt attempt, CheckoutPaymentGroupVO group) {
        CheckoutPaymentAttempt existing = mapper.getByKey(attempt.getUserId(), attempt.getOperationPath(), attempt.getIdempotencyKey());
        if (existing != null) {
            if (!Objects.equals(existing.getRequestDigest(), attempt.getRequestDigest())) {
                throw new CheckoutPaymentException("IDEMPOTENCY_CONFLICT", "该幂等键已用于不同支付请求");
            }
            return existing;
        }
        ensureFence(group);
        CheckoutPaymentFence fence = mapper.lockFence(group.getPaymentGroupId());
        if (fence == null || !Objects.equals(fence.getUserId(), attempt.getUserId())) {
            throw new CheckoutPaymentException("PAYMENT_GROUP_NOT_FOUND", "支付组不存在");
        }
        if (!"OPEN".equals(fence.getFenceState()) || !"OPEN".equals(group.getStatus())
                || group.getExpiresAtEpochMs() == null || group.getExpiresAtEpochMs() <= Instant.now().toEpochMilli()) {
            throw new CheckoutPaymentException("PAYMENT_GROUP_CLOSED", "支付组已冻结、关闭或超过支付截止时间");
        }
        if (mapper.insertIgnore(attempt) == 0) {
            CheckoutPaymentAttempt raced = mapper.getByKey(attempt.getUserId(), attempt.getOperationPath(), attempt.getIdempotencyKey());
            if (raced != null) {
                if (!Objects.equals(raced.getRequestDigest(), attempt.getRequestDigest())) {
                    throw new CheckoutPaymentException("IDEMPOTENCY_CONFLICT", "该幂等键已用于不同支付请求");
                }
                return raced;
            }
            throw new CheckoutPaymentException("PAYMENT_IN_PROGRESS", "已有未决支付尝试，请恢复原尝试");
        }
        return attempt;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    @io.seata.spring.annotation.GlobalTransactional(name="morrow-payment-dispatch",rollbackFor=Exception.class)
    public CheckoutPaymentAttempt dispatch(String attemptId, Long userId) {
        CheckoutPaymentAttempt attempt = mapper.getById(attemptId, userId);
        if (attempt == null || !"CREATING".equals(attempt.getStatus())) return attempt;
        CheckoutPaymentFence fence = mapper.lockFence(attempt.getPaymentGroupId());
        if (fence == null || !Objects.equals(fence.getUserId(), userId)) {
            throw new CheckoutPaymentException("PAYMENT_GROUP_NOT_FOUND", "支付组支付栅栏不存在");
        }
        if (!"OPEN".equals(fence.getFenceState())) {
            mapper.updateStatus(attemptId, "CREATING", "CLOSED", null, null, null, "支付组已冻结，未向渠道发出支付请求");
            return mapper.getById(attemptId, userId);
        }
        CheckoutPaymentGroupVO group = loadGroup(attempt.getPaymentGroupId());
        if (!"OPEN".equals(group.getStatus()) || group.getExpiresAtEpochMs() == null
                || group.getExpiresAtEpochMs() <= Instant.now().toEpochMilli()) {
            mapper.transitionFence(group.getPaymentGroupId(), userId, "OPEN", "FROZEN");
            mapper.updateStatus(attemptId, "CREATING", "CLOSED", null, null, null, "支付组已冻结、关闭或超过截止，未向渠道发出支付请求");
            return mapper.getById(attemptId, userId);
        }
        PaymentProviderResult result;
        try {
            result = paymentAdapter.create(attempt);
        } catch (RuntimeException ex) {
            result = new PaymentProviderResult("UNKNOWN", null, null, null, null, "渠道创建结果未知，请查询同一支付尝试");
        }
        if (result == null) result = new PaymentProviderResult("UNKNOWN", null, null, null, null, "渠道创建结果未知，请查询同一支付尝试");
        if ("SUCCEEDED".equals(result.status())) settlementService.apply(attempt, result);
        else mapper.updateStatus(attemptId, "CREATING", normalize(result.status()), result.providerTradeNo(),
                result.amount(), result.paidAt() == null ? null : result.paidAt().getTime(), result.failureReason());
        return mapper.getById(attemptId, userId);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public void rejectAuthorization(CheckoutPaymentAttempt attempt,String reason) {
        mapper.lockFence(attempt.getPaymentGroupId());
        mapper.updateStatus(attempt.getAttemptId(),"CREATING","FAILED",null,null,null,reason);
    }

    /** Releases a create intent whose provider authorization was definitively rejected. */
    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public boolean failCreating(String attemptId, String reason) {
        return mapper.updateStatus(attemptId, "CREATING", "FAILED", null, null, null, reason) == 1;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public String freezeFence(Long userId, CheckoutPaymentGroupVO group) {
        ensureFence(group);
        CheckoutPaymentFence fence = mapper.lockFence(group.getPaymentGroupId());
        if (fence == null || !Objects.equals(fence.getUserId(), userId)) return "UNKNOWN";
        if ("PAID".equals(fence.getFenceState())) return "PAID";
        if ("OPEN".equals(fence.getFenceState())) mapper.transitionFence(group.getPaymentGroupId(), userId, "OPEN", "FROZEN");
        fence = mapper.lockFence(group.getPaymentGroupId());
        return fence == null ? "UNKNOWN" : fence.getFenceState();
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public boolean resumeFence(Long userId, CheckoutPaymentGroupVO group) {
        ensureFence(group);
        CheckoutPaymentFence fence = mapper.lockFence(group.getPaymentGroupId());
        if (fence == null || !Objects.equals(fence.getUserId(), userId) || !"FROZEN".equals(fence.getFenceState())) return false;
        return mapper.transitionFence(group.getPaymentGroupId(), userId, "FROZEN", "OPEN") == 1;
    }

    private void ensureFence(CheckoutPaymentGroupVO group) {
        CheckoutPaymentFence fence = new CheckoutPaymentFence();
        fence.setPaymentGroupId(group.getPaymentGroupId());
        fence.setUserId(group.getUserId());
        fence.setFenceState("OPEN".equals(group.getStatus()) ? "OPEN" : "FROZEN");
        mapper.insertFenceIgnore(fence);
    }

    private CheckoutPaymentGroupVO loadGroup(String groupId) {
        ServerResponseEntity<CheckoutPaymentGroupVO> response = orderFeignClient.getCheckoutPaymentGroup(groupId);
        if (response == null || !response.isSuccess() || response.getData() == null) {
            throw new CheckoutPaymentException("PAYMENT_GROUP_NOT_FOUND", "支付组不存在");
        }
        return response.getData();
    }

    private String normalize(String status) {
        if (status == null || !java.util.Set.of("PENDING", "PROCESSING", "UNKNOWN", "FAILED", "CLOSED", "SUCCEEDED").contains(status)) return "UNKNOWN";
        return status;
    }
}
