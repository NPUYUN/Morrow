package com.mall4j.cloud.payment.service.checkout;

import com.mall4j.cloud.api.order.feign.OrderFeignClient;
import com.mall4j.cloud.api.order.vo.CheckoutPaymentGroupVO;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.payment.dto.PayInfoDTO;
import com.mall4j.cloud.payment.mapper.CheckoutPaymentAttemptMapper;
import com.mall4j.cloud.payment.model.CheckoutPaymentAttempt;
import com.mall4j.cloud.payment.service.PayInfoService;
import com.mall4j.cloud.payment.vo.CheckoutPaymentAttemptVO;
import com.mall4j.cloud.payment.vo.CheckoutPaymentGroupVO.Channel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;

@Service
public class CheckoutPaymentAttemptService {
    @Autowired private CheckoutPaymentAttemptMapper attemptMapper;
    @Autowired private OrderFeignClient orderFeignClient;
    @Autowired private PayInfoService payInfoService;
    @Autowired private PaymentAdapter paymentAdapter;
    @Autowired private CheckoutPaymentSettlementService settlementService;

    public com.mall4j.cloud.payment.vo.CheckoutPaymentGroupVO getGroup(Long userId, String groupId) {
        CheckoutPaymentGroupVO group = loadGroup(groupId);
        requireOwner(group, userId);
        String status = group.getStatus();
        Instant expiresAt = group.getExpiresAtEpochMs() == null ? Instant.EPOCH : Instant.ofEpochMilli(group.getExpiresAtEpochMs());
        if ("OPEN".equals(status) && expiresAt.isBefore(Instant.now())) status = "EXPIRED";
        List<Channel> channels = List.of(
                new Channel("ALIPAY", false, "SANDBOX", "官方支付宝沙箱适配器尚未配置"),
                new Channel("WECHAT", false, "SANDBOX", "官方微信支付沙箱适配器尚未配置"),
                new Channel("PAYPAL", false, "SANDBOX", "官方 PayPal 沙箱适配器尚未配置"),
                new Channel("BALANCE", false, "TEST", "余额账户与支付密码能力尚未接入"),
                new Channel("TEST", paymentAdapter.enabled(), paymentAdapter.mode(), paymentAdapter.enabled() ? null : "仅显式配置测试适配器后可用")
        );
        return new com.mall4j.cloud.payment.vo.CheckoutPaymentGroupVO(groupId, status, group.getPayableFee(), "CNY",
                expiresAt, Instant.now(), channels);
    }

    @Transactional(rollbackFor = Exception.class)
    public CheckoutPaymentAttemptVO create(Long userId, String groupId, String idempotencyKey, String rawChannel) {
        if (idempotencyKey == null || idempotencyKey.length() < 16 || idempotencyKey.length() > 128) {
            throw new CheckoutPaymentException("IDEMPOTENCY_KEY_REQUIRED", "请提供有效的 Idempotency-Key");
        }
        String channel = rawChannel == null ? "" : rawChannel.trim().toUpperCase(Locale.ROOT);
        String digest = sha256(groupId + "|" + channel);
        CheckoutPaymentAttempt existing = attemptMapper.getByKey(userId, idempotencyKey);
        if (existing != null) {
            if (!digest.equals(existing.getRequestDigest())) throw new CheckoutPaymentException("IDEMPOTENCY_CONFLICT", "该 Idempotency-Key 已用于不同的支付请求");
            return toView(existing);
        }
        CheckoutPaymentGroupVO group = loadGroup(groupId);
        requireOwner(group, userId);
        if (!"OPEN".equals(group.getStatus()) || group.getExpiresAtEpochMs() == null || group.getExpiresAtEpochMs() <= Instant.now().toEpochMilli()) {
            throw new CheckoutPaymentException("PAYMENT_GROUP_CLOSED", "支付组已关闭或超过支付截止时间");
        }
        if (group.getPayableFee() == null || group.getPayableFee() < 0) {
            throw new CheckoutPaymentException("PAYMENT_CURRENCY_UNSUPPORTED", "支付组金额或币种无效");
        }
        if (!"TEST".equals(channel) || !paymentAdapter.enabled()) {
            throw new CheckoutPaymentException("PAYMENT_CHANNEL_UNAVAILABLE", "该支付渠道尚未配置可用的官方沙箱；当前仅支持明确标记的 TEST 适配器");
        }
        if (attemptMapper.countOpenByGroup(groupId) > 0) {
            throw new CheckoutPaymentException("PAYMENT_ATTEMPT_IN_PROGRESS", "已有支付尝试处理中或结果未知，请先查询该尝试");
        }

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
        attempt.setRequestDigest(digest);
        attempt.setChannel(channel);
        attempt.setPayId(payInfo.getPayId());
        attempt.setPayableFee(group.getPayableFee());
        attempt.setCurrency("CNY");
        attempt.setStatus("PENDING");
        attempt.setExpiresAtEpochMs(group.getExpiresAtEpochMs());
        if (attemptMapper.insertIgnore(attempt) == 0) {
            CheckoutPaymentAttempt raced = attemptMapper.getByKey(userId, idempotencyKey);
            if (raced == null || !digest.equals(raced.getRequestDigest())) throw new CheckoutPaymentException("IDEMPOTENCY_CONFLICT", "该 Idempotency-Key 已用于不同的支付请求");
            // Roll back the just-created legacy pay_info row on the losing concurrent insert.
            // The client can retry the same key and then read the committed winning attempt.
            throw new CheckoutPaymentException("PAYMENT_ATTEMPT_IN_PROGRESS", "同一支付请求正在创建，请使用原 Idempotency-Key 重试或查询");
        }

        PaymentProviderResult created = paymentAdapter.create(attempt);
        if (!"PENDING".equals(created.status()) && !"PROCESSING".equals(created.status()) && !"UNKNOWN".equals(created.status())) {
            settlementService.apply(attempt, created);
        }
        CheckoutPaymentAttempt stored = attemptMapper.getById(attempt.getAttemptId(), userId);
        return toView(stored == null ? attempt : stored);
    }

