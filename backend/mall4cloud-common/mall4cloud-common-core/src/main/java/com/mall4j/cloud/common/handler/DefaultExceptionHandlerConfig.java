package com.mall4j.cloud.common.handler;

import cn.hutool.core.util.StrUtil;
import com.mall4j.cloud.common.exception.Mall4cloudException;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ResponseEnum;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.response.v1.ApiContractSupport;
import com.mall4j.cloud.common.response.v1.ApiError;
import com.mall4j.cloud.common.response.v1.ApiFieldError;
import com.mall4j.cloud.common.response.v1.V1ErrorCatalog;
import io.seata.core.context.RootContext;
import io.seata.tm.api.GlobalTransactionContext;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.BindException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.util.ArrayList;
import java.util.List;

/** Maps legacy application exceptions while preserving the internal Feign response type. */
@RestControllerAdvice
public class DefaultExceptionHandlerConfig {
    private static final Logger logger = LoggerFactory.getLogger(DefaultExceptionHandlerConfig.class);
    private final V1ErrorCatalog errorCatalog;

    public DefaultExceptionHandlerConfig(V1ErrorCatalog errorCatalog) { this.errorCatalog = errorCatalog; }

    @ExceptionHandler({MethodArgumentNotValidException.class, BindException.class})
    public ResponseEntity<ServerResponseEntity<List<String>>> methodArgumentNotValidExceptionHandler(Exception e) {
        List<FieldError> fieldErrors = e instanceof MethodArgumentNotValidException invalid
                ? invalid.getBindingResult().getFieldErrors()
                : e instanceof BindException bind ? bind.getBindingResult().getFieldErrors() : List.of();
        List<String> messages = new ArrayList<>(fieldErrors.size());
        for (FieldError fieldError : fieldErrors) {
            messages.add(fieldError.getField() + ":" + StrUtil.nullToEmpty(fieldError.getDefaultMessage()));
        }
        return ResponseEntity.ok(ServerResponseEntity.fail(ResponseEnum.METHOD_ARGUMENT_NOT_VALID, messages));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ServerResponseEntity<Object>> unreadableRequestHandler(HttpMessageNotReadableException e) {
        return ResponseEntity.ok(ServerResponseEntity.fail(ResponseEnum.HTTP_MESSAGE_NOT_READABLE));
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ServerResponseEntity<List<String>>> argumentTypeMismatchHandler(MethodArgumentTypeMismatchException e) {
        return ResponseEntity.ok(ServerResponseEntity.fail(ResponseEnum.METHOD_ARGUMENT_NOT_VALID,
                List.of(e.getName() + ":请求格式不正确")));
    }

    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<ServerResponseEntity<List<String>>> constraintViolationHandler(ConstraintViolationException e) {
        List<String> messages = e.getConstraintViolations().stream().limit(50)
                .map(violation -> violation.getPropertyPath() + ":" + violation.getMessage()).toList();
        return ResponseEntity.ok(ServerResponseEntity.fail(ResponseEnum.METHOD_ARGUMENT_NOT_VALID, messages));
    }

    @ExceptionHandler(Mall4cloudException.class)
    public ResponseEntity<ServerResponseEntity<Object>> mall4cloudExceptionHandler(Mall4cloudException e) {
        ResponseEnum responseEnum = e.getResponseEnum();
        if (responseEnum != null) return ResponseEntity.ok(ServerResponseEntity.fail(responseEnum, e.getObject()));
        return ResponseEntity.ok(ServerResponseEntity.showFailMsg(e.getMessage()));
    }

    @ExceptionHandler(ApiV1Exception.class)
    public ResponseEntity<?> apiV1BusinessExceptionHandler(ApiV1Exception e, HttpServletRequest request) {
        String code = errorCatalog.normalizeLegacy(e.getCode());
        if (ApiContractSupport.isExternal(request.getRequestURI())) {
            return ResponseEntity.status(errorCatalog.status(code)).body(errorCatalog.error(
                    code, ApiContractSupport.requestId(request), e.getFieldErrors(), e.getRelatedIds()));
        }
        return ResponseEntity.ok(ServerResponseEntity.fail(code, errorCatalog.get(code).message()));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ServerResponseEntity<Object>> exceptionHandler(Exception e, HttpServletRequest request) {
        String requestId = ApiContractSupport.requestId(request);
        String type = e.getClass().getSimpleName();
        if (type.contains("AccessDenied")) return publicOrLegacyError(request, "FORBIDDEN");
        if (type.contains("Authentication")) return publicOrLegacyError(request, "A00004");
        if (type.equals("NoResourceFoundException") || type.equals("NoHandlerFoundException")) return publicOrLegacyError(request, "NOT_FOUND");
        logger.error("Unhandled request failure requestId={} type={}", requestId, e.getClass().getName());
        if (StrUtil.isNotBlank(RootContext.getXID())) {
            try {
                GlobalTransactionContext.reload(RootContext.getXID()).rollback();
            } catch (Exception rollbackError) {
                logger.error("Seata rollback failed requestId={} type={}", requestId, rollbackError.getClass().getName());
            }
        }
        return ResponseEntity.status(HttpStatus.OK).body(ServerResponseEntity.fail(ResponseEnum.EXCEPTION));
    }

    @SuppressWarnings("unchecked")
    private ResponseEntity<ServerResponseEntity<Object>> publicOrLegacyError(HttpServletRequest request, String code) {
        if (ApiContractSupport.isExternal(request.getRequestURI())) {
            ApiError error = errorCatalog.error(code, ApiContractSupport.requestId(request), List.<ApiFieldError>of(), List.of());
            return (ResponseEntity<ServerResponseEntity<Object>>) (ResponseEntity<?>) ResponseEntity
                    .status(errorCatalog.status(code)).body(error);
        }
        return ResponseEntity.ok(ServerResponseEntity.fail(ResponseEnum.UNAUTHORIZED));
    }
}
