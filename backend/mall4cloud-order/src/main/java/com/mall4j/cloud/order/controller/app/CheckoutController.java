package com.mall4j.cloud.order.controller.app;

import com.mall4j.cloud.common.response.ResponseEnum;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.api.order.vo.PaymentGroupFreezeVO;
import com.mall4j.cloud.order.dto.app.CheckoutQuoteRequest;
import com.mall4j.cloud.order.dto.app.BuyNowQuoteRequest;
import com.mall4j.cloud.order.dto.app.CheckoutSubmitRequest;
import com.mall4j.cloud.order.dto.app.CheckoutReplacementQuoteRequest;
import com.mall4j.cloud.order.service.checkout.CheckoutReplacementService;
import com.mall4j.cloud.order.service.checkout.CheckoutException;
import com.mall4j.cloud.order.service.checkout.CheckoutRequestValidation;
import com.mall4j.cloud.order.service.checkout.CheckoutPublicErrorCode;
import com.mall4j.cloud.order.service.checkout.CheckoutService;
import com.mall4j.cloud.order.vo.app.CheckoutErrorData;
import com.mall4j.cloud.order.vo.app.CheckoutQuoteVO;
import com.mall4j.cloud.order.vo.app.CheckoutSubmissionStatusVO;
import com.mall4j.cloud.order.vo.app.CheckoutSubmitVO;
import com.mall4j.cloud.order.vo.app.CheckoutQuoteRecoveryVO;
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
    @Autowired private com.mall4j.cloud.order.service.checkout.RequoteIntentService requoteIntents;

    @PostMapping("/quote")
    @Operation(summary = "创建五分钟结算报价")
    public ServerResponseEntity<CheckoutQuoteVO> quote(@Valid @RequestBody CheckoutQuoteRequest request) {
        CheckoutRequestValidation.rejectUnknownFields(request);
        return ServerResponseEntity.success(checkoutService.quote(AuthUserContext.get().getUserId(), request));
    }

    @PostMapping("/buy-now/quote")
    @Operation(summary = "创建五分钟直购报价（本地扩展提案）")
    public ServerResponseEntity<CheckoutQuoteVO> buyNowQuote(@RequestBody BuyNowQuoteRequest request) {
        CheckoutRequestValidation.rejectUnknownFields(request);
        CheckoutRequestValidation.validateBuyNow(request);
        return ServerResponseEntity.success(checkoutService.buyNowQuote(AuthUserContext.get().getUserId(), request));
    }

    @GetMapping("/quotes/{quoteId}")
    @Operation(summary = "按报价恢复提交状态")
    public ServerResponseEntity<CheckoutQuoteRecoveryVO> quoteRecovery(@PathVariable String quoteId) {
        return ServerResponseEntity.success(checkoutService.quoteRecovery(AuthUserContext.get().getUserId(), quoteId));
    }

    @PostMapping("/requote")
    @Operation(summary = "关闭旧支付组后为剩余子订单报价")
    public ServerResponseEntity<CheckoutQuoteVO> requote(@Valid @RequestBody CheckoutReplacementQuoteRequest request,@RequestHeader(value="Idempotency-Key",required=false) String key) {
        CheckoutRequestValidation.rejectUnknownFields(request);
        return ServerResponseEntity.success(requoteIntents.quote(AuthUserContext.get().getUserId(),request.getPaymentGroupId(),request,key,true));
    }

    @PostMapping("/submit")
    @Operation(summary = "按报价令牌幂等提交订单")
    public ServerResponseEntity<CheckoutSubmitVO> submit(@RequestHeader("Idempotency-Key") String idempotencyKey,
                                                         @Valid @RequestBody CheckoutSubmitRequest request) {
        CheckoutRequestValidation.rejectUnknownFields(request);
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
                                                                  @Valid @RequestBody CheckoutReplacementQuoteRequest request,@RequestHeader(value="Idempotency-Key",required=false) String key) {
        CheckoutRequestValidation.rejectUnknownFields(request);
        return ServerResponseEntity.success(requoteIntents.quote(AuthUserContext.get().getUserId(),paymentGroupId,request,key,false));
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
    public ServerResponseEntity<?> checkoutError(CheckoutException ex) {
        String code = CheckoutPublicErrorCode.normalize(ex.getReason());
        ServerResponseEntity<Object> response = new ServerResponseEntity<>();
        response.setCode(code);
        response.setMsg(ex.getMessage());
        CheckoutErrorData source = ex.getData();
        var fieldErrors = CheckoutPublicErrorCode.fieldErrors(source);
        response.setData(fieldErrors.isEmpty() ? new CheckoutErrorData(code, source.skuId(), source.requestedCount(),
                source.availableStock(), source.latestQuote(), source.details()) : fieldErrors);
        return response;
    }
}
