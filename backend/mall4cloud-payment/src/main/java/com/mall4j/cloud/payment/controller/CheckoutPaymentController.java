package com.mall4j.cloud.payment.controller;

import com.mall4j.cloud.common.response.ResponseEnum;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.payment.dto.CheckoutPaymentAttemptRequest;
import com.mall4j.cloud.payment.service.checkout.CheckoutPaymentAttemptService;
import com.mall4j.cloud.payment.service.checkout.CheckoutPaymentException;
import com.mall4j.cloud.payment.vo.CheckoutPaymentAttemptVO;
import com.mall4j.cloud.payment.vo.CheckoutPaymentGroupVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/a/payment")
@Tag(name = "app-支付组与支付尝试")
public class CheckoutPaymentController {
    @Autowired private CheckoutPaymentAttemptService paymentService;

    @GetMapping("/groups/{paymentGroupId}")
    @Operation(summary = "查询支付组与可用渠道")
    public ServerResponseEntity<CheckoutPaymentGroupVO> getGroup(@PathVariable String paymentGroupId) {
        return ServerResponseEntity.success(paymentService.getGroup(AuthUserContext.get().getUserId(), paymentGroupId));
    }

    @PostMapping("/groups/{paymentGroupId}/attempts")
    @Operation(summary = "幂等创建支付尝试")
    public ServerResponseEntity<CheckoutPaymentAttemptVO> createAttempt(
            @PathVariable String paymentGroupId,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody CheckoutPaymentAttemptRequest request) {
        return ServerResponseEntity.success(paymentService.create(AuthUserContext.get().getUserId(), paymentGroupId,
                idempotencyKey, request.getChannel()));
    }

    @GetMapping("/attempts/{attemptId}")
    @Operation(summary = "查询支付尝试，UNKNOWN 可继续查询")
    public ServerResponseEntity<CheckoutPaymentAttemptVO> getAttempt(@PathVariable String attemptId) {
        return ServerResponseEntity.success(paymentService.getAttempt(AuthUserContext.get().getUserId(), attemptId));
    }

    @ExceptionHandler(CheckoutPaymentException.class)
    public ServerResponseEntity<Map<String, Object>> paymentError(CheckoutPaymentException ex) {
        ServerResponseEntity<Map<String, Object>> response = new ServerResponseEntity<>();
        response.setCode(ResponseEnum.SHOW_FAIL.value());
        response.setMsg(ex.getMessage());
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("reason", ex.getReason());
        data.putAll(ex.getDetails());
        response.setData(data);
        return response;
    }
}
