package com.mall4j.cloud.payment.service.checkout;

import com.mall4j.cloud.api.order.feign.OrderFeignClient;
import com.mall4j.cloud.api.order.vo.CheckoutPaymentGroupVO;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.payment.dto.PayInfoDTO;
import com.mall4j.cloud.payment.dto.CheckoutPaymentGroupCloseRequest;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.payment.mapper.CheckoutPaymentAttemptMapper;
import com.mall4j.cloud.payment.model.CheckoutPaymentAttempt;
import com.mall4j.cloud.payment.service.PayInfoService;
import com.mall4j.cloud.payment.vo.CheckoutPaymentAttemptVO;
import com.mall4j.cloud.payment.vo.CheckoutPaymentGroupVO.Channel;
import com.mall4j.cloud.payment.vo.CheckoutPaymentGroupCloseVO;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Service
public class CheckoutPaymentAttemptService {
    @Autowired private BalanceService balances;
    @Transactional(readOnly=true)
    public boolean hasUnresolvedRefunds(Long userId,String groupId) {
        if (userId == null || userId <= 0 || groupId == null || !groupId.matches("[A-Za-z0-9_-]{1,100}")) {
            throw new CheckoutPaymentException("PAYMENT_GROUP_NOT_FOUND", "支付组不存在");
        }
        // Shipping may hold the order database's connection and fulfillment lock.
        // Calling back to order here would require another connection from the same
        // exhausted pool. Payment's persisted fence/attempts already bind the owner.
        var fence = attemptMapper.getFence(groupId);
        var attempt = attemptMapper.getLatestByGroup(groupId);
        if ((fence == null && attempt == null)
                || (fence != null && (!Objects.equals(groupId, fence.getPaymentGroupId())
                    || !Objects.equals(userId, fence.getUserId())))
                || (attempt != null && (!Objects.equals(groupId, attempt.getPaymentGroupId())
                    || !Objects.equals(userId, attempt.getUserId())))) {
            throw new CheckoutPaymentException("PAYMENT_GROUP_NOT_FOUND", "支付组不存在");
        }
        return attemptMapper.hasUnresolvedRefundIntent(groupId,userId);
    }
    private static final Logger log = LoggerFactory.getLogger(CheckoutPaymentAttemptService.class);
    @Autowired private CheckoutPaymentAttemptMapper attemptMapper;
    @Autowired private OrderFeignClient orderFeignClient;
    @Autowired private PayInfoService payInfoService;
    @Autowired private PaymentAdapter paymentAdapter;
    @Autowired private CheckoutPaymentSettlementService settlementService;
    @Autowired private CheckoutPaymentIntentService intentService;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private CheckoutExceptionalRefundService exceptionalRefundService;

