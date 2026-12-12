package com.mall4j.cloud.payment.controller;

import com.mall4j.cloud.common.response.ResponseEnum;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.payment.dto.CheckoutPaymentAttemptRequest;
import com.mall4j.cloud.payment.dto.CheckoutPaymentGroupCloseRequest;
import com.mall4j.cloud.payment.service.checkout.CheckoutPaymentAttemptService;
import com.mall4j.cloud.payment.service.checkout.CheckoutPaymentException;
import com.mall4j.cloud.payment.service.checkout.CheckoutPaymentRequestValidation;
import com.mall4j.cloud.payment.service.checkout.CheckoutPaymentPublicErrorCode;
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
        CheckoutPaymentRequestValidation.rejectUnknownFields(request);
        return ServerResponseEntity.success(paymentService.create(AuthUserContext.get().getUserId(), paymentGroupId,
                idempotencyKey, request.getChannel(), request.getPaymentPassword()));
    }

    @PostMapping("/groups/{paymentGroupId}/close")
    @Operation(summary = "冻结支付组并核验全部支付尝试")
    public ServerResponseEntity<com.mall4j.cloud.payment.vo.CheckoutPaymentGroupCloseVO> closeGroup(
            @PathVariable String paymentGroupId,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody CheckoutPaymentGroupCloseRequest request) {
        CheckoutPaymentRequestValidation.rejectUnknownFields(request);
        return ServerResponseEntity.success(paymentService.close(AuthUserContext.get().getUserId(), paymentGroupId,
                idempotencyKey, request));
    }

    @GetMapping("/attempts/{attemptId}")
    @Operation(summary = "查询支付尝试，UNKNOWN 可继续查询")
    public ServerResponseEntity<CheckoutPaymentAttemptVO> getAttempt(@PathVariable String attemptId) {
        return ServerResponseEntity.success(paymentService.getAttempt(AuthUserContext.get().getUserId(), attemptId));
    }

    @ExceptionHandler(CheckoutPaymentException.class)
    public ServerResponseEntity<?> paymentError(CheckoutPaymentException ex) {
        String code = CheckoutPaymentPublicErrorCode.normalize(ex.getReason());
        ServerResponseEntity<Object> response = new ServerResponseEntity<>();
        response.setCode(code);
        response.setMsg(ex.getMessage());
        if ("VALIDATION_FAILED".equals(code) && ex.getDetails().get("unknownFields") instanceof java.util.List<?> fields) {
            response.setData(fields.stream().filter(String.class::isInstance).map(String.class::cast)
                    .map(name -> name + ":不支持此请求字段").toList());
            return response;
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("reason", code);
        data.putAll(ex.getDetails());
        response.setData(data);
        return response;
    }
}
