package com.mall4j.cloud.common.handler;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.response.v1.ApiError;
import com.mall4j.cloud.common.response.v1.V1ErrorCatalog;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import java.sql.SQLException;
import static org.junit.jupiter.api.Assertions.*;

class WrappedTransactionExceptionTest {
    private final DefaultExceptionHandlerConfig handler = new DefaultExceptionHandlerConfig(new V1ErrorCatalog(new ObjectMapper()));

    @Test void wrappedLastAdministratorRejectionKeepsIts409Contract() {
        var response = handler.exceptionHandler(new RuntimeException("try to proceed invocation error",
                ApiV1Exception.rejected("LAST_ADMIN_PROTECTED")), request("/m/shop_user"));
        assertEquals(409, response.getStatusCode().value());
        assertEquals("LAST_ADMIN_PROTECTED", assertInstanceOf(ApiError.class, response.getBody()).code());
    }

    @Test void wrappedValidationRetainsItsNamedFieldWithoutRevealingTheWrapperMessage() {
        var response = handler.exceptionHandler(new RuntimeException("sensitive request material",
                ApiV1Exception.fieldError("VALIDATION_FAILED", "roleIds", "角色归属不正确")), request("/role"));
        ApiError body = assertInstanceOf(ApiError.class, response.getBody());
        assertEquals(422, response.getStatusCode().value());
        assertEquals("roleIds", body.details().fieldErrors().get(0).field());
        assertEquals("VALIDATION_FAILED", body.details().fieldErrors().get(0).code());
        assertFalse(body.toString().contains("sensitive request material"));
    }

    @Test void deadlockAndLockTimeoutReturnVersionConflictInsteadOf500() {
        for (int code : new int[]{1213, 1205}) {
            var response = handler.exceptionHandler(new RuntimeException("transaction wrapper",
                    new SQLException("secret SQL must not escape", "40001", code)), request("/m/shop_user"));
            assertEquals(409, response.getStatusCode().value());
            assertEquals("VERSION_CONFLICT", assertInstanceOf(ApiError.class, response.getBody()).code());
        }
    }

    @Test void internalWrappedRejectionsPreserveFeignEnvelope() {
        var response = handler.exceptionHandler(new RuntimeException(ApiV1Exception.rejected("LAST_ADMIN_PROTECTED")),
                request("/feign/userRole/updateByUserIdAndSysType"));
        assertEquals(200, response.getStatusCode().value());
        assertEquals("LAST_ADMIN_PROTECTED", assertInstanceOf(ServerResponseEntity.class, response.getBody()).getCode());
    }

    @Test void seataLockConflictsWithoutSqlStateHaveTheSameRejectionContract() {
        for (SQLException conflict : new SQLException[]{
                new io.seata.rm.datasource.exec.LockConflictException("private lock details"),
                new io.seata.rm.datasource.exec.LockWaitTimeoutException()}) {
            var response = handler.exceptionHandler(new RuntimeException(conflict), request("/role"));
            ApiError body = assertInstanceOf(ApiError.class, response.getBody());
            assertEquals(409, response.getStatusCode().value());
            assertEquals("VERSION_CONFLICT", body.code());
            assertFalse(body.toString().contains("private lock details"));
        }
    }

    @Test void unconfirmedGlobalRollbackKeepsTheWriteResultUnknown() {
        var uncertain = new DefaultExceptionHandlerConfig(new V1ErrorCatalog(new ObjectMapper())) {
            @Override boolean rollbackGlobalTransaction(String requestId) { return false; }
        };
        var response = uncertain.exceptionHandler(new RuntimeException(
                new SQLException("private SQL", "40001", 1213)), request("/role"));
        ApiError body = assertInstanceOf(ApiError.class, response.getBody());
        assertEquals(503, response.getStatusCode().value());
        assertEquals("SERVICE_UNAVAILABLE", body.code());
        assertEquals("UNKNOWN", body.details().operationState());
    }

    @Test void nontransparentExceptionsAreNotReclassifiedFromAnOlderBusinessCause() {
        var response = handler.exceptionHandler(new IllegalStateException("unrelated infrastructure failure",
                ApiV1Exception.rejected("LAST_ADMIN_PROTECTED")), request("/m/shop_user"));
        assertEquals("A00005", assertInstanceOf(ServerResponseEntity.class, response.getBody()).getCode());
    }

    private MockHttpServletRequest request(String path) {
        MockHttpServletRequest request = new MockHttpServletRequest(); request.setRequestURI(path); return request;
    }
}