    public com.mall4j.cloud.payment.vo.CheckoutPaymentGroupVO getGroup(Long userId, String groupId) {
        CheckoutPaymentGroupVO group = loadGroup(groupId);
        requireOwner(group, userId);
        long now = Instant.now().toEpochMilli();
        boolean expired = group.getExpiresAtEpochMs() == null || group.getExpiresAtEpochMs() <= now;
        if (expired && "OPEN".equals(group.getStatus())) expireGroup(userId, group);
        List<CheckoutPaymentAttempt> unresolved = attemptMapper.listOpenByGroup(groupId);
        if (unresolved != null) {
            for (CheckoutPaymentAttempt attempt : unresolved) {
                try { getAttempt(userId, attempt.getAttemptId()); }
                catch (RuntimeException ignored) { }
            }
        }
        group = loadGroup(groupId);
        if (expired && "FROZEN".equals(group.getStatus())) {
            List<CheckoutPaymentAttempt> remaining = attemptMapper.listOpenByGroup(groupId);
            if (remaining == null || remaining.isEmpty()) {
                transitionGroup(group, "FROZEN", "EXPIRED", null);
                group = loadGroup(groupId);
            }
        }
        String status = publicGroupStatus(group, expired);
        var fence = attemptMapper.getFence(groupId);
        if ("OPEN".equals(group.getStatus()) && fence != null && "FROZEN".equals(fence.getFenceState())
                && (unresolved == null || unresolved.isEmpty())) status = "PROCESSING";
        CheckoutPaymentAttempt latest = attemptMapper.getLatestByGroup(groupId);
        if (latest != null && "SUCCEEDED".equals(latest.getStatus()) && !"PAID".equals(group.getStatus())) {
            String refundStatus = exceptionalRefundService.status(latest.getAttemptId());
            status = "SUCCEEDED".equals(refundStatus) ? "CLOSED" : "UNKNOWN";
        }
        if ("OPEN".equals(group.getStatus()) && !expired && latest != null
                && Set.of("FAILED", "CLOSED").contains(latest.getStatus())) status = "FAILED";
        Instant expiresAt = group.getExpiresAtEpochMs() == null ? Instant.EPOCH : Instant.ofEpochMilli(group.getExpiresAtEpochMs());
        List<Channel> channels = java.util.stream.Stream.of("ALIPAY","WECHAT","PAYPAL","BALANCE").map(code -> {
            boolean available=paymentAdapter.supports(code,"TEST");
            return new Channel(code,available,"TEST",available?null:"该渠道尚未在当前环境启用",code.equals("BALANCE"));
        }).toList();
        return new com.mall4j.cloud.payment.vo.CheckoutPaymentGroupVO(groupId, status, group.getPayableFee(), "CNY",
                expiresAt, Instant.now(), channels, group.getTradeId() == null ? null : String.valueOf(group.getTradeId()),
                group.getVersion() == null ? 1 : group.getVersion(),
                group.getOrderIds() == null ? List.of() : group.getOrderIds().stream().map(String::valueOf).toList());
    }

