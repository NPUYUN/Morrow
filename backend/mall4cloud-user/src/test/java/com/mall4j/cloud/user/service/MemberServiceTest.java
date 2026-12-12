package com.mall4j.cloud.user.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.api.auth.feign.AccountFeignClient;
import com.mall4j.cloud.api.auth.vo.AuthAccountVO;
import com.mall4j.cloud.common.cache.constant.UserCacheNames;
import com.mall4j.cloud.common.security.BusinessAccess;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import org.junit.jupiter.api.*;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionTemplate;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

/** Exercises real row locks and Spring transaction boundaries, rather than calling annotated methods unproxied. */
public class MemberServiceTest {
    private JdbcTemplate jdbc;private MemberService target,service;private TransactionTemplate tx;
    private ConcurrentMapCacheManager caches;private final ObjectMapper json=new ObjectMapper();
    public static String format(Timestamp value,String ignored){return value.toLocalDateTime().toInstant(ZoneOffset.UTC).toString();}
    public static Timestamp utc(int ignored){return Timestamp.valueOf(LocalDateTime.now(ZoneOffset.UTC));}
    @BeforeEach void setup(){
        var source=new DriverManagerDataSource("jdbc:h2:mem:"+UUID.randomUUID()+";MODE=MySQL;DATABASE_TO_LOWER=TRUE;NON_KEYWORDS=USER;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000","sa","");
        jdbc=new JdbcTemplate(source);var manager=new DataSourceTransactionManager(source);tx=new TransactionTemplate(manager);
        jdbc.execute("CREATE ALIAS DATE_FORMAT FOR 'com.mall4j.cloud.user.service.MemberServiceTest.format'");
        jdbc.execute("CREATE ALIAS UTC_TIMESTAMP FOR 'com.mall4j.cloud.user.service.MemberServiceTest.utc'");
        jdbc.execute("CREATE TABLE user(user_id BIGINT PRIMARY KEY,nick_name VARCHAR(30),status INT,create_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP,update_time TIMESTAMP)");
        jdbc.execute("CREATE TABLE morrow_member_level(member_level_id BIGINT PRIMARY KEY,name VARCHAR(30),status INT,version INT DEFAULT 1)");
        jdbc.execute("CREATE TABLE morrow_member_profile(user_id BIGINT PRIMARY KEY,member_level_id BIGINT DEFAULT 1,version INT DEFAULT 1)");
        jdbc.execute("CREATE TABLE consumer_profile(user_id BIGINT PRIMARY KEY,version INT DEFAULT 1)");
        jdbc.execute("CREATE TABLE morrow_member_audit(actor_id BIGINT,resource_id BIGINT,resource_type VARCHAR(20),before_json JSON,after_json JSON,reason VARCHAR(200))");
        jdbc.update("INSERT INTO user(user_id,nick_name,status) VALUES(1,'Original',1)");jdbc.update("INSERT INTO morrow_member_level(member_level_id,name,status) VALUES(1,'Basic',1)");
        var access=mock(BusinessAccess.class);var actor=new UserInfoInTokenBO();actor.setUserId(99L);actor.setSysType(2);
        when(access.require(eq(2),anyString(),anyInt())).thenReturn(actor);
        var auth=mock(AccountFeignClient.class);var account=new AuthAccountVO();account.setUsername("19900000001");
        when(auth.getByUserIdAndSysType(1L,0,null)).thenReturn(ServerResponseEntity.success(account));
        var points=mock(PointsLedgerService.class);when(points.account(1L)).thenReturn(Map.of("availablePoints",0));
        caches=new ConcurrentMapCacheManager(UserCacheNames.USER_INFO);
        target=new MemberService(jdbc,access,auth,points,json,caches);
        var factory=new ProxyFactory(target);factory.setProxyTargetClass(true);
        factory.addAdvice(new TransactionInterceptor(manager,new AnnotationTransactionAttributeSource()));service=(MemberService)factory.getProxy();
    }
    @Test void concurrentManagementReadsInitializeOnlyOneProfileUnderTheOuterTransaction() throws Exception {
        var start=new CountDownLatch(1);var executor=Executors.newFixedThreadPool(2);
        try{List<Future<Map<String,Object>>> results=new ArrayList<>();for(int i=0;i<2;i++)results.add(executor.submit(()->{start.await();return service.detail(1);}));
            start.countDown();for(var result:results)assertEquals("1",result.get(15,TimeUnit.SECONDS).get("memberLevelId"));
            assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM morrow_member_profile",Integer.class));
        }finally{executor.shutdownNow();}
    }
    private com.fasterxml.jackson.databind.JsonNode update(){return json.createObjectNode().put("nickname","Changed").put("memberLevelId","1").put("status",1).put("reason","fixture").put("version",1);}
    @Test void committedManagementWriteEvictsTheCachedUserAfterCommit(){
        caches.getCache(UserCacheNames.USER_INFO).put(1L,"Original");
        tx.executeWithoutResult(status->{target.update(1,update());assertNotNull(caches.getCache(UserCacheNames.USER_INFO).get(1L));});
        assertNull(caches.getCache(UserCacheNames.USER_INFO).get(1L));assertEquals("Changed",jdbc.queryForObject("SELECT nick_name FROM user WHERE user_id=1",String.class));
    }
    @Test void rolledBackManagementWritePreservesOriginalUserCacheAndDatabase(){
        caches.getCache(UserCacheNames.USER_INFO).put(1L,"Original");
        tx.executeWithoutResult(status->{target.update(1,update());status.setRollbackOnly();});
        assertEquals("Original",caches.getCache(UserCacheNames.USER_INFO).get(1L,String.class));assertEquals("Original",jdbc.queryForObject("SELECT nick_name FROM user WHERE user_id=1",String.class));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM morrow_member_profile",Integer.class));
    }
}
