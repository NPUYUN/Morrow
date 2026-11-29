package com.mall4j.cloud.payment.service.checkout;

import com.mall4j.cloud.api.order.dto.CheckoutPaymentGroupStateDTO;
import com.mall4j.cloud.api.order.feign.OrderFeignClient;
import com.mall4j.cloud.api.order.vo.CheckoutPaymentGroupVO;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.payment.bo.PayInfoResultBO;
import com.mall4j.cloud.payment.mapper.CheckoutPaymentAttemptMapper;
import com.mall4j.cloud.payment.model.CheckoutPaymentAttempt;
import com.mall4j.cloud.payment.service.PayInfoService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import io.seata.spring.annotation.GlobalTransactional;

import java.util.Date;

@Service
public class CheckoutPaymentSettlementService {
    @Autowired private CheckoutPaymentAttemptMapper attemptMapper;
    @Autowired private OrderFeignClient orderFeignClient;
    @Autowired private PayInfoService payInfoService;
    @Autowired private CheckoutExceptionalRefundService exceptionalRefundService;

    @GlobalTransactional(name = "morrow-payment-settlement", rollbackFor = Exception.class)
    @Transactional(rollbackFor = Exception.class)
    public void apply(CheckoutPaymentAttempt attempt, PaymentProviderResult result) {
        if (result == null || result.status() == null) result = new PaymentProviderResult("UNKNOWN", null, null, null, null, "支付结果缺失");
        String newStatus = result.status();
        if ("SUCCEEDED".equals(newStatus)) {
            if (!"CNY".equals(result.currency()) || result.amount() == null
                    || !result.amount().equals(attempt.getPayableFee()) || result.providerTradeNo() == null
                    || result.providerTradeNo().isBlank() || result.paidAt() == null) {
                newStatus = "UNKNOWN";
                result = new PaymentProviderResult("UNKNOWN", result.currency(), result.amount(),
                        result.providerTradeNo(), result.paidAt(), "支付渠道金额或币种与订单不符，需人工核验");
            }
        }
        if ("SUCCEEDED".equals(newStatus)) {
            ServerResponseEntity<CheckoutPaymentGroupVO> groupResult = orderFeignClient.getCheckoutPaymentGroup(attempt.getPaymentGroupId());
            if (groupResult == null || !groupResult.isSuccess() || groupResult.getData() == null) {
                throw new CheckoutPaymentException("PAYMENT_GROUP_NOT_FOUND", "支付组不存在或无法核验");
            }
            CheckoutPaymentGroupVO group = groupResult.getData();
            if ("PAID".equals(group.getStatus()) && attempt.getAttemptId().equals(group.getSettlementAttemptId())) {
                markAttemptPaidIfNeeded(attempt, result);
                PayInfoResultBO payInfoResult = new PayInfoResultBO();
                payInfoResult.setPayId(attempt.getPayId());
                payInfoResult.setBizPayNo(result.providerTradeNo());
                payInfoResult.setPayAmount(result.amount());
                payInfoResult.setCallbackContent("server-verified:" + attempt.getAttemptId());
                payInfoService.paySuccess(payInfoResult, group.getOrderIds());
                return;
            }
            if (!"OPEN".equals(group.getStatus()) && !"FROZEN".equals(group.getStatus())) {
                exceptionalRefundService.refundLatePayment(attempt);
                markAttemptPaidIfNeeded(attempt, result);
                return;
            }
            CheckoutPaymentGroupStateDTO transition = new CheckoutPaymentGroupStateDTO();
            transition.setPaymentGroupId(group.getPaymentGroupId());
            transition.setUserId(group.getUserId());
            transition.setExpectedStatus(group.getStatus());
            transition.setNextStatus("PAID");
            transition.setPaymentAttemptId(attempt.getAttemptId());
            ServerResponseEntity<CheckoutPaymentGroupVO> transitioned = orderFeignClient.transitionCheckoutPaymentGroup(transition);
            if (transitioned == null || !transitioned.isSuccess() || transitioned.getData() == null
                    || !"PAID".equals(transitioned.getData().getStatus())
                    || !attempt.getAttemptId().equals(transitioned.getData().getSettlementAttemptId())) {
                ServerResponseEntity<CheckoutPaymentGroupVO> latestResult = orderFeignClient.getCheckoutPaymentGroup(attempt.getPaymentGroupId());
                CheckoutPaymentGroupVO latest = latestResult == null ? null : latestResult.getData();
                if (latest != null && "PAID".equals(latest.getStatus())
                        && attempt.getAttemptId().equals(latest.getSettlementAttemptId())) {
                    markAttemptPaidIfNeeded(attempt, result);
                    PayInfoResultBO replay = new PayInfoResultBO();
                    replay.setPayId(attempt.getPayId());
                    replay.setBizPayNo(result.providerTradeNo());
                    replay.setPayAmount(result.amount());
                    replay.setCallbackContent("server-verified:" + attempt.getAttemptId());
                    payInfoService.paySuccess(replay, latest.getOrderIds());
                    return;
                }
                exceptionalRefundService.refundLatePayment(attempt);
                markAttemptPaidIfNeeded(attempt, result);
                return;
            }
            markAttemptPaidIfNeeded(attempt, result);
            PayInfoResultBO payInfoResult = new PayInfoResultBO();
            payInfoResult.setPayId(attempt.getPayId());
            payInfoResult.setBizPayNo(result.providerTradeNo());
            payInfoResult.setPayAmount(result.amount());
            payInfoResult.setCallbackContent("server-verified:" + attempt.getAttemptId());
            payInfoService.paySuccess(payInfoResult, group.getOrderIds());
            return;
        }

        String oldStatus = attempt.getStatus();
        if ("SUCCEEDED".equals(oldStatus)) return;
        if (newStatus.equals(oldStatus)) return;
        attemptMapper.updateStatus(attempt.getAttemptId(), oldStatus, newStatus, result.providerTradeNo(),
                result.amount(), result.paidAt() == null ? null : result.paidAt().getTime(), result.failureReason());
    }

    private void markAttemptPaidIfNeeded(CheckoutPaymentAttempt attempt, PaymentProviderResult result) {
        if ("SUCCEEDED".equals(attempt.getStatus())) return;
        int changed = attemptMapper.updateStatus(attempt.getAttemptId(), attempt.getStatus(), "SUCCEEDED", result.providerTradeNo(),
                result.amount(), result.paidAt() == null ? new Date().getTime() : result.paidAt().getTime(), null);
        if (changed == 0) {
            CheckoutPaymentAttempt stored = attemptMapper.getById(attempt.getAttemptId(), attempt.getUserId());
            if (stored == null || !"SUCCEEDED".equals(stored.getStatus())) {
                throw new CheckoutPaymentException("PAYMENT_RESULT_CONFLICT", "支付尝试状态已变化，请重新查询渠道结果");
            }
        }
    }
}