    public CheckoutPaymentAttemptVO create(Long userId, String groupId, String idempotencyKey, String rawChannel,
                                           String paymentPassword) {
        if (idempotencyKey == null || !idempotencyKey.matches("[A-Za-z0-9_-]{16,128}")) {
            throw new CheckoutPaymentException("IDEMPOTENCY_KEY_REQUIRED", "请提供有效的 Idempotency-Key");
        }
        String channel = rawChannel == null ? "" : rawChannel.trim().toUpperCase(Locale.ROOT);
        if (!Set.of("ALIPAY", "WECHAT", "PAYPAL", "BALANCE").contains(channel)) {
            throw new CheckoutPaymentException("PAYMENT_CHANNEL_UNAVAILABLE", "支付渠道代码无效");
        }
        if (!"BALANCE".equals(channel) && paymentPassword != null) {
            throw new CheckoutPaymentException("PAYMENT_PASSWORD_INVALID", "非余额渠道不能提交支付密码");
        }
        if ("BALANCE".equals(channel) && (paymentPassword == null || !paymentPassword.matches(".{6,20}"))) {
            throw new CheckoutPaymentException("PAYMENT_PASSWORD_INVALID", "余额支付需要 6 至 20 位支付密码");
        }
        String operationPath = "/mall4cloud_payment/a/payment/groups/" + groupId + "/attempts";
        String digest = sha256("POST\n" + operationPath + "\n" + channel);
        CheckoutPaymentAttempt existing = attemptMapper.getByKey(userId, operationPath, idempotencyKey);
        if (existing != null) {
            String legacyDigest=sha256("POST\n"+operationPath+"\n{\"channel\":\""+channel+"\",\"paymentPasswordDigest\":\""+(paymentPassword==null?"":sha256(paymentPassword))+"\"}");
            if (!digest.equals(existing.getRequestDigest()) && !legacyDigest.equals(existing.getRequestDigest())) throw new CheckoutPaymentException("IDEMPOTENCY_CONFLICT", "该 Idempotency-Key 已用于不同的支付请求");
            if ("CREATING".equals(existing.getStatus())) {
                try {
                    if ("BALANCE".equals(channel)) balances.reserve(existing, paymentPassword);
                    existing = intentService.dispatch(existing.getAttemptId(), userId);
                } catch (RuntimeException error) { failRejectedAttempt(existing, error); throw error; }
            }
            return toView(existing);
        }
        CheckoutPaymentGroupVO group = loadGroup(groupId);
        requireOwner(group, userId);
        if (!"OPEN".equals(group.getStatus()) || group.getExpiresAtEpochMs() == null || group.getExpiresAtEpochMs() <= Instant.now().toEpochMilli()) {
            throw new CheckoutPaymentException("PAYMENT_GROUP_CLOSED", "支付组已关闭或超过支付截止时间");
        }
        if (attemptMapper.countOpenByGroup(groupId) > 0) {
            throw new CheckoutPaymentException("PAYMENT_IN_PROGRESS", "该支付组已有未决支付尝试，请查询原尝试结果");
        }
        CheckoutPaymentAttempt latest = attemptMapper.getLatestByGroup(groupId);
        if (latest != null && "SUCCEEDED".equals(latest.getStatus())) {
            throw new CheckoutPaymentException("PAYMENT_IN_PROGRESS", "已收到支付成功结果但支付组尚未确认，请继续查询原支付结果");
        }
        if (group.getPayableFee() == null || group.getPayableFee() <= 0) {
            throw new CheckoutPaymentException("PAYMENT_CURRENCY_UNSUPPORTED", "支付组金额或币种无效");
        }
        if (!paymentAdapter.supports(channel,"TEST")) throw new CheckoutPaymentException("PAYMENT_CHANNEL_UNAVAILABLE","当前渠道未启用");

        PayInfoDTO payInfoDTO = new PayInfoDTO();
        payInfoDTO.setOrderIds(group.getOrderIds());
        var payInfo = payInfoService.pay(userId, payInfoDTO);
        if (payInfo.getPayAmount() == null || !payInfo.getPayAmount().equals(group.getPayableFee())) {
            throw new CheckoutPaymentException("PAYMENT_AMOUNT_MISMATCH", "支付组金额与订单金额不一致，已拒绝创建支付尝试");
        }

        CheckoutPaymentAttempt attempt = new CheckoutPaymentAttempt();
        attempt.setAttemptId(UUID.randomUUID().toString());
        attempt.setPaymentGroupId(groupId);
        attempt.setUserId(userId);
        attempt.setIdempotencyKey(idempotencyKey);
        attempt.setOperationPath(operationPath);
        attempt.setRequestDigest(digest);
        attempt.setChannel(channel);
        attempt.setMode(paymentAdapter.mode());
        attempt.setPayId(payInfo.getPayId());
        attempt.setPayableFee(group.getPayableFee());
        attempt.setCurrency("CNY");
        attempt.setStatus("CREATING");
        attempt.setExpiresAtEpochMs(group.getExpiresAtEpochMs());
        CheckoutPaymentAttempt reserved = intentService.reserve(attempt, group);
        try {
            if ("CREATING".equals(reserved.getStatus())) {
                if ("BALANCE".equals(channel)) balances.reserve(reserved, paymentPassword);
                reserved = intentService.dispatch(reserved.getAttemptId(), userId);
            }
        } catch (RuntimeException error) { failRejectedAttempt(reserved, error); throw error; }
        return toView(reserved);
    }

    /** A definite authorization rejection must not leave the durable create intent in CREATING, which blocks retries. */
    private void failRejectedAttempt(CheckoutPaymentAttempt attempt, RuntimeException error) {
        String reason = error instanceof com.mall4j.cloud.common.exception.ApiV1Exception api
                ? api.getCode() : "PAYMENT_FAILED";
        try { intentService.failCreating(attempt.getAttemptId(), reason); }
        catch (RuntimeException cleanupError) { log.error("Failed to release rejected attempt {} reason={}", attempt.getAttemptId(), reason, cleanupError); }
    }

