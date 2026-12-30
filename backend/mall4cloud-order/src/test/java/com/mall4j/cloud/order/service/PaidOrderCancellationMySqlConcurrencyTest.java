package com.mall4j.cloud.order.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.api.order.vo.CheckoutPaymentGroupVO;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.order.dto.app.*;
import com.mall4j.cloud.order.mapper.*;
import com.mall4j.cloud.order.model.CheckoutOrderOperation;
import com.mall4j.cloud.order.model.Order;
import com.mall4j.cloud.order.model.OrderItem;
import com.mall4j.cloud.order.vo.app.*;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import io.seata.core.context.RootContext;
import io.seata.spring.annotation.GlobalLock;
import org.aopalliance.intercept.MethodInterceptor;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.lang.invoke.MethodHandles;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import javax.tools.ToolProvider;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Opt-in disposable MySQL only. Actual cancellation service, MyBatis SQL, Spring transactions and Hikari. */
@EnabledIfEnvironmentVariable(named="MORROW_CANCEL_TEST_JDBC_URL", matches="jdbc:mysql://127\\.0\\.0\\.1:[0-9]+/morrow_cancel_lab_[a-z0-9]+")
class PaidOrderCancellationMySqlConcurrencyTest {
    HikariDataSource source;
    JdbcTemplate jdbc;
    CheckoutMapper mapper;
    AftersaleMapper guards;
    PaidCancellationMutex mutex;
    final java.util.concurrent.atomic.AtomicBoolean failApproval = new java.util.concurrent.atomic.AtomicBoolean();

    @BeforeEach void open() throws Exception {
        String url=System.getenv("MORROW_CANCEL_TEST_JDBC_URL");
        var config=new HikariConfig();
        config.setJdbcUrl(url); config.setUsername(System.getenv("MORROW_CANCEL_TEST_DB_USER"));
        config.setPassword(System.getenv("MORROW_CANCEL_TEST_DB_PASSWORD"));
        config.setMaximumPoolSize(110); config.setMinimumIdle(0); config.setConnectionTimeout(15000);
        source=new HikariDataSource(config); jdbc=new JdbcTemplate(source); mutex=new PaidCancellationMutex(jdbc);
        var where=jdbc.queryForMap("SELECT DATABASE() AS db, @@port AS port, @@bind_address AS bind, @@version AS ver");
        assertTrue(where.get("db").toString().startsWith("morrow_cancel_lab_"));
        assertEquals("127.0.0.1",where.get("bind"));
        assertTrue(where.get("ver").toString().startsWith("8.0."));
        assertNotEquals(3306,((Number)where.get("port")).intValue());
        jdbc.execute("DROP TABLE IF EXISTS checkout_order_operation");
        jdbc.execute("DROP TABLE IF EXISTS order_aftersale_fulfillment_guard");
        jdbc.execute("DROP TABLE IF EXISTS qa_refund_authorization");
        jdbc.execute("CREATE TABLE checkout_order_operation (user_id BIGINT NOT NULL, operation_path VARCHAR(255) NOT NULL, idempotency_key VARCHAR(128) NOT NULL, request_digest CHAR(64) NOT NULL, status VARCHAR(24) NOT NULL DEFAULT 'PROCESSING', result_json LONGTEXT, create_time DATETIME(3) DEFAULT (UTC_TIMESTAMP(3)), update_time DATETIME(3) DEFAULT (UTC_TIMESTAMP(3)), PRIMARY KEY(user_id,operation_path,idempotency_key)) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");
        jdbc.execute("CREATE TABLE order_aftersale_fulfillment_guard(order_id BIGINT PRIMARY KEY) ENGINE=InnoDB");
        jdbc.execute("CREATE TABLE qa_refund_authorization(order_id BIGINT PRIMARY KEY,user_id BIGINT NOT NULL,amount_fee BIGINT NOT NULL) ENGINE=InnoDB");
        var factory=new SqlSessionFactoryBean(); factory.setDataSource(source);
        factory.setMapperLocations(new ClassPathResource("mapper/CheckoutMapper.xml"),new ClassPathResource("mapper/AftersaleMapper.xml"));
        var session=new SqlSessionTemplate(factory.getObject());
        mapper=session.getMapper(CheckoutMapper.class); guards=session.getMapper(AftersaleMapper.class);
    }
    @AfterEach void close() { AuthUserContext.clean(); RootContext.unbindGlobalLockFlag(); if(source!=null) source.close(); }

