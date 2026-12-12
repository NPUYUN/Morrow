package com.mall4j.cloud.payment.controller;

import com.mall4j.cloud.api.order.vo.PaymentGroupFreezeVO;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.payment.service.checkout.CheckoutPaymentAttemptService;
import com.mall4j.cloud.payment.service.checkout.CheckoutPaymentException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping({"/feign/checkout/payment-groups","/feign/insider/checkout/payment-groups"})
public class CheckoutPaymentFeignController {
    @Autowired private CheckoutPaymentAttemptService paymentService;

    @GetMapping("/{paymentGroupId}/unresolved-refunds")
    public ServerResponseEntity<Boolean> unresolvedRefunds(@PathVariable String paymentGroupId,@RequestParam Long userId) {
        try { return ServerResponseEntity.success(paymentService.hasUnresolvedRefunds(userId,paymentGroupId)); }
        catch (CheckoutPaymentException ex) { return ServerResponseEntity.showFailMsg(ex.getMessage()); }
    }

    @PostMapping("/{paymentGroupId}/fence-orphan")
    public ServerResponseEntity<PaymentGroupFreezeVO> fenceOrphan(@PathVariable String paymentGroupId,@RequestParam Long userId){return ServerResponseEntity.success(paymentService.fenceOrphan(userId,paymentGroupId));}
    @PostMapping("/{paymentGroupId}/freeze")
    public ServerResponseEntity<PaymentGroupFreezeVO> freeze(@PathVariable String paymentGroupId,
                                                              @RequestParam Long userId) {
        try {
            return ServerResponseEntity.success(paymentService.freezeAndVerify(userId, paymentGroupId));
        } catch (CheckoutPaymentException ex) {
            return ServerResponseEntity.showFailMsg(ex.getMessage());
        }
    }

    @PostMapping("/{paymentGroupId}/resume")
    public ServerResponseEntity<PaymentGroupFreezeVO> resume(@PathVariable String paymentGroupId,
                                                              @RequestParam Long userId) {
        try {
            return ServerResponseEntity.success(paymentService.resumeIfUnpaid(userId, paymentGroupId));
        } catch (CheckoutPaymentException ex) {
            return ServerResponseEntity.showFailMsg(ex.getMessage());
        }
    }
}
