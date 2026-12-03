package com.mall4j.cloud.gateway;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import reactor.core.publisher.Mono;
import java.util.concurrent.atomic.AtomicBoolean;
import static org.junit.jupiter.api.Assertions.*;

class RejectPublicInsidePathFilterTest {
    private final RejectPublicInsidePathFilter filter = new RejectPublicInsidePathFilter(new ObjectMapper());

    @Test void gatewayNeverRoutesLocalSmsCodesIncludingEncodedAndLegacyPaths() {
        for (String path : new String[]{"/mall4cloud_auth/ua/local-test/sms/19900000001/id",
                "/mall4cloud_auth/local-test/sms/19900000001/id", "/mall4cloud_auth/ua/local%2Dtest/sms/a/b",
                "/mall4cloud_auth/ua/local-test;anything/sms/a/b", "/mall4cloud_payment/inside/events/payment"}) {
            var exchange = MockServerWebExchange.from(MockServerHttpRequest.get(path).build());
            AtomicBoolean forwarded = new AtomicBoolean();
            filter.filter(exchange, request -> { forwarded.set(true); return Mono.empty(); }).block();
            assertFalse(forwarded.get(), path);
            assertEquals(404, exchange.getResponse().getStatusCode().value(), path);
        }
    }

    @Test void ordinaryCaptchaAndLoginRoutesStillForward() {
        for (String path : new String[]{"/mall4cloud_auth/ua/sms", "/mall4cloud_auth/ua/login", "/mall4cloud_auth/ua/captcha/get"}) {
            AtomicBoolean forwarded = new AtomicBoolean();
            filter.filter(MockServerWebExchange.from(MockServerHttpRequest.post(path).build()), request -> {
                forwarded.set(true); return Mono.empty();
            }).block();
            assertTrue(forwarded.get());
        }
    }
}
