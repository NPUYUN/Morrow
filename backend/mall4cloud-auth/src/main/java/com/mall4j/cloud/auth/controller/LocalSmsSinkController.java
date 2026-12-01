package com.mall4j.cloud.auth.controller;

import com.mall4j.cloud.auth.service.sms.TestSinkSmsSender;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;

/** Local verification aid. Disabled by default, not routed by the gateway, and loopback-only. */
@RestController
@RequestMapping("/ua/local-test/sms")
@ConditionalOnProperty(name = "morrow.auth.sms.test-sink.enabled", havingValue = "true")
public class LocalSmsSinkController {
    private final TestSinkSmsSender sender;

    public LocalSmsSinkController(TestSinkSmsSender sender) { this.sender = sender; }

    @GetMapping("/{phone}/{requestId}")
    public Map<String, String> read(@PathVariable String phone, @PathVariable String requestId,
                                    HttpServletRequest request) {
        if (!isLoopback(request.getRemoteAddr()) || request.getHeader("Forwarded") != null
                || java.util.Collections.list(request.getHeaderNames()).stream()
                    .anyMatch(name -> name.toLowerCase(java.util.Locale.ROOT).startsWith("x-forwarded-")))
            throw ApiV1Exception.rejected("NOT_FOUND");
        TestSinkSmsSender.TestMessage message = sender.get(phone, requestId);
        if (message == null) throw ApiV1Exception.rejected("NOT_FOUND");
        return Map.of("mode", "TEST_SINK_NO_DELIVERY", "code", message.code());
    }

    private boolean isLoopback(String address) {
        return address != null && (address.equals("127.0.0.1") || address.startsWith("127.")
                || address.equals("::1") || address.equals("0:0:0:0:0:0:0:1"));
    }
}
