package com.mall4j.cloud.product.service.impl;

import org.junit.jupiter.api.Test;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionAttribute;

import java.lang.reflect.Method;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class SkuStockLockTransactionIsolationTest {
    private final AnnotationTransactionAttributeSource attributes = new AnnotationTransactionAttributeSource();

    @Test
    void onlyNewReservationUsesReadCommitted() throws Exception {
        assertIsolation("lock", List.class, TransactionDefinition.ISOLATION_READ_COMMITTED);
        assertIsolation("unlockStock", List.class, TransactionDefinition.ISOLATION_DEFAULT);
        assertIsolation("consumeStock", List.class, TransactionDefinition.ISOLATION_DEFAULT);
    }

    private void assertIsolation(String methodName, Class<?> parameterType, int expected) throws Exception {
        Method method = SkuStockLockServiceImpl.class.getMethod(methodName, parameterType);
        TransactionAttribute attribute = attributes.getTransactionAttribute(method, SkuStockLockServiceImpl.class);
        assertNotNull(attribute, methodName + " must retain its transactional boundary");
        assertEquals(expected, attribute.getIsolationLevel(), methodName + " transaction isolation");
    }
}