    public CheckoutPaymentAttemptVO getAttempt(Long userId, String attemptId) {
        CheckoutPaymentAttempt attempt = attemptMapper.getById(attemptId, userId);
        if (attempt == null) throw new CheckoutPaymentException("PAYMENT_ATTEMPT_NOT_FOUND", "支付尝试不存在或不属于当前用户");
        if ("CREATING".equals(attempt.getStatus())) attempt = intentService.dispatch(attemptId, userId);
        if (Set.of("PENDING", "PROCESSING", "UNKNOWN").contains(attempt.getStatus())) {
            PaymentProviderResult result;
            try { result = paymentAdapter.query(attempt); }
            catch (RuntimeException ex) { result = new PaymentProviderResult("UNKNOWN", null, null, null, null, "渠道查询暂不可用，请继续查询"); }
            try {
                settlementService.apply(attempt, result);
            } catch (RuntimeException ex) {
                // Keep UNKNOWN recoverable while retaining a traceable server-side cause.
                log.error("Payment result reconciliation failed; attemptId={}", attempt.getAttemptId(), ex);
                throw ex;
            }
            attempt = attemptMapper.getById(attemptId, userId);
        }
        if (attempt != null && Set.of("FAILED", "CLOSED").contains(attempt.getStatus())) {
            // Releasing the reconciliation fence once the original attempt is confirmed failed/closed keeps
            // the still-open payment group retryable (R04) instead of leaving it permanently frozen.
            CheckoutPaymentGroupVO currentGroup = loadGroup(attempt.getPaymentGroupId());
            List<CheckoutPaymentAttempt> remaining = attemptMapper.listOpenByGroup(attempt.getPaymentGroupId());
            if ("OPEN".equals(currentGroup.getStatus()) && (remaining == null || remaining.isEmpty())) {
                intentService.resumeFence(userId, currentGroup);
            }
        }
        if (attempt != null && "SUCCEEDED".equals(attempt.getStatus())) {
            CheckoutPaymentGroupVO group = loadGroup(attempt.getPaymentGroupId());
            if (!"PAID".equals(group.getStatus()) || !attempt.getAttemptId().equals(group.getSettlementAttemptId())) {
                var refund = exceptionalRefundService.refundLatePayment(attempt);
                if (refund == null || !"SUCCEEDED".equals(refund.getStatus())) {
                    return new CheckoutPaymentAttemptVO(attempt.getAttemptId(), attempt.getPaymentGroupId(), "UNKNOWN",
                            attempt.getChannel(), null, instant(attempt.getExpiresAtEpochMs()),
                            "已收到晚到付款，原订单未恢复；退款尚未核验，请继续查询", attempt.getPaidFee(), instant(attempt.getPaidAtEpochMs()), attempt.getMode());
                }
                return new CheckoutPaymentAttemptVO(attempt.getAttemptId(), attempt.getPaymentGroupId(), "CLOSED",
                        attempt.getChannel(), null, instant(attempt.getExpiresAtEpochMs()),
                        "旧支付已原路退回，原订单未恢复", attempt.getPaidFee(), instant(attempt.getPaidAtEpochMs()), attempt.getMode());
            }
        }
        return toView(attempt);
    }

