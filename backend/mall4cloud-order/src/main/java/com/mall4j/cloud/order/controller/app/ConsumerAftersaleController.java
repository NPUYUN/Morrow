package com.mall4j.cloud.order.controller.app;

import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.order.dto.app.AftersaleApplyRequest;
import com.mall4j.cloud.order.dto.app.ReasonInput;
import com.mall4j.cloud.order.dto.app.ReturnSubmitRequest;
import com.mall4j.cloud.order.service.ConsumerAftersaleService;
import com.mall4j.cloud.order.vo.app.AftersaleEligibilityVO;
import com.mall4j.cloud.order.vo.app.AftersalePageVO;
import com.mall4j.cloud.order.vo.app.AftersaleVO;
import io.swagger.v3.oas.annotations.Operation;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/a")
public class ConsumerAftersaleController {
    private final ConsumerAftersaleService service;

    public ConsumerAftersaleController(ConsumerAftersaleService service) { this.service = service; }

    @PostMapping("/aftersales")
    @Operation(summary = "申请部分或全额售后")
    public ServerResponseEntity<AftersaleVO> apply(
            @RequestBody AftersaleApplyRequest request,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey) {
        return ServerResponseEntity.success(service.apply(AuthUserContext.get(), request, idempotencyKey));
    }

    @GetMapping("/aftersales/page")
    @Operation(summary = "本人售后分页")
    public ServerResponseEntity<AftersalePageVO> page(
            @RequestParam(value = "pageNum", required = false) Integer pageNum,
            @RequestParam(value = "pageSize", required = false) Integer pageSize,
            @RequestParam(value = "status", required = false) String status) {
        return ServerResponseEntity.success(service.page(AuthUserContext.get(), pageNum, pageSize, status));
    }

    @GetMapping("/aftersales/{aftersaleId}")
    @Operation(summary = "本人售后详情与进度")
    public ServerResponseEntity<AftersaleVO> detail(@PathVariable("aftersaleId") String aftersaleId) {
        return ServerResponseEntity.success(service.detail(AuthUserContext.get(), aftersaleId));
    }

    @PostMapping("/aftersales/{aftersaleId}/cancel")
    @Operation(summary = "撤销未进入退款处理的售后申请")
    public ServerResponseEntity<AftersaleVO> cancel(
            @PathVariable("aftersaleId") String aftersaleId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody ReasonInput request) {
        return ServerResponseEntity.success(service.cancel(AuthUserContext.get(), aftersaleId, idempotencyKey, request));
    }

    @PostMapping("/aftersales/{aftersaleId}/return")
    @Operation(summary = "提交自行寄回运单")
    public ServerResponseEntity<AftersaleVO> submitReturn(
            @PathVariable("aftersaleId") String aftersaleId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody ReturnSubmitRequest request) {
        return ServerResponseEntity.success(service.submitReturn(AuthUserContext.get(), aftersaleId, request, idempotencyKey));
    }

    @GetMapping("/orders/{orderId}/aftersale-eligibility")
    @Operation(summary = "本人订单逐明细售后资格")
    public ServerResponseEntity<AftersaleEligibilityVO> eligibility(@PathVariable("orderId") String orderId) {
        return ServerResponseEntity.success(service.eligibility(AuthUserContext.get(), orderId));
    }
    @PostMapping("/aftersales/{aftersaleId}/platform-review")
    public ServerResponseEntity<AftersaleVO> platformReview(@PathVariable("aftersaleId") String aftersaleId,
            @RequestHeader(value="Idempotency-Key",required=false) String key,@RequestBody ReasonInput request) {
        return ServerResponseEntity.success(service.requestPlatform(AuthUserContext.get(),aftersaleId,key,request));
    }
}
