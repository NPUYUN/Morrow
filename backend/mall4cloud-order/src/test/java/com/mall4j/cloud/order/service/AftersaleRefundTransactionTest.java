package com.mall4j.cloud.order.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.api.order.feign.AftersaleRefundFeignClient;
import com.mall4j.cloud.api.order.vo.AftersaleRefundVO;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.order.mapper.AftersaleMapper;
import com.mall4j.cloud.order.model.AftersaleEntity;
import com.mall4j.cloud.order.model.AftersaleRefundAuthorization;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Real Spring transactions and MyBatis outbox SQL on isolated H2; payment is a stub. */
class AftersaleRefundTransactionTest {
    @Test void failedZeroSettlementRollsBackBeforeLeaseIsDeferredAndNextRowProgresses() throws Exception {
        var source=new DriverManagerDataSource("jdbc:h2:mem:"+UUID.randomUUID()+";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        var jdbc=new JdbcTemplate(source);
        jdbc.execute("CREATE ALIAS UTC_TIMESTAMP FOR 'com.mall4j.cloud.order.service.MerchantMessageTestSqlFunctions.utcTimestamp'");
        jdbc.execute("""
                CREATE TABLE order_aftersale_refund_outbox(outbox_id BIGINT PRIMARY KEY,authorization_id VARCHAR(36),
                business_key VARCHAR(100),status VARCHAR(16),attempt_count INT NOT NULL DEFAULT 0,
                next_attempt_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,last_error_code VARCHAR(40),global_xid VARCHAR(64),update_time TIMESTAMP)
                """);
        jdbc.execute("CREATE TABLE rollback_probe(id INT PRIMARY KEY)");
        jdbc.update("INSERT INTO order_aftersale_refund_outbox(outbox_id,authorization_id,business_key,status) VALUES(1,'auth-1','aftersale:1','PENDING'),(2,'auth-2','aftersale:2','PENDING')");
        var factory=new SqlSessionFactoryBean();factory.setDataSource(source);
        factory.setMapperLocations(new ClassPathResource("mapper/AftersaleMapper.xml"));
        SqlSessionFactory sessions=factory.getObject();
        var real=new SqlSessionTemplate(sessions).getMapper(AftersaleMapper.class);
        var mapper=mock(AftersaleMapper.class,delegatesTo(real));
        for(long id=1;id<=2;id++) {
            long amount=id==1?0:1000;
            var auth=new AftersaleRefundAuthorization();auth.setAftersaleId(id);auth.setOrderId(500L+id);
            auth.setUserId(7L);auth.setShopId(200L);auth.setAuthorizationId("auth-"+id);auth.setBusinessKey("aftersale:"+id);
            auth.setAmountFee(amount);auth.setRefundGoodsFee(amount);auth.setRefundFreightFee(0L);auth.setCurrency("CNY");
            var after=new AftersaleEntity();after.setAftersaleId(id);after.setOrderId(500L+id);after.setUserId(7L);after.setShopId(200L);
            after.setRefundAuthorizationId("auth-"+id);after.setRefundGoodsFee(amount);after.setRefundFreightFee(0L);after.setStatus("REFUNDING");
            doReturn(auth).when(mapper).getRefundAuthorization("aftersale:"+id,"auth-"+id);
            doReturn(after).when(mapper).getMerchant(id,200L);
        }
        doReturn(501L).when(mapper).findFulfillmentGuard(501L);
        doReturn(501L).when(mapper).lockFulfillmentGuard(501L);
        doAnswer(call->{
            assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
            jdbc.update("INSERT INTO rollback_probe VALUES(1)");
            return null; // conflict after a write inside the real REQUIRED zero-settlement transaction
        }).when(mapper).lockMerchant(1L,200L);
        var manager=new DataSourceTransactionManager(source);
        var target=new MerchantAftersaleService(null,null,null,null,null,mapper,null,null,new ObjectMapper(),Clock.systemUTC());
        var merchant=proxy(target,manager);
        var payment=mock(AftersaleRefundFeignClient.class);
        when(payment.createOrRecover(any())).thenAnswer(call->{
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive(),"payment must not hold an order transaction");
            return ServerResponseEntity.success(new AftersaleRefundVO("1002","2","502",1000L,"CNY","BALANCE","PROCESSING",0L,0L,List.of(),null,null,null,1L));
        });
        var worker=proxy(new AftersaleRefundOutboxWorker(mapper,payment,merchant),manager);
        var first=worker.claimOne();assertEquals(1L,first.getOutboxId());
        assertThrows(RuntimeException.class,()->worker.dispatchClaim(first));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM rollback_probe",Integer.class));
        assertTrue(worker.finishClaim(first,false));
        assertFalse(worker.finishClaim(first,false));
        assertEquals(1,jdbc.queryForObject("SELECT attempt_count FROM order_aftersale_refund_outbox WHERE outbox_id=1",Integer.class));
        assertEquals("UNKNOWN",jdbc.queryForObject("SELECT status FROM order_aftersale_refund_outbox WHERE outbox_id=1",String.class));
        var second=worker.claimOne();assertEquals(2L,second.getOutboxId());
        assertEquals("1002",worker.dispatchClaim(second));assertTrue(worker.finishClaim(second,true));
        assertNull(worker.claimOne());
        assertEquals("SENT",jdbc.queryForObject("SELECT status FROM order_aftersale_refund_outbox WHERE outbox_id=2",String.class));
        // An expired old lease cannot overwrite a newer claim.
        jdbc.update("UPDATE order_aftersale_refund_outbox SET next_attempt_at=TIMESTAMP '2000-01-01 00:00:00' WHERE outbox_id=1");
        var retry=worker.claimOne();assertEquals(2,retry.getAttemptCount());
        assertFalse(worker.finishClaim(first,true));assertTrue(worker.finishClaim(retry,false));
        verify(payment,times(1)).createOrRecover(any());
    }

    private static <T> T proxy(T target,DataSourceTransactionManager manager) {
        var factory=new ProxyFactory(target);factory.setProxyTargetClass(true);
        var tx=new TransactionInterceptor();tx.setTransactionManager(manager);
        tx.setTransactionAttributeSource(new AnnotationTransactionAttributeSource());factory.addAdvice(tx);
        @SuppressWarnings("unchecked") T result=(T)factory.getProxy();return result;
    }
}