    public CheckoutPaymentGroupCloseVO close(Long userId, String groupId, String idempotencyKey,
                                             CheckoutPaymentGroupCloseRequest request) {
        if (idempotencyKey == null || !idempotencyKey.matches("[A-Za-z0-9_-]{16,128}")) {
            throw new CheckoutPaymentException("IDEMPOTENCY_KEY_REQUIRED", "请提供有效的 Idempotency-Key");
        }
        CheckoutPaymentGroupVO group = loadGroup(groupId);
        requireOwner(group, userId);
        String operationPath = "/mall4cloud_payment/a/payment/groups/" + groupId + "/close";
        String digest = sha256("POST\n" + operationPath + "\n{\"version\":" + request.getVersion()
                + ",\"reason\":\"" + request.getReason() + "\"}");
        String previousDigest = attemptMapper.getOperationDigest(userId, operationPath, idempotencyKey);
        if (previousDigest != null && !previousDigest.equals(digest)) {
            throw new CheckoutPaymentException("IDEMPOTENCY_CONFLICT", "该幂等键已用于不同的关组请求");
        }
        if (previousDigest == null) {
            // Validate a new intention before reserving its key. Once this exact
            // intention has frozen the group, the freeze itself advances version;
            // recovery must keep the original version and key.
            if (!Objects.equals(group.getVersion(), request.getVersion())) {
                throw new CheckoutPaymentException("VERSION_CONFLICT", "支付组版本已变化，请刷新后再关组");
            }
            attemptMapper.insertOperationIgnore(userId, operationPath, idempotencyKey, digest);
            previousDigest = attemptMapper.getOperationDigest(userId, operationPath, idempotencyKey);
            if (!digest.equals(previousDigest)) throw new CheckoutPaymentException("IDEMPOTENCY_CONFLICT", "该幂等键已用于不同的关组请求");
        }
        String previousResult = attemptMapper.getOperationResult(userId, operationPath, idempotencyKey);
        if (previousResult != null) {
            try { return objectMapper.readValue(previousResult, CheckoutPaymentGroupCloseVO.class); }
            catch (Exception ex) { throw new CheckoutPaymentException("PAYMENT_IN_PROGRESS", "关组结果正在核验，请使用同一幂等键重试"); }
        }
        com.mall4j.cloud.api.order.vo.PaymentGroupFreezeVO result = freezeAndVerify(userId, groupId);
        CheckoutPaymentGroupVO latest = loadGroup(groupId);
        CheckoutPaymentGroupCloseVO response;
        if ("PAID".equals(result.getResult()) || "PAID".equals(latest.getStatus())) {
            response = new CheckoutPaymentGroupCloseVO(groupId, "SUCCEEDED", false, null);
        } else if ("UNPAID".equals(result.getResult())) {
            response = new CheckoutPaymentGroupCloseVO(groupId, "CLOSED", true, null);
        } else {
            response = new CheckoutPaymentGroupCloseVO(groupId, "UNKNOWN", false, null);
        }
        if (!"UNKNOWN".equals(response.status())) {
            try { attemptMapper.completeOperation(userId, operationPath, idempotencyKey, objectMapper.writeValueAsString(response)); }
            catch (Exception ex) { throw new CheckoutPaymentException("PAYMENT_IN_PROGRESS", "关组结果未能保存，请使用同一幂等键重试"); }
        }
        return response;
    }

    public com.mall4j.cloud.api.order.vo.PaymentGroupFreezeVO fenceOrphan(Long userId,String groupId){
        if(userId==null||userId<=0||groupId==null||!groupId.matches("[A-Za-z0-9_-]{1,100}"))throw new CheckoutPaymentException("VALIDATION_FAILED","支付组恢复参数无效");
        var response=orderFeignClient.getCheckoutPaymentGroup(groupId);
        if(response==null)return freezeResult(groupId,"UNKNOWN");
        if(response.isSuccess()&&response.getData()!=null)return freezeAndVerify(userId,groupId);
        if(!com.mall4j.cloud.common.response.ResponseEnum.ORDER_NOT_EXIST.value().equals(response.getCode()))return freezeResult(groupId,"UNKNOWN");
        var synthetic=new CheckoutPaymentGroupVO();synthetic.setPaymentGroupId(groupId);synthetic.setUserId(userId);synthetic.setStatus("FROZEN");
        String fence=intentService.freezeFence(userId,synthetic);
        if("PAID".equals(fence))return freezeResult(groupId,"PAID");
        if(!"FROZEN".equals(fence)||attemptMapper.countUnresolvedOrPaidByGroup(groupId)!=0)return freezeResult(groupId,"UNKNOWN");
        return freezeResult(groupId,"UNPAID");
    }

