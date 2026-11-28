package com.mall4j.cloud.order.controller.app;

import com.mall4j.cloud.common.response.ResponseEnum;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.api.order.vo.PaymentGroupFreezeVO;
import com.mall4j.cloud.order.dto.app.CheckoutQuoteRequest;
import com.mall4j.cloud.order.dto.app.CheckoutSubmitRequest;
import com.mall4j.cloud.order.dto.app.CheckoutReplacementQuoteRequest;
import com.mall4j.cloud.order.service.checkout.CheckoutReplacementService;
import com.mall4j.cloud.order.service.checkout.CheckoutException;
import com.mall4j.cloud.order.service.checkout.CheckoutService;
import com.mall4j.cloud.order.vo.app.CheckoutErrorData;
import com.mall4j.cloud.order.vo.app.CheckoutQuoteVO;
import com.mall4j.cloud.order.vo.app.CheckoutSubmissionStatusVO;
import com.mall4j.cloud.order.vo.app.CheckoutSubmitVO;
import com.mall4j.cloud.order.vo.app.CheckoutCancellationVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/a/checkout")
@Tag(name = "app-结算报价与提交")
public class CheckoutController {
    @Autowired private CheckoutService checkoutService;
    @Autowired private CheckoutReplacementService replacementService;

    @PostMapping("/quote")
    @Operation(summary = "创建五分钟结算报价")
    public ServerResponseEntity<CheckoutQuoteVO> quote(@Valid @RequestBody CheckoutQuoteRequest request) {
        return ServerResponseEntity.success(checkoutService.quote(AuthUserContext.get().getUserId(), request));
    }

    @PostMapping("/submit")
    @Operation(summary = "按报价令牌幂等提交订单")
    public ServerResponseEntity<CheckoutSubmitVO> submit(@RequestHeader("Idempotency-Key") String idempotencyKey,
                                                         @Valid @RequestBody CheckoutSubmitRequest request) {
        return ServerResponseEntity.success(checkoutService.submit(AuthUserContext.get().getUserId(), request.getQuoteId(), idempotencyKey));
    }

    @GetMapping("/submissions/{idempotencyKey}")
    @Operation(summary = "查询幂等提交结果")
    public ServerResponseEntity<CheckoutSubmissionStatusVO> submissionStatus(@PathVariable String idempotencyKey) {
        return ServerResponseEntity.success(checkoutService.submissionStatus(AuthUserContext.get().getUserId(), idempotencyKey));
    }

    @PostMapping("/payment-groups/{paymentGroupId}/replacement-quote")
    @Operation(summary = "改地址前冻结并核验旧支付组，创建剩余订单报价")
    public ServerResponseEntity<CheckoutQuoteVO> replacementQuote(@PathVariable String paymentGroupId,
                                                                  @Valid @RequestBody CheckoutReplacementQuoteRequest request) {
        return ServerResponseEntity.success(replacementService.replacementQuote(
                AuthUserContext.get().getUserId(), paymentGroupId, request));
    }

    @PutMapping("/orders/{orderId}/cancel")
    @Operation(summary = "冻结并核验共享支付组后取消子订单，重组剩余订单")
    public ServerResponseEntity<CheckoutCancellationVO> cancel(@PathVariable Long orderId) {
        return ServerResponseEntity.success(replacementService.cancelAndRecompose(AuthUserContext.get().getUserId(), orderId));
    }

    @PostMapping("/payment-groups/{paymentGroupId}/replacement-abort")
    @Operation(summary = "用户放弃改址时，核验未付后恢复原支付组")
    public ServerResponseEntity<PaymentGroupFreezeVO> abortReplacement(@PathVariable String paymentGroupId) {
        var result = replacementService.resumeReplacement(AuthUserContext.get().getUserId(), paymentGroupId);
        return ServerResponseEntity.success(result);
    }

    @ExceptionHandler(CheckoutException.class)
    public ServerResponseEntity<CheckoutErrorData> checkoutError(CheckoutException ex) {
        ServerResponseEntity<CheckoutErrorData> response = new ServerResponseEntity<>();
        response.setCode(ResponseEnum.SHOW_FAIL.value());
        response.setMsg(ex.getMessage());
        response.setData(ex.getData());
        return response;
    }
}
