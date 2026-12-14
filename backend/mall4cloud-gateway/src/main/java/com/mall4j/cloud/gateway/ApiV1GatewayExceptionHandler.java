package com.mall4j.cloud.gateway;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.web.reactive.error.ErrorWebExceptionHandler;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;

import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeoutException;

/** Ensures failures before a downstream response remain explicit and operation-outcome uncertain. */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class ApiV1GatewayExceptionHandler implements ErrorWebExceptionHandler {
    private static final Logger log = LoggerFactory.getLogger(ApiV1GatewayExceptionHandler.class);
    private final ObjectMapper mapper;

    public ApiV1GatewayExceptionHandler(ObjectMapper mapper) { this.mapper = mapper; }

    @Override
    public Mono<Void> handle(ServerWebExchange exchange, Throwable exception) {
        var response = exchange.getResponse();
        if (response.isCommitted()) return Mono.error(exception);
        String requestId = requestId(exchange.getRequest().getHeaders().getFirst("X-Request-Id"));
        Failure failure = failureFor(exception);
        String code = failure.code();
        String message = failure.message();
        HttpStatusCode status = HttpStatusCode.valueOf(failure.status());
        log.error("Gateway request failure requestId={} type={}", requestId, rootCause(exception).getClass().getName());
        response.setStatusCode(status);
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        response.getHeaders().set("X-Request-Id", requestId);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", code);
        body.put("msg", message);
        body.put("data", null);
        body.put("requestId", requestId);
        body.put("details", Map.of("fieldErrors", List.of(), "relatedIds", List.of(), "retryable", failure.retryable(), "operationState", failure.operationState()));
        byte[] bytes;
        try { bytes = mapper.writeValueAsBytes(body); }
        catch (Exception serializationError) { return Mono.error(serializationError); }
        var buffer = response.bufferFactory().wrap(bytes);
        return response.writeWith(Mono.just(buffer));
    }

    private static Failure failureFor(Throwable error) {
        HttpStatusCode responseStatus = responseStatus(error);
        if (responseStatus != null) {
            int status = responseStatus.value();
            Failure mapped = switch (status) {
                case 400 -> new Failure("A00003", "请求JSON或参数无法读取", 400, false, "REJECTED");
                case 401 -> new Failure("A00004", "未登录或会话无效", 401, false, "REJECTED");
                case 403 -> new Failure("FORBIDDEN", "无权执行此操作", 403, false, "REJECTED");
                case 404 -> new Failure("NOT_FOUND", "内容不存在或不可访问", 404, false, "REJECTED");
                case 409 -> new Failure("RESOURCE_CONFLICT", "请求与当前资源状态冲突", 409, false, "REJECTED");
                case 422 -> new Failure("VALIDATION_FAILED", "请求字段不符合契约", 422, false, "REJECTED");
                case 423 -> new Failure("ACCOUNT_LOCKED", "账号暂时锁定", 423, false, "REJECTED");
                case 429 -> new Failure("RATE_LIMITED", "操作过于频繁，请稍后重试", 429, true, "REJECTED");
                default -> null;
            };
            if (mapped != null) return mapped;
            if (status >= 502 && status <= 504) return new Failure("SERVICE_UNAVAILABLE", "服务暂不可用，写入结果须查询", 503, true, "UNKNOWN");
            if (status == 500) return new Failure("A00005", "服务结果暂未确认，请查询后重试同一请求", 500, true, "UNKNOWN");
        }
        if (isTransportFailure(error)) return new Failure("SERVICE_UNAVAILABLE", "服务暂不可用，写入结果须查询", 503, true, "UNKNOWN");
        return new Failure("A00005", "服务结果暂未确认，请查询后重试同一请求", 500, true, "UNKNOWN");
    }

    private static HttpStatusCode responseStatus(Throwable error) {
        for (Throwable current = error; current != null; current = current.getCause()) {
            if (current instanceof ResponseStatusException responseStatus) return responseStatus.getStatusCode();
        }
        return null;
    }

    private static boolean isTransportFailure(Throwable error) {
        for (Throwable current = error; current != null; current = current.getCause()) {
            if (current instanceof ConnectException || current instanceof SocketTimeoutException
                    || current instanceof UnknownHostException || current instanceof TimeoutException
                    || current.getClass().getName().equals("io.netty.handler.timeout.ReadTimeoutException")
                    || current.getClass().getName().equals("io.netty.channel.ConnectTimeoutException")) return true;
        }
        return false;
    }

    private static Throwable rootCause(Throwable error) {
        Throwable current = error;
        while (current.getCause() != null && current.getCause() != current) current = current.getCause();
        return current;
    }

    private static String requestId(String value) {
        return value != null && value.matches("[A-Za-z0-9_-]{1,80}")
                ? value : "REQ_" + UUID.randomUUID().toString().replace("-", "");
    }

    private record Failure(String code, String message, int status, boolean retryable, String operationState) { }
}