    public com.mall4j.cloud.api.order.vo.PaymentGroupFreezeVO freezeAndVerify(Long userId, String groupId) {
        CheckoutPaymentGroupVO group = loadGroup(groupId);
        requireOwner(group, userId);
        if ("PAID".equals(group.getStatus())) return freezeResult(groupId, "PAID");
        String fenceResult = intentService.freezeFence(userId, group);
        if ("PAID".equals(fenceResult)) return freezeResult(groupId, "PAID");
        if ("UNKNOWN".equals(fenceResult)) return freezeResult(groupId, "UNKNOWN");
        if ("OPEN".equals(group.getStatus())) {
            var request = new com.mall4j.cloud.api.order.dto.CheckoutPaymentGroupStateDTO();
            request.setPaymentGroupId(groupId);
            request.setUserId(userId);
            request.setExpectedStatus("OPEN");
            request.setNextStatus("FROZEN");
            ServerResponseEntity<CheckoutPaymentGroupVO> response = orderFeignClient.transitionCheckoutPaymentGroup(request);
            if (response == null || !response.isSuccess() || response.getData() == null) {
                group = loadGroup(groupId);
                if (!"FROZEN".equals(group.getStatus()) && !"PAID".equals(group.getStatus())) return freezeResult(groupId, "UNKNOWN");
            }
        }
        group = loadGroup(groupId);
        if ("PAID".equals(group.getStatus())) return freezeResult(groupId, "PAID");
        if (!Set.of("FROZEN", "REPLACED", "EXPIRED").contains(group.getStatus())) return freezeResult(groupId, "UNKNOWN");

        boolean unknown = false;
        for (CheckoutPaymentAttempt attempt : attemptMapper.listOpenByGroup(groupId)) {
            PaymentProviderResult result;
            try { result = paymentAdapter.close(attempt); }
            catch (RuntimeException ex) { result = new PaymentProviderResult("UNKNOWN", null, null, null, null, "渠道关单结果未知"); }
            try { settlementService.apply(attempt, result); }
            catch (CheckoutPaymentException ex) { unknown = true; continue; }
            CheckoutPaymentAttempt refreshed = attemptMapper.getById(attempt.getAttemptId(), userId);
            if (refreshed != null && "SUCCEEDED".equals(refreshed.getStatus())) {
                CheckoutPaymentGroupVO latestGroup = loadGroup(groupId);
                if ("PAID".equals(latestGroup.getStatus())
                        && attempt.getAttemptId().equals(latestGroup.getSettlementAttemptId())) return freezeResult(groupId, "PAID");
                var refund = exceptionalRefundService.refundLatePayment(refreshed);
                if (refund == null || !"SUCCEEDED".equals(refund.getStatus())) unknown = true;
            }
            if (refreshed == null || Set.of("PENDING", "PROCESSING", "UNKNOWN").contains(refreshed.getStatus())) unknown = true;
        }
        return freezeResult(groupId, unknown ? "UNKNOWN" : "UNPAID");
    }

    /** Restore an abandoned replacement flow only after all old attempts are verified unpaid. */
    public com.mall4j.cloud.api.order.vo.PaymentGroupFreezeVO resumeIfUnpaid(Long userId, String groupId) {
        var result = freezeAndVerify(userId, groupId);
        if (!"UNPAID".equals(result.getResult())) return result;
        CheckoutPaymentGroupVO group = loadGroup(groupId);
        if (group.getExpiresAtEpochMs() == null || group.getExpiresAtEpochMs() <= Instant.now().toEpochMilli()) {
            return freezeResult(groupId, "EXPIRED");
        }
        if ("FROZEN".equals(group.getStatus())) {
            var state = new com.mall4j.cloud.api.order.dto.CheckoutPaymentGroupStateDTO();
            state.setPaymentGroupId(groupId);
            state.setUserId(userId);
            state.setExpectedStatus("FROZEN");
            state.setNextStatus("OPEN");
            ServerResponseEntity<CheckoutPaymentGroupVO> response = orderFeignClient.transitionCheckoutPaymentGroup(state);
            if (response == null || !response.isSuccess() || response.getData() == null
                    || !"OPEN".equals(response.getData().getStatus())) {
                CheckoutPaymentGroupVO latest = loadGroup(groupId);
                if (!"OPEN".equals(latest.getStatus())) return freezeResult(groupId, "UNKNOWN");
            }
        }
        CheckoutPaymentGroupVO reopened = loadGroup(groupId);
        if ("OPEN".equals(reopened.getStatus()) && !intentService.resumeFence(userId, reopened)) {
            return freezeResult(groupId, "UNKNOWN");
        }
        return freezeResult(groupId, "UNPAID");
    }

    private CheckoutPaymentGroupVO loadGroup(String groupId) {
        ServerResponseEntity<CheckoutPaymentGroupVO> response = orderFeignClient.getCheckoutPaymentGroup(groupId);
        if (response == null || !response.isSuccess() || response.getData() == null) {
            throw new CheckoutPaymentException("PAYMENT_GROUP_NOT_FOUND", "支付组不存在");
        }
        return response.getData();
    }

