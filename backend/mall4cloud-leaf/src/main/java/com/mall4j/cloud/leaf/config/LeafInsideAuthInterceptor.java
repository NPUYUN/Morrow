package com.mall4j.cloud.leaf.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.common.feign.FeignInsideAuthConfig;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.Set;

/** Leaf has no browser-security dependency; its two internal reads retain the same inside boundary. */
@Component
public class LeafInsideAuthInterceptor implements HandlerInterceptor {
    private static final Set<String> ROUTES = Set.of("/feign/insider/segment", "/feign/insider/health");
    private final FeignInsideAuthConfig inside;
    private final ObjectMapper json;

    public LeafInsideAuthInterceptor(FeignInsideAuthConfig inside, ObjectMapper json) {
        this.inside = inside;
        this.json = json;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws IOException {
        String contextPath = request.getContextPath();
        String path = request.getRequestURI().substring(contextPath.length());
        // Reject aliases, encoded paths and unknown internal resources instead of extending the allowlist.
        if (!"GET".equals(request.getMethod()) || !ROUTES.contains(path)) {
            return reject(response, 404, "NOT_FOUND", "内容不存在或不可访问");
        }
        String key = inside.getKey();
        String expected = inside.getSecret();
        String supplied = key == null || key.isBlank() ? null : request.getHeader(key);
        if (expected == null || expected.isBlank() || supplied == null || supplied.isBlank()
                || !MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), supplied.getBytes(StandardCharsets.UTF_8))) {
            return reject(response, 401, "A00004", "内部调用身份无效");
        }
        List<String> ips = inside.getIps();
        if (ips != null && ips.stream().anyMatch(ip -> ip != null && !ip.isBlank())
                && ips.stream().filter(ip -> ip != null && !ip.isBlank()).noneMatch(ip -> ip.trim().equals(request.getRemoteAddr()))) {
            return reject(response, 401, "A00004", "内部调用身份无效");
        }
        return true;
    }

    private boolean reject(HttpServletResponse response, int status, String code, String message) throws IOException {
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        json.writeValue(response.getWriter(), ServerResponseEntity.fail(code, message));
        return false;
    }
}