    @Test void measureOriginalDoubleClaimContentionWithoutAssumingALocalDeadlock() throws Exception {
        Path original=Path.of(Objects.requireNonNull(System.getenv("MORROW_CANCEL_TEST_BASELINE_SOURCE")));
        String old=Files.readString(original);
        assertFalse(old.contains("mutex.acquire"));
        String name="R6OriginalPaidCancellation";
        old=old.replace("public class PaidOrderCancellationTransaction {","public class "+name+" extends PaidOrderCancellationTransaction {")
            .replace("public PaidOrderCancellationTransaction(","public "+name+"(")
            .replace("        this.checkout=checkout;","        super(checkout, orders, refunds, aftersales, approval, json, null);\n        this.checkout=checkout;");
        Path directory=Files.createTempDirectory(Path.of("target"),"r6-baseline-");
        try {
            Path file=directory.resolve(name+".java"); Files.writeString(file,old);
            assertEquals(0,ToolProvider.getSystemJavaCompiler().run(null,null,null,"-proc:none","-encoding","UTF-8","-classpath",System.getProperty("java.class.path"),"-d",directory.toString(),file.toString()));
            Class<?> type=MethodHandles.lookup().defineClass(Files.readAllBytes(directory.resolve("com/mall4j/cloud/order/service/"+name+".class")));
            var checkout=mock(CheckoutMapper.class,delegatesTo(mapper));
            var misses=new ConcurrentHashMap<Long,CyclicBarrier>();
            doAnswer(call->{ var row=mapper.getOrderOperation(call.getArgument(0),call.getArgument(1),call.getArgument(2));
                if(row==null) misses.computeIfAbsent(call.getArgument(0), ignored->new CyclicBarrier(2)).await(10,TimeUnit.SECONDS); return row;
            }).when(checkout).getOrderOperation(anyLong(),anyString(),anyString());
            long before=counter("lock_deadlocks");
            var service=service(checkout,type,true);
            var outcomes=wave(service,50,2,1000,false);
            long delta=counter("lock_deadlocks")-before;
            System.out.println("R6_BASELINE deadlocks="+delta+" outcomes="+outcomes);
            assertEquals(100,Collections.frequency(outcomes,"ok"),outcomes.toString());
            // The cloud trace includes Seata AT and MySQL 8.0.35. Keep a zero result here.
            // This local comparison must never fabricate a deadlock to prove the fix.
            assertEquals(50,jdbc.queryForObject("SELECT COUNT(*) FROM qa_refund_authorization",Integer.class));
        } finally {
            try(var paths=Files.walk(directory)) { for(Path p:paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(p); }
        }
    }

    @Test void nineAndFiftyDoubleClicksAndSameUserDifferentOrdersKeepOneRefund() throws Exception {
        long before=counter("lock_deadlocks"), waits=counter("lock_timeouts");
        var service=service(mapper,null,false);
        for(int[] batch:new int[][]{{9,2,2000},{50,2,3000},{50,2,4000}}) {
            var results=wave(service,batch[0],batch[1],batch[2],false);
            assertEquals(batch[0]*batch[1],Collections.frequency(results,"ok"),results.toString());
            System.out.println("R6_CANDIDATE orders="+batch[0]+" requests="+results.size()+" success="+Collections.frequency(results,"ok"));
        }
        // Different orders belonging to the same user are also serialized without sharing an intent.
        assertEquals(10,Collections.frequency(wave(service,10,1,6000,true),"ok"));
        assertEquals(119,jdbc.queryForObject("SELECT COUNT(*) FROM qa_refund_authorization",Integer.class));
        assertEquals(238,jdbc.queryForObject("SELECT COUNT(*) FROM checkout_order_operation WHERE status='COMPLETED'",Integer.class));
        assertEquals(0,counter("lock_deadlocks")-before);
        assertEquals(0,counter("lock_timeouts")-waits);
        assertEquals(0,held());
        assertEquals("IDEMPOTENCY_CONFLICT",request(service,2000,2000,"changed reason"));
        assertEquals(119,jdbc.queryForObject("SELECT COUNT(*) FROM qa_refund_authorization",Integer.class));
    }

    @Test void namedLockIsReleasedOnCommitRollbackAndDoesNotLeakThroughHikariReuse() throws Exception {
        var transaction=new TransactionTemplate(new DataSourceTransactionManager(source));
        for(boolean rollback:new boolean[]{false,true}) {
            var owner=new long[1];
            transaction.executeWithoutResult(status->{
                mutex.acquire(8100); mutex.acquire(8100);
                owner[0]=jdbc.queryForObject("SELECT CONNECTION_ID()",Long.class);
                assertEquals(owner[0],jdbc.queryForObject("SELECT IS_USED_LOCK('morrow.cancel.user:8100')",Long.class));
                jdbc.update("INSERT INTO qa_refund_authorization VALUES(?,?,?)",rollback?8101:8100,8100,19900);
                if(rollback) status.setRollbackOnly();
            });
            assertNull(jdbc.queryForObject("SELECT IS_USED_LOCK('morrow.cancel.user:8100')",Long.class));
            assertEquals(0,held());
        }
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM qa_refund_authorization",Integer.class));
        assertEquals("SERVICE_UNAVAILABLE",assertThrows(ApiV1Exception.class,()->mutex.acquire(8100)).getCode());
        try(var blocker=source.getConnection(); var statement=blocker.createStatement()) {
            assertTrue(statement.executeQuery("SELECT GET_LOCK('morrow.cancel.user:8200',0)").next());
            long start=System.nanoTime();
            var error=assertThrows(ApiV1Exception.class,()->transaction.executeWithoutResult(status->{mutex.acquire(8200);jdbc.update("INSERT INTO qa_refund_authorization VALUES(8200,8200,19900)");}));
            assertEquals("SERVICE_UNAVAILABLE",error.getCode());
            assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-start)>=2500);
            assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM qa_refund_authorization",Integer.class));
            assertTrue(statement.executeQuery("SELECT RELEASE_LOCK('morrow.cancel.user:8200')").next());
        }
        assertEquals(0,held());
    }

    @Test void failedAuthorizationRollsBackBothClaimsAndOriginalKeyCanRetry() throws Exception {
        long before=counter("lock_deadlocks");
        var service=service(mapper,null,false);
        failApproval.set(true);
        assertEquals("IllegalStateException",request(service,9000,9000,"cancel fixture"));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM checkout_order_operation",Integer.class));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM qa_refund_authorization",Integer.class));
        assertEquals(0,held());
        assertEquals("ok",request(service,9000,9000,"cancel fixture"));
        assertEquals("ok",request(service,9000,9000,"cancel fixture"));
        assertEquals("IDEMPOTENCY_CONFLICT",request(service,9000,9000,"different request"));
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM checkout_order_operation WHERE status='COMPLETED'",Integer.class));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM qa_refund_authorization",Integer.class));
        assertEquals(0,held());
        assertEquals(0,counter("lock_deadlocks")-before);
    }

    private PaidOrderCancellationService service(CheckoutMapper checkout,Class<?> baseline,boolean delay) throws Exception {
        var orders=mock(ConsumerOrderQueryMapper.class);
        when(orders.selectOwnedOrderForUpdate(anyLong(),anyLong())).thenAnswer(c->order(c.getArgument(0),c.getArgument(1)));
        when(orders.selectOwnedOrder(anyLong(),anyLong())).thenAnswer(c->order(c.getArgument(0),c.getArgument(1)));
        var item=new OrderItem(); item.setOrderItemId(11L); item.setCount(1);
        when(orders.selectOwnedOrderItems(anyList(),anyLong())).thenReturn(List.of(item));
        // Preserve the real nested INSERT that participated in the cloud deadlock.
        var aftersales=mock(ConsumerAftersaleService.class);
        var eligibility=new AftersaleEligibilityVO();
        eligibility.setItems(List.of(new AftersaleEligibilityVO.Item("11","22","fixture",null,19900L,1,List.of("REFUND_ONLY"),false,List.of(),null)));
        when(aftersales.eligibility(any(),anyString())).thenReturn(eligibility);
        when(aftersales.apply(any(),any(),anyString())).thenAnswer(c->{
            if(delay) Thread.sleep(300);
            var identity=(UserInfoInTokenBO)c.getArgument(0);
            var request=(AftersaleApplyRequest)c.getArgument(1);
            var operation=new CheckoutOrderOperation();operation.setUserId(identity.getUserId());
            operation.setOperationPath("/mall4cloud_order/a/aftersales");operation.setIdempotencyKey(c.getArgument(2));operation.setRequestDigest("d".repeat(64));
            mapper.insertOrderOperation(operation);
            assertEquals(1,mapper.completeOrderOperation(identity.getUserId(),operation.getOperationPath(),operation.getIdempotencyKey(),"{}"));
            return after(Long.parseLong(request.getOrderId()));
        });
        when(aftersales.detail(any(),anyString())).thenAnswer(c->after(Long.parseLong(c.getArgument(1))));
        var approval=mock(MerchantAftersaleService.class);
        doAnswer(c->{jdbc.update("INSERT INTO qa_refund_authorization VALUES(?,?,?)",c.getArgument(0),c.getArgument(1),19900);if(failApproval.compareAndSet(true,false)) throw new IllegalStateException("simulated authorization failure");return null;}).when(approval).approveUnshippedCancellation(anyLong(),anyLong());
        var original=baseline==null ? new PaidOrderCancellationTransaction(checkout,orders,guards,aftersales,approval,new ObjectMapper(),mutex)
                : (PaidOrderCancellationTransaction)baseline.getConstructor(CheckoutMapper.class,ConsumerOrderQueryMapper.class,AftersaleMapper.class,ConsumerAftersaleService.class,MerchantAftersaleService.class,ObjectMapper.class).newInstance(checkout,orders,guards,aftersales,approval,new ObjectMapper());
        var group=new CheckoutPaymentGroupVO();group.setPaymentGroupId("qa-group");
        if(checkout==mapper) { // Delegate all SQL except the group projection, whose services are out of scope.
            checkout=mock(CheckoutMapper.class,delegatesTo(mapper));
            original=new PaidOrderCancellationTransaction(checkout,orders,guards,aftersales,approval,new ObjectMapper(),mutex);
        }
        doReturn(group).when(checkout).getPaymentGroupByOrder(anyLong(),anyLong());
        var proxy=new ProxyFactory(original);
        proxy.addAdvice((MethodInterceptor)invocation->{
            if(!invocation.getMethod().isAnnotationPresent(GlobalLock.class)) return invocation.proceed();
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());RootContext.bindGlobalLockFlag();
            try {return invocation.proceed();} finally {RootContext.unbindGlobalLockFlag();}
        });
        var advice=new TransactionInterceptor();advice.setTransactionManager(new DataSourceTransactionManager(source));
        advice.setTransactionAttributeSource(new AnnotationTransactionAttributeSource());proxy.addAdvice(advice);
        return new PaidOrderCancellationService((PaidOrderCancellationTransaction)proxy.getProxy());
    }
    private List<String> wave(PaidOrderCancellationService service,int orders,int copies,int offset,boolean sameUser) throws Exception {
        var pool=Executors.newFixedThreadPool(orders*copies);var start=new CyclicBarrier(orders*copies);
        try {
            var tasks=new ArrayList<Future<String>>();
            for(int i=0;i<orders;i++) for(int j=0;j<copies;j++) {long id=offset+i,uid=sameUser?offset:id;
                tasks.add(pool.submit(()->{start.await(20,TimeUnit.SECONDS);return request(service,id,uid,"cancel fixture");}));}
            var results=new ArrayList<String>();for(var task:tasks) results.add(task.get(40,TimeUnit.SECONDS));return results;
        } finally {pool.shutdownNow();assertTrue(pool.awaitTermination(15,TimeUnit.SECONDS));}
    }
    private String request(PaidOrderCancellationService service,long order,long user,String reason) {
        var identity=new UserInfoInTokenBO();identity.setUserId(user);identity.setSysType(0);AuthUserContext.set(identity);
        try {var body=new CancelOrderRequest();body.setVersion(4);body.setReason(reason);
            var value=service.cancel(order,body,"r6-cancel-key-"+order);
            assertEquals(Long.toString(order),value.orderId());return "ok";
        } catch(ApiV1Exception e) {return e.getCode();}
        catch(RuntimeException e) {for(Throwable cause=e;cause!=null;cause=cause.getCause()) if(cause instanceof java.sql.SQLException sql)return "SQL_"+sql.getErrorCode();return e.getClass().getSimpleName();}
        finally {AuthUserContext.clean();}
    }
    private Order order(long id,long user) {var order=new Order();order.setOrderId(id);order.setUserId(user);order.setVersion(4L);order.setStatus(2);order.setIsPayed(1);return order;}
    private AftersaleVO after(long id) {var after=new AftersaleVO();after.setAftersaleId(Long.toString(id));after.setOrderId(Long.toString(id));after.setStatus("REFUNDING");return after;}
    private long counter(String metric) {return jdbc.queryForObject("SELECT COUNT FROM information_schema.innodb_metrics WHERE NAME=?",Long.class,metric);}
    private int held() {return jdbc.queryForObject("SELECT COUNT(*) FROM performance_schema.metadata_locks WHERE OBJECT_TYPE='USER LEVEL LOCK' AND OBJECT_NAME LIKE 'morrow.cancel.user:%'",Integer.class);}
}