    private void requireOwner(CheckoutPaymentGroupVO group, Long userId) {
        if (!Objects.equals(group.getUserId(), userId)) throw new CheckoutPaymentException("PAYMENT_GROUP_NOT_FOUND", "支付组不存在");
    }

    private com.mall4j.cloud.api.order.vo.PaymentGroupFreezeVO freezeResult(String groupId, String result) {
        var vo = new com.mall4j.cloud.api.order.vo.PaymentGroupFreezeVO();
        vo.setPaymentGroupId(groupId);
        vo.setResult(result);
        return vo;
    }

    private CheckoutPaymentAttemptVO toView(CheckoutPaymentAttempt attempt) {
        return new CheckoutPaymentAttemptVO(attempt.getAttemptId(), attempt.getPaymentGroupId(), publicAttemptStatus(attempt.getStatus()),
                attempt.getChannel(), null, instant(attempt.getExpiresAtEpochMs()),
                attempt.getFailureReason(), attempt.getPaidFee(), instant(attempt.getPaidAtEpochMs()),
                attempt.getMode());
    }

    private Instant instant(Long epochMs) { return epochMs == null ? null : Instant.ofEpochMilli(epochMs); }

    private String sha256(String value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8))); }
        catch (Exception ex) { throw new IllegalStateException(ex); }
    }

    private String publicAttemptStatus(String status) {
        if ("CREATING".equals(status)) return "PROCESSING";
        if (Set.of("PENDING", "PROCESSING", "SUCCEEDED", "FAILED", "UNKNOWN", "CLOSED").contains(status)) return status;
        return "UNKNOWN";
    }

    private String publicGroupStatus(CheckoutPaymentGroupVO group, boolean expiredByTime) {
        if ("PAID".equals(group.getStatus())) return "SUCCEEDED";
        List<CheckoutPaymentAttempt> open = attemptMapper.listOpenByGroup(group.getPaymentGroupId());
        if (open != null && !open.isEmpty()) {
            CheckoutPaymentAttempt attempt = open.get(open.size() - 1);
            return publicAttemptStatus(attempt.getStatus());
        }
        if ("FROZEN".equals(group.getStatus())) return "PROCESSING";
        if ("OPEN".equals(group.getStatus()) && !expiredByTime) {
            CheckoutPaymentAttempt latest = attemptMapper.getLatestByGroup(group.getPaymentGroupId());
            return latest != null && Set.of("FAILED", "CLOSED").contains(latest.getStatus()) ? "FAILED" : "PENDING";
        }
        CheckoutPaymentAttempt latest = attemptMapper.getLatestByGroup(group.getPaymentGroupId());
        if (latest != null && "SUCCEEDED".equals(latest.getStatus())) {
            return "SUCCEEDED".equals(exceptionalRefundService.status(latest.getAttemptId())) ? "CLOSED" : "UNKNOWN";
        }
        return "CLOSED";
    }

    private void expireGroup(Long userId, CheckoutPaymentGroupVO group) {
        String fence = intentService.freezeFence(userId, group);
        if (!"FROZEN".equals(fence)) return;
        if ("OPEN".equals(group.getStatus())) {
            transitionGroup(group, "OPEN", "FROZEN", null);
            group = loadGroup(group.getPaymentGroupId());
        }
        List<CheckoutPaymentAttempt> open = attemptMapper.listOpenByGroup(group.getPaymentGroupId());
        if (open == null || open.isEmpty()) transitionGroup(group, "FROZEN", "EXPIRED", null);
    }

    private void transitionGroup(CheckoutPaymentGroupVO group, String expected, String next, String attemptId) {
        var state = new com.mall4j.cloud.api.order.dto.CheckoutPaymentGroupStateDTO();
        state.setPaymentGroupId(group.getPaymentGroupId());
        state.setUserId(group.getUserId());
        state.setExpectedStatus(expected);
        state.setNextStatus(next);
        state.setPaymentAttemptId(attemptId);
        orderFeignClient.transitionCheckoutPaymentGroup(state);
    }
}
