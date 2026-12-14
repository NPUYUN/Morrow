package com.mall4j.cloud.payment.controller;

import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.payment.dto.AftersaleRefundRetryRequest;
import com.mall4j.cloud.payment.service.checkout.AftersaleRefundService;
import com.mall4j.cloud.payment.service.checkout.CheckoutPaymentException;
import com.mall4j.cloud.payment.service.checkout.CheckoutPaymentPublicErrorCode;
import com.mall4j.cloud.payment.service.checkout.CheckoutPaymentRequestValidation;
import com.mall4j.cloud.api.order.vo.AftersaleRefundVO;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import jakarta.validation.Valid;
import java.util.LinkedHashMap;
import java.util.Map;

@RestController
public class AftersaleRefundController {
    @Autowired private AftersaleRefundService service;

    /** AFTER-009: own refund only; foreign identifiers are indistinguishable from missing identifiers. */
    @GetMapping("/a/refunds/{refundId}")
    public ServerResponseEntity<AftersaleRefundVO> getMine(@PathVariable String refundId) {
        return ServerResponseEntity.success(service.getMine(AuthUserContext.get(), refundId));
    }

    /** Additive management read: exact aftersale:read grant and persisted shop ownership. */
    @GetMapping("/m/refunds/{refundId}")
    public ServerResponseEntity<AftersaleRefundVO> getMerchant(@PathVariable String refundId) {
        return ServerResponseEntity.success(service.getMerchant(AuthUserContext.get(), refundId));
    }

    /** M-AFTER-05: AuthFilter enforces merchant sysType and the registered refund:retry permission. */
    @PostMapping("/m/refunds/{refundId}/retry")
    public ServerResponseEntity<AftersaleRefundVO> retry(
            @PathVariable String refundId,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody AftersaleRefundRetryRequest request) {
        CheckoutPaymentRequestValidation.rejectUnknownFields(request);
        return ServerResponseEntity.success(service.retry(AuthUserContext.get(), refundId,
                request.getVersion(), idempotencyKey));
    }

    @ExceptionHandler(CheckoutPaymentException.class)
    public ServerResponseEntity<?> paymentError(CheckoutPaymentException ex) {
        String code = CheckoutPaymentPublicErrorCode.normalize(ex.getReason());
        ServerResponseEntity<Object> response = new ServerResponseEntity<>();
        response.setCode(code);
        response.setMsg(ex.getMessage());
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("reason", code);
        data.putAll(ex.getDetails());
        response.setData(data);
        return response;
    }
}
