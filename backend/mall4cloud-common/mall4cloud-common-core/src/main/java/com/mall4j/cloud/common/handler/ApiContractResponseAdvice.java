package com.mall4j.cloud.common.handler;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.common.response.ResponseEnum;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.response.v1.ApiContractSupport;
import com.mall4j.cloud.common.response.v1.ApiError;
import com.mall4j.cloud.common.response.v1.ApiSuccess;
import com.mall4j.cloud.common.response.v1.V1ErrorCatalog;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice;

import java.util.List;
import java.util.stream.Collectors;

@RestControllerAdvice
public class ApiContractResponseAdvice implements ResponseBodyAdvice<Object> {
    private final ObjectMapper mapper;
    private final V1ErrorCatalog catalog;

    public ApiContractResponseAdvice(ObjectMapper mapper, V1ErrorCatalog catalog) {
        this.mapper = mapper;
        this.catalog = catalog;
    }

    @Override
    public boolean supports(MethodParameter returnType, Class<? extends HttpMessageConverter<?>> converterType) {
        return true;
    }

    @Override
    public Object beforeBodyWrite(Object body, MethodParameter returnType, MediaType contentType,
                                  Class<? extends HttpMessageConverter<?>> converterType,
                                  ServerHttpRequest request, ServerHttpResponse response) {
        if (!ApiContractSupport.isExternal(request.getURI().getPath()) || body == null) return body;
        if (body instanceof ApiSuccess<?> || body instanceof ApiError) return body;
        if (!(body instanceof ServerResponseEntity<?> legacy)) return body;
        String requestId = ApiContractSupport.requestId(request);
        if (ResponseEnum.OK.value().equals(legacy.getCode())) {
            response.setStatusCode(HttpStatusCode.valueOf(200));
            JsonNode data = mapper.valueToTree(legacy.getData());
            JsonNode safeData = ApiContractSupport.stringifyIdentifiers(data, mapper);
            return ApiSuccess.of(mapper.convertValue(safeData, Object.class), requestId);
        }
        String path = request.getURI().getPath();
        String code = loginFailureCode(path, legacy.getCode(), legacy.getMsg());
        if (ResponseEnum.METHOD_ARGUMENT_NOT_VALID.value().equals(code)
                || ResponseEnum.HTTP_MESSAGE_NOT_READABLE.value().equals(code)) {
            code = "VALIDATION_FAILED";
        }
        code = catalog.normalizeLegacy(code);
        List<String> messages = legacy.getData() instanceof List<?> list
                ? list.stream().filter(String.class::isInstance).map(String.class::cast).limit(50).toList()
                : List.of();
        List<com.mall4j.cloud.common.response.v1.ApiFieldError> fieldErrors = messages.stream()
                .map(ApiContractResponseAdvice::fieldError).filter(java.util.Objects::nonNull).toList();
        if ("VALIDATION_FAILED".equals(code) && fieldErrors.isEmpty()) {
            String message = legacy.getMsg() == null ? "" : legacy.getMsg();
            String field = path.endsWith("/ua/login")
                    ? (message.contains("密码") ? "credentials" : "principal") : "body";
            fieldErrors = List.of(new com.mall4j.cloud.common.response.v1.ApiFieldError(field, "请检查此字段"));
        }
        List<String> relatedIds = ApiContractSupport.relatedIds(legacy.getData(), mapper);
        ApiError error = catalog.error(code, requestId, fieldErrors, relatedIds);
        response.setStatusCode(HttpStatusCode.valueOf(catalog.status(code)));
        return error;
    }

    static String loginFailureCode(String path, String code, String message) {
        if (path == null || !path.endsWith("/ua/login") || !"A00001".equals(code) || message == null) return code;
        if (message.startsWith("登录请求过于频繁")) return "RATE_LIMITED";
        if (message.startsWith("密码错误次数过多")) return "ACCOUNT_LOCKED";
        if (message.startsWith("用户已禁用")) return "ACCOUNT_DISABLED";
        if (message.startsWith("用户名或密码不正确")) return "PASSWORD_INCORRECT";
        if (message.contains("不能为空") || message.startsWith("请输入正确的手机号")) return "VALIDATION_FAILED";
        return code;
    }

    private static com.mall4j.cloud.common.response.v1.ApiFieldError fieldError(String value) {
        int separator = value.indexOf(':');
        if (separator <= 0) return null;
        String field = value.substring(0, separator).replaceAll("[^A-Za-z0-9_.\\[\\]-]", "");
        String message = value.substring(separator + 1).replaceAll("[\\p{Cntrl}]", " ").trim();
        if (field.isBlank()) return null;
        if (message.length() > 200) message = message.substring(0, 200);
        return new com.mall4j.cloud.common.response.v1.ApiFieldError(field, message);
    }

}
