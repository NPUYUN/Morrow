package com.mall4j.cloud.payment.controller;

import io.swagger.v3.oas.annotations.Operation;
import org.springframework.http.ResponseEntity;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import io.swagger.v3.oas.annotations.Hidden;

/**
 * @author FrozenWatermelon
 */
@Hidden
@RestController
@RequestMapping("/feign/internal/pay-notice")
public class PayNoticeController {

    /**
     * 支付异步回调
     */
    @PostMapping("/order")
    @Operation(summary = "已停用的旧支付通知入口")
    public ResponseEntity<String> submit(@RequestParam Long payId) {
        return ResponseEntity.status(HttpStatus.GONE)
                .body("旧支付通知不再受理；支付状态必须由支付服务端查询并核验");
    }
}
