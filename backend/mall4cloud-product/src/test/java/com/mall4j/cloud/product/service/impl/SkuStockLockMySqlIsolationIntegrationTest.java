package com.mall4j.cloud.product.service.impl;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionAttribute;
import org.springframework.transaction.support.TransactionTemplate;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Runs only when pointed at an explicitly isolated local stock test schema. */
@EnabledIfEnvironmentVariable(named = "MORROW_STOCK_TEST_JDBC_URL", matches = ".+")
class SkuStockLockMySqlIsolationIntegrationTest {
    @Test
    void reservationAnnotationIsAppliedBySpringToRealMySqlTransaction() throws Exception {
        String url = System.getenv("MORROW_STOCK_TEST_JDBC_URL");
        String user = valueOrEmpty(System.getenv("MORROW_STOCK_TEST_DB_USER"));
        String password = valueOrEmpty(System.getenv("MORROW_STOCK_TEST_DB_PASSWORD"));
        DriverManagerDataSource dataSource = new DriverManagerDataSource(url, user, password);
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);

        String database = jdbc.queryForObject("select database()", String.class);
        assertTrue(database != null && database.startsWith("morrow_stock_lab"),
                "integration test must use an isolated morrow_stock_lab schema");

        Method lock = SkuStockLockServiceImpl.class.getMethod("lock", List.class);
        TransactionAttribute attribute = new AnnotationTransactionAttributeSource()
                .getTransactionAttribute(lock, SkuStockLockServiceImpl.class);
        assertTrue(attribute != null, "reservation method must have Spring transaction metadata");
        assertEquals(TransactionDefinition.ISOLATION_READ_COMMITTED, attribute.getIsolationLevel());

        TransactionTemplate transaction = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        transaction.setIsolationLevel(attribute.getIsolationLevel());
        AtomicReference<String> observed = new AtomicReference<>();
        transaction.executeWithoutResult(status -> observed.set(
                jdbc.queryForObject("select @@transaction_isolation", String.class)));

        assertEquals("READ-COMMITTED", observed.get().toUpperCase(Locale.ROOT));
    }

    private String valueOrEmpty(String value) {
        return value == null ? "" : value;
    }
}
