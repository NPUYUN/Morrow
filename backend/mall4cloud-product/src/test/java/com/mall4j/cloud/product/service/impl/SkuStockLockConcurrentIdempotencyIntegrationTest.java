package com.mall4j.cloud.product.service.impl;

import com.mall4j.cloud.api.product.dto.SkuStockLockDTO;
import com.mall4j.cloud.common.exception.Mall4cloudException;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.product.mapper.ProductReviewMapper;
import com.mall4j.cloud.product.mapper.SkuMapper;
import com.mall4j.cloud.product.mapper.SkuStockLockMapper;
import com.mall4j.cloud.product.mapper.SkuStockMapper;
import com.mall4j.cloud.product.mapper.SpuExtensionMapper;
import com.mall4j.cloud.product.mapper.StockLedgerMapper;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.rocketmq.client.producer.SendResult;
import org.apache.rocketmq.client.producer.SendStatus;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.apache.ibatis.session.Configuration;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionAttribute;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.messaging.Message;

import javax.sql.DataSource;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Opt-in real-MySQL regression for simultaneous first requests of the same order. */
@EnabledIfEnvironmentVariable(named = "MORROW_STOCK_TEST_JDBC_URL", matches = ".+")
class SkuStockLockConcurrentIdempotencyIntegrationTest {
    private static final int CONCURRENT_CALLS = 10;

    @Test
    void sameOrderSameSkuConcurrentFirstCallsReserveOnceWithoutDeadlock() throws Exception {
        String url = System.getenv("MORROW_STOCK_TEST_JDBC_URL");
        String user = valueOrEmpty(System.getenv("MORROW_STOCK_TEST_DB_USER"));
        String password = valueOrEmpty(System.getenv("MORROW_STOCK_TEST_DB_PASSWORD"));
        DataSource dataSource = new DriverManagerDataSource(url, user, password);
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        String database = jdbc.queryForObject("select database()", String.class);
        assertTrue(database != null && database.startsWith("morrow_stock_lab"),
                "concurrency test must use an isolated morrow_stock_lab schema");

        long base = System.currentTimeMillis() * 10_000L + (System.nanoTime() % 9_000L);
        long spuId = base;
        long skuId = base + 1;
        long orderId = base + 2;
        seed(jdbc, spuId, skuId);
        try {
            DataSourceTransactionManager transactionManager = new DataSourceTransactionManager(dataSource);
            TransactionAttribute attribute = reservationAttribute();
            assertEquals(TransactionDefinition.ISOLATION_READ_COMMITTED, attribute.getIsolationLevel());
            TransactionTemplate transaction = new TransactionTemplate(transactionManager);
            transaction.setIsolationLevel(attribute.getIsolationLevel());

            SkuStockLockServiceImpl service = createService(dataSource);
            AtomicInteger messages = new AtomicInteger();
            RocketMQTemplate rocket = mock(RocketMQTemplate.class);
            when(rocket.syncSend(anyString(), any(Message.class), anyLong(), anyInt())).thenAnswer(call -> {
                messages.incrementAndGet();
                SendResult sent = new SendResult();
                sent.setSendStatus(SendStatus.SEND_OK);
                return sent;
            });
            ReflectionTestUtils.setField(service, "stockMqTemplate", rocket);

            CyclicBarrier start = new CyclicBarrier(CONCURRENT_CALLS);
            var pool = Executors.newFixedThreadPool(CONCURRENT_CALLS);
            try {
                List<java.util.concurrent.Future<ServerResponseEntity<Void>>> calls = new ArrayList<>();
                for (int i = 0; i < CONCURRENT_CALLS; i++) {
                    calls.add(pool.submit(() -> {
                        start.await(15, TimeUnit.SECONDS);
                        return transaction.execute(status -> service.lock(
                                List.of(new SkuStockLockDTO(spuId, skuId, orderId, 1))));
                    }));
                }
                for (var call : calls) {
                    ServerResponseEntity<Void> result = call.get(35, TimeUnit.SECONDS);
                    assertTrue(result != null && result.isSuccess());
                }
            } finally {
                pool.shutdownNow();
                pool.awaitTermination(10, TimeUnit.SECONDS);
            }

            assertEquals(1, jdbc.queryForObject(
                    "select count(*) from sku_stock_lock_batch where order_id=?", Integer.class, orderId));
            assertEquals(1, jdbc.queryForObject(
                    "select count(*) from sku_stock_lock where order_id=?", Integer.class, orderId));
            assertEquals(1, jdbc.queryForObject(
                    "select count(*) from inventory_ledger where sku_id=? and business_id=? and kind='RESERVE'",
                    Integer.class, skuId, String.valueOf(orderId)));
            assertEquals(List.of(2, 1, 1), jdbc.queryForObject(
                    "select actual_stock,lock_stock,stock from sku_stock where sku_id=?",
                    (rs, row) -> List.of(rs.getInt(1), rs.getInt(2), rs.getInt(3)), skuId));
            assertEquals(List.of(2, 1, 1), jdbc.queryForObject(
                    "select actual_stock,lock_stock,stock from spu_extension where spu_id=?",
                    (rs, row) -> List.of(rs.getInt(1), rs.getInt(2), rs.getInt(3)), spuId));
            assertEquals(1, messages.get());
            assertThrows(Mall4cloudException.class, () -> transaction.execute(status -> service.lock(
                    List.of(new SkuStockLockDTO(spuId, skuId, orderId, 2)))));
            assertEquals(1, messages.get());
        } finally {
            cleanup(jdbc, spuId, skuId, orderId);
        }
    }

