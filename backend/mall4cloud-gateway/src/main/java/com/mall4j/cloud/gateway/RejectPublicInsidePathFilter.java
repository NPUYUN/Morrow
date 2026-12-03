package com.mall4j.cloud.gateway;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.nio.charset.StandardCharsets;
import org.springframework.web.util.UriUtils;

/** Denies private payment adapter callbacks before the public payment route can strip its prefix. */
@Component
public class RejectPublicInsidePathFilter implements GlobalFilter, Ordered {
    private static final String PRIVATE_PREFIX = "/mall4cloud_payment/inside/";
    private final ObjectMapper mapper;

    public RejectPublicInsidePathFilter(ObjectMapper mapper) { this.mapper = mapper; }

    @Override
    public int getOrder() { return Ordered.HIGHEST_PRECEDENCE; }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        String path = exchange.getRequest().getURI().getRawPath();
        if (!isPrivatePath(path)) return chain.filter(exchange);
        String requestId = exchange.getRequest().getHeaders().getFirst("X-Request-Id");
        if (requestId == null || !requestId.matches("[A-Za-z0-9_-]{1,80}")) requestId = "REQ_" + UUID.randomUUID().toString().replace("-", "");
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", "NOT_FOUND");
        body.put("msg", "内容不存在或不可访问");
        body.put("data", null);
        body.put("requestId", requestId);
        body.put("details", Map.of("fieldErrors", List.of(), "relatedIds", List.of(), "retryable", false, "operationState", "REJECTED"));
        var response = exchange.getResponse();
        response.setStatusCode(HttpStatus.NOT_FOUND);
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        try {
            return response.writeWith(Mono.just(response.bufferFactory().wrap(mapper.writeValueAsBytes(body))));
        } catch (Exception ex) {
            return Mono.error(ex);
        }
    }

    private boolean isPrivatePath(String rawPath) {
        if (rawPath == null) return false;
        String path;
        try { path = UriUtils.decode(rawPath, StandardCharsets.UTF_8); }
        catch (IllegalArgumentException invalidEncoding) { return true; }
        // Reject ambiguous encodings before downstream MVC normalization.
        if (path.contains("%") || path.contains(";") || path.contains("\\") || path.contains("//")) return true;
        return path.startsWith(PRIVATE_PREFIX)
                || path.matches("^/mall4cloud_auth/(ua/)?local-test(?:/.*)?$");
    }
}
