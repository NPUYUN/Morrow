package com.mall4j.cloud.gateway;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.reactive.resource.NoResourceFoundException;
import org.springframework.web.server.ResponseStatusException;

import java.net.ConnectException;

import static org.junit.jupiter.api.Assertions.*;

class ApiV1GatewayExceptionHandlerTest {
    private final ObjectMapper json = new ObjectMapper();
    private final ApiV1GatewayExceptionHandler handler = new ApiV1GatewayExceptionHandler(json);

    @Test void actualReactiveMissingRouteIs404AndRejected() throws Exception {
        assertFailure(new NoResourceFoundException("/missing"), 404, "NOT_FOUND", "REJECTED", false);
    }

    @Test void wrappedMissingRoutePreservesExplicit404() throws Exception {
        assertFailure(new RuntimeException(new NoResourceFoundException("/missing")), 404, "NOT_FOUND", "REJECTED", false);
    }

    @Test void business500IsNeverRewrittenAsMissingRouteOrSuccess() throws Exception {
        assertFailure(new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR), 500, "A00005", "UNKNOWN", true);
    }

    @Test void transportFailureKeepsUnknownWriteOutcome() throws Exception {
        assertFailure(new ConnectException("unavailable"), 503, "SERVICE_UNAVAILABLE", "UNKNOWN", true);
    }

    private void assertFailure(Throwable failure, int status, String code, String operation, boolean retryable) throws Exception {
        var exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/missing").header("X-Request-Id", "probe_missing_route").build());
        handler.handle(exchange, failure).block();
        assertEquals(status, exchange.getResponse().getStatusCode().value());
        var body = json.readTree(exchange.getResponse().getBodyAsString().block());
        assertEquals(code, body.path("code").asText());
        assertEquals(operation, body.path("details").path("operationState").asText());
        assertEquals(retryable, body.path("details").path("retryable").asBoolean());
        assertEquals("probe_missing_route", body.path("requestId").asText());
        assertTrue(body.path("data").isNull());
    }
}