    private SkuStockLockServiceImpl createService(DataSource dataSource) throws Exception {
        SqlSessionFactoryBean factoryBean = new SqlSessionFactoryBean();
        factoryBean.setDataSource(dataSource);
        Configuration configuration = new Configuration();
        configuration.setMapUnderscoreToCamelCase(true);
        factoryBean.setConfiguration(configuration);
        String[] mapperNames = {"SkuStockLockMapper", "SpuExtensionMapper", "SkuStockMapper", "SkuMapper",
                "ProductReviewMapper", "StockLedgerMapper"};
        Resource[] mapperResources = new Resource[mapperNames.length];
        for (int i = 0; i < mapperNames.length; i++) {
            mapperResources[i] = new ClassPathResource("mapper/" + mapperNames[i] + ".xml");
        }
        factoryBean.setMapperLocations(mapperResources);
        SqlSessionFactory factory = factoryBean.getObject();
        SqlSessionTemplate session = new SqlSessionTemplate(factory);

        SkuStockLockServiceImpl service = new SkuStockLockServiceImpl();
        serviceMapper(service, session, "skuStockLockMapper", SkuStockLockMapper.class);
        serviceMapper(service, session, "spuExtensionMapper", SpuExtensionMapper.class);
        serviceMapper(service, session, "skuStockMapper", SkuStockMapper.class);
        serviceMapper(service, session, "skuMapper", SkuMapper.class);
        serviceMapper(service, session, "productReviewMapper", ProductReviewMapper.class);
        serviceMapper(service, session, "stockLedgerMapper", StockLedgerMapper.class);
        return service;
    }

    private <T> void serviceMapper(SkuStockLockServiceImpl service, SqlSessionTemplate session,
                                   String field, Class<T> mapperType) {
        ReflectionTestUtils.setField(service, field, session.getMapper(mapperType));
    }

    private TransactionAttribute reservationAttribute() throws Exception {
        Method lock = SkuStockLockServiceImpl.class.getMethod("lock", List.class);
        TransactionAttribute attribute = new AnnotationTransactionAttributeSource()
                .getTransactionAttribute(lock, SkuStockLockServiceImpl.class);
        assertTrue(attribute != null, "reservation method must have transaction metadata");
        return attribute;
    }

    private void seed(JdbcTemplate jdbc, long spuId, long skuId) {
        jdbc.update("insert into spu(spu_id,category_id,shop_id,status,review_status) values(?,1,777,1,'APPROVED')",
                spuId);
        jdbc.update("insert into sku(sku_id,spu_id,status) values(?,?,1)", skuId, spuId);
        jdbc.update("insert into sku_stock(sku_id,actual_stock,lock_stock,stock) values(?,2,0,2)", skuId);
        jdbc.update("insert into spu_extension(spu_id,actual_stock,lock_stock,stock) values(?,2,0,2)", spuId);
    }

    private void cleanup(JdbcTemplate jdbc, long spuId, long skuId, long orderId) {
        jdbc.update("delete from inventory_ledger where sku_id=? and business_id=?", skuId, String.valueOf(orderId));
        jdbc.update("delete from sku_stock_lock where order_id=?", orderId);
        jdbc.update("delete from sku_stock_lock_batch where order_id=?", orderId);
        jdbc.update("delete from sku_stock where sku_id=?", skuId);
        jdbc.update("delete from sku where sku_id=?", skuId);
        jdbc.update("delete from spu_extension where spu_id=?", spuId);
        jdbc.update("delete from spu where spu_id=?", spuId);
    }

    private String valueOrEmpty(String value) {
        return value == null ? "" : value;
    }
}
