package com.mall4j.cloud.user.service;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import org.junit.jupiter.api.*;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import com.mall4j.cloud.common.cache.constant.UserCacheNames;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class ConsumerAddressServiceTest {
    private final ObjectMapper json=new ObjectMapper();
    private JdbcTemplate jdbc;
    private TransactionTemplate tx;
    private ConsumerAddressService service;
    private ConcurrentMapCacheManager caches;
    @BeforeEach void database() {
        var source=new DriverManagerDataSource("jdbc:h2:mem:"+UUID.randomUUID()+";MODE=MySQL;DATABASE_TO_LOWER=TRUE;NON_KEYWORDS=USER;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000","sa","");
        jdbc=new JdbcTemplate(source);tx=new TransactionTemplate(new DataSourceTransactionManager(source));
        jdbc.execute("CREATE TABLE user(user_id BIGINT PRIMARY KEY)");jdbc.update("INSERT INTO user VALUES(1),(2)");
        jdbc.execute("CREATE TABLE area(area_id BIGINT PRIMARY KEY,parent_id BIGINT,area_name VARCHAR(100),level INT)");
        jdbc.update("INSERT INTO area VALUES(61,6,'陕西省',1),(6101,61,'西安市',2),(610116,6101,'长安区',3),(62,6,'甘肃省',1)");
        jdbc.execute("CREATE TABLE user_addr(addr_id BIGINT AUTO_INCREMENT PRIMARY KEY,user_id BIGINT,consignee VARCHAR(100),mobile VARCHAR(30),province_id BIGINT,city_id BIGINT,area_id BIGINT,province VARCHAR(100),city VARCHAR(100),area VARCHAR(100),addr VARCHAR(500),post_code VARCHAR(20),is_default INT,version BIGINT DEFAULT 1 NOT NULL)");
        caches=new ConcurrentMapCacheManager(UserCacheNames.USER_DEFAULT_ADDR);service=new ConsumerAddressService(jdbc,caches);
    }
    private ObjectNode input() {
        ObjectNode in=json.createObjectNode();in.put("consignee","课程同学");in.put("mobile","19900000099");
        in.put("provinceId","61");in.put("cityId","6101");in.put("areaId","610116");
        in.put("province","陕西省");in.put("city","西安市");in.put("area","长安区");in.put("addr","本机合成收件地址");in.put("isDefault",0);return in;
    }
    private Map<String,Object> create() { return tx.execute(s -> service.write(1,input(),false)); }
    private ObjectNode update(Map<String,Object> row,int selected) {
        ObjectNode in=input();in.put("addrId",row.get("addrId").toString());in.put("version",((Number)row.get("version")).longValue());in.put("isDefault",selected);return in;
    }
    private String attempt(java.util.concurrent.Callable<?> task) {
        try { task.call();return "OK"; } catch(ApiV1Exception e) { return e.getCode(); } catch(Exception e) { throw new RuntimeException(e); }
    }
    @Test void defaultsHaveRealVersionsAndAStaleDemotedAddressCannotBeUpdated() {
        var first=create();var second=create();assertEquals(1L,first.get("version"));assertEquals(1L,first.get("isDefault"));assertEquals(0L,second.get("isDefault"));
        tx.execute(s -> service.write(1,update(second,1),true));
        var demoted=service.get(1,Long.parseLong(first.get("addrId").toString()));assertEquals(2L,demoted.get("version"));assertEquals(0L,demoted.get("isDefault"));
        assertEquals("VERSION_CONFLICT",attempt(() -> tx.execute(s -> service.write(1,update(first,0),true))));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM user_addr WHERE is_default=1",Integer.class));
    }
    @Test void sameVersionConcurrentUpdatesHaveExactlyOneWinner() throws Exception {
        var row=create();var start=new CountDownLatch(1);var pool=Executors.newFixedThreadPool(2);
        try {
            List<Future<String>> replies=new ArrayList<>();
            for(int i=0;i<2;i++) replies.add(pool.submit(() -> {start.await();return attempt(() -> tx.execute(s -> service.write(1,update(row,1),true)));}));
            start.countDown();var results=List.of(replies.get(0).get(15,TimeUnit.SECONDS),replies.get(1).get(15,TimeUnit.SECONDS));
            assertEquals(1,Collections.frequency(results,"OK"));assertEquals(1,Collections.frequency(results,"VERSION_CONFLICT"));
            assertEquals(2L,service.list(1).get(0).get("version"));
        } finally { pool.shutdownNow(); }
    }
    @Test void concurrentCreatesCannotExceedTenOrLoseTheDefault() throws Exception {
        for(int i=0;i<9;i++) create();var pool=Executors.newFixedThreadPool(2);var start=new CountDownLatch(1);
        try {
            var a=pool.submit(() -> {start.await();return attempt(this::create);});var b=pool.submit(() -> {start.await();return attempt(this::create);});start.countDown();
            var results=List.of(a.get(15,TimeUnit.SECONDS),b.get(15,TimeUnit.SECONDS));assertTrue(results.contains("OK"));assertTrue(results.contains("ADDRESS_LIMIT"));
            assertEquals(10,service.list(1).size());assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM user_addr WHERE is_default=1",Integer.class));
        } finally { pool.shutdownNow(); }
    }
    @Test void foreignAddressesAreHiddenAndDefaultDeletionIsRejected() {
        var a=create();long id=Long.parseLong(a.get("addrId").toString());
        assertEquals("NOT_FOUND",attempt(() -> service.get(2,id)));
        assertEquals("NOT_FOUND",attempt(() -> tx.execute(s -> service.write(2,update(a,1),true))));
        assertEquals("NOT_FOUND",attempt(() -> tx.execute(s -> {service.delete(2,id,1);return null;})));
        assertEquals("DEFAULT_ADDRESS_REQUIRED",attempt(() -> tx.execute(s -> {service.delete(1,id,1);return null;})));
        var b=create();long other=Long.parseLong(b.get("addrId").toString());
        assertEquals("VERSION_CONFLICT",attempt(() -> tx.execute(s -> {service.delete(1,other,2);return null;})));
        tx.execute(s -> {service.delete(1,other,1);return null;});assertEquals(1,service.list(1).size());
    }
    @Test void rejectsInvalidTypesUnknownIdentityAndMismatchedRegionsWithoutWriting() {
        for(String name:List.of("userId","version","addrId")) {var in=input();in.put(name,"1");assertEquals("VALIDATION_FAILED",attempt(() -> tx.execute(s -> service.write(1,in,false))));}
        var numeric=input();numeric.put("provinceId",61);assertEquals("VALIDATION_FAILED",attempt(() -> tx.execute(s -> service.write(1,numeric,false))));
        var decimal=input();decimal.put("isDefault",1.0);assertEquals("VALIDATION_FAILED",attempt(() -> tx.execute(s -> service.write(1,decimal,false))));
        var hierarchy=input();hierarchy.put("provinceId","62");hierarchy.put("province","甘肃省");assertEquals("REGION_INVALID",attempt(() -> tx.execute(s -> service.write(1,hierarchy,false))));
        var name=input();name.put("area","其他区");assertEquals("REGION_INVALID",attempt(() -> tx.execute(s -> service.write(1,name,false))));assertTrue(service.list(1).isEmpty());
    }
    @Test void cacheEvictionRunsAfterCommitAndNotAfterRollback() {
        var cache=caches.getCache(UserCacheNames.USER_DEFAULT_ADDR);cache.put(1L,"old");
        tx.execute(s -> {service.write(1,input(),false);assertEquals("old",cache.get(1L,String.class));s.setRollbackOnly();return null;});
        assertEquals("old",cache.get(1L,String.class));assertTrue(service.list(1).isEmpty());create();assertNull(cache.get(1L));
    }
    @Test void legacyUnknownIdsRemainExplicitAndPublicAreaLevelsAreNormalized() throws Exception {
        jdbc.update("INSERT INTO user_addr(user_id,consignee,mobile,province,city,area,addr,is_default) VALUES(1,'旧地址','19900000099','陕西省','西安市','长安区','旧地址原文',1)");
        var data=new ObjectMapper().setSerializationInclusion(JsonInclude.Include.NON_EMPTY).valueToTree(service.list(1).get(0));
        assertTrue(data.has("provinceId"));assertTrue(data.get("provinceId").isNull());assertFalse(data.get("unavailableReason").asText().isBlank());
        assertEquals("0",service.areas("0").get(0).get("parentId"));assertEquals(0,service.areas("0").get(0).get("level"));assertEquals(2,service.areas("6101").get(0).get("level"));
    }
}
