package com.mall4j.cloud.payment.controller;

import com.mall4j.cloud.api.order.dto.AftersaleRefundCreateDTO;
import com.mall4j.cloud.api.order.vo.AftersaleRefundVO;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.payment.service.checkout.AftersaleRefundService;
import com.mall4j.cloud.payment.service.checkout.CheckoutPaymentException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/** All routes are behind AuthFilter's Feign inside-secret and peer-IP checks. */
@RestController
@RequestMapping("/feign/insider/aftersale-refunds")
public class AftersaleRefundFeignController {
    @Autowired private AftersaleRefundService service;

    @PostMapping
    public ServerResponseEntity<AftersaleRefundVO> createOrRecover(@RequestBody AftersaleRefundCreateDTO request) {
        if (request == null) throw new CheckoutPaymentException("INVALID_REQUEST", "退款请求不能为空");
        return ServerResponseEntity.success(service.createOrRecover(request.businessKey(), request.authorizationId()));
    }

    @GetMapping("/by-business-key")
    public ServerResponseEntity<AftersaleRefundVO> getByBusinessKey(@RequestParam String businessKey) {
        return ServerResponseEntity.success(service.getByBusinessKey(businessKey));
    }

    @GetMapping("/{refundId}")
    public ServerResponseEntity<AftersaleRefundVO> getByRefundId(@PathVariable String refundId) {
        return ServerResponseEntity.success(service.getInternal(refundId));
    }

    @ExceptionHandler(CheckoutPaymentException.class)
    public ServerResponseEntity<Map<String, Object>> paymentError(CheckoutPaymentException ex) {
        ServerResponseEntity<Map<String, Object>> response = new ServerResponseEntity<>();
        response.setCode(ex.getReason());
        response.setMsg(ex.getMessage());
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("reason", ex.getReason());
        data.putAll(ex.getDetails());
        response.setData(data);
        return response;
    }
}
