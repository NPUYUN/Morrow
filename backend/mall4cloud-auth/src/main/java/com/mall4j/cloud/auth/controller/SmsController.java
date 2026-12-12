package com.mall4j.cloud.auth.controller;

import com.mall4j.cloud.auth.dto.SmsSendRequest;
import com.mall4j.cloud.auth.dto.SmsSendResult;
import com.mall4j.cloud.auth.service.SmsCodeService;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/ua/sms")
@Tag(name = "短信验证码")
public class SmsController {
    private final SmsCodeService smsCodeService;

    public SmsController(SmsCodeService smsCodeService) { this.smsCodeService = smsCodeService; }

    @PostMapping
    public ServerResponseEntity<SmsSendResult> send(@RequestBody SmsSendRequest request, HttpServletRequest servletRequest,
                                                    HttpServletResponse response) {
        SmsCodeService.SendOutcome outcome = smsCodeService.send(request, trustedClientAddress(servletRequest));
        response.setHeader("X-Morrow-Sms-Mode", outcome.mode());
        return ServerResponseEntity.success(outcome.result());
    }

    /** Spring Cloud Gateway appends the peer address after any incoming X-Forwarded-For values. */
    static String trustedClientAddress(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        String remote = request.getRemoteAddr();
        boolean localProxy = "127.0.0.1".equals(remote) || "::1".equals(remote)
                || "0:0:0:0:0:0:0:1".equals(remote);
        if (localProxy && forwarded != null && !forwarded.isBlank()) {
            String[] chain = forwarded.split(",");
            String rightmost = chain[chain.length - 1].trim();
            if (isIpLiteral(rightmost)) return rightmost;
        }
        return isIpLiteral(remote) ? remote : "unknown";
    }

    private static boolean isIpLiteral(String value) {
        if (value == null || value.isBlank() || value.length() > 64) return false;
        if (value.indexOf(':') >= 0) return value.matches("^[0-9A-Fa-f:.%]+$");
        return value.matches("^(?:25[0-5]|2[0-4][0-9]|1?[0-9]{1,2})(?:\\.(?:25[0-5]|2[0-4][0-9]|1?[0-9]{1,2})){3}$");
    }
}