    public CheckoutPaymentAttemptVO getAttempt(Long userId, String attemptId) {
        CheckoutPaymentAttempt attempt = attemptMapper.getById(attemptId, userId);
        if (attempt == null) throw new CheckoutPaymentException("PAYMENT_ATTEMPT_NOT_FOUND", "支付尝试不存在或不属于当前用户");
        if (Set.of("PENDING", "PROCESSING", "UNKNOWN").contains(attempt.getStatus())) {
            PaymentProviderResult result;
            try { result = paymentAdapter.query(attempt); }
            catch (RuntimeException ex) { result = new PaymentProviderResult("UNKNOWN", null, null, null, null, "渠道查询暂不可用，请继续查询"); }
            settlementService.apply(attempt, result);
            attempt = attemptMapper.getById(attemptId, userId);
        }
        return toView(attempt);
    }

    public com.mall4j.cloud.api.order.vo.PaymentGroupFreezeVO freezeAndVerify(Long userId, String groupId) {
        CheckoutPaymentGroupVO group = loadGroup(groupId);
        requireOwner(group, userId);
        if ("PAID".equals(group.getStatus())) return freezeResult(groupId, "PAID");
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
        if (!"FROZEN".equals(group.getStatus())) return freezeResult(groupId, "UNKNOWN");

        boolean unknown = false;
        for (CheckoutPaymentAttempt attempt : attemptMapper.listOpenByGroup(groupId)) {
            PaymentProviderResult result;
            try { result = paymentAdapter.close(attempt); }
            catch (RuntimeException ex) { result = new PaymentProviderResult("UNKNOWN", null, null, null, null, "渠道关单结果未知"); }
            try { settlementService.apply(attempt, result); }
            catch (CheckoutPaymentException ex) { unknown = true; continue; }
            CheckoutPaymentAttempt refreshed = attemptMapper.getById(attempt.getAttemptId(), userId);
            if (refreshed != null && "SUCCEEDED".equals(refreshed.getStatus())) return freezeResult(groupId, "PAID");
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
        return new CheckoutPaymentAttemptVO(attempt.getAttemptId(), attempt.getPaymentGroupId(), attempt.getStatus(),
                attempt.getProviderTradeNo(), attempt.getPaidFee(), attempt.getPaidAtEpochMs() == null ? null : Instant.ofEpochMilli(attempt.getPaidAtEpochMs()),
                attempt.getFailureReason(), null, attempt.getExpiresAtEpochMs() == null ? null : Instant.ofEpochMilli(attempt.getExpiresAtEpochMs()));
    }

    private String sha256(String value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8))); }
        catch (Exception ex) { throw new IllegalStateException(ex); }
    }
}
