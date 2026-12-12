package com.mall4j.cloud.multishop.service;

import com.mall4j.cloud.api.multishop.dto.*;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

/** Real SQL locks and rollback; distributed participation is checked separately on local MySQL/Seata. */
public class ActivityTransactionServiceTest {
 private JdbcTemplate jdbc;private TransactionTemplate tx;private ActivityTransactionService service;
 public static Timestamp utc(int ignored){return Timestamp.valueOf(LocalDateTime.now(ZoneOffset.UTC));}
 public static String format(Timestamp value,String ignored){return value.toLocalDateTime().toInstant(ZoneOffset.UTC).toString();}
 @BeforeEach void setup(){
  var ds=new JdbcDataSource();ds.setURL("jdbc:h2:mem:"+UUID.randomUUID()+";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000");jdbc=new JdbcTemplate(ds);tx=new TransactionTemplate(new DataSourceTransactionManager(ds));
  jdbc.execute("CREATE ALIAS UTC_TIMESTAMP FOR 'com.mall4j.cloud.multishop.service.ActivityTransactionServiceTest.utc'");jdbc.execute("CREATE ALIAS DATE_FORMAT FOR 'com.mall4j.cloud.multishop.service.ActivityTransactionServiceTest.format'");
  jdbc.execute("CREATE TABLE morrow_marketing_activity(activity_id BIGINT PRIMARY KEY,version INT,status VARCHAR(16),starts_at TIMESTAMP,ends_at TIMESTAMP)");
  jdbc.execute("CREATE TABLE morrow_marketing_activity_sku(activity_id BIGINT,sku_id BIGINT,activity_price_fee BIGINT,activity_stock INT,reserved_stock INT DEFAULT 0,sold_stock INT DEFAULT 0,per_user_limit INT,version INT DEFAULT 1,PRIMARY KEY(activity_id,sku_id),CHECK(activity_stock>=reserved_stock+sold_stock))");
  jdbc.execute("CREATE TABLE morrow_marketing_activity_user_quota(activity_id BIGINT,sku_id BIGINT,user_id BIGINT,reserved_quantity INT DEFAULT 0,purchased_quantity INT DEFAULT 0,PRIMARY KEY(activity_id,sku_id,user_id))");
  jdbc.execute("CREATE TABLE morrow_marketing_activity_reservation(reservation_id BIGINT AUTO_INCREMENT PRIMARY KEY,business_key VARCHAR(128) UNIQUE,request_digest VARCHAR(64),user_id BIGINT,payment_group_id VARCHAR(100),activity_id BIGINT,sku_id BIGINT,quantity INT,unit_price_fee BIGINT,status VARCHAR(16),order_item_id BIGINT UNIQUE,updated_at TIMESTAMP,UNIQUE(payment_group_id,activity_id,sku_id))");
  jdbc.execute("CREATE TABLE morrow_activity_reservation_event(event_key VARCHAR(160) PRIMARY KEY,user_id BIGINT,order_item_id BIGINT,activity_id BIGINT,sku_id BIGINT,quantity INT,type VARCHAR(16),payment_group_id VARCHAR(100))");
  jdbc.update("INSERT INTO morrow_marketing_activity VALUES(1,1,'ACTIVE',?,?)",Timestamp.valueOf(LocalDateTime.now(ZoneOffset.UTC).minusDays(1)),Timestamp.valueOf(LocalDateTime.now(ZoneOffset.UTC).plusDays(1)));
  jdbc.update("INSERT INTO morrow_marketing_activity_sku(activity_id,sku_id,activity_price_fee,activity_stock,per_user_limit) VALUES(1,10,800,5,3)");
  service=new ActivityTransactionService(jdbc);ReflectionTestUtils.setField(service,"enabled",true);
 }
 private ActivityReservationRequest request(long user,long item,String group,String source,int quantity){return new ActivityReservationRequest(user,group,source,List.of(new ActivityReservationRequest.Line(item,10L,1L,1,quantity,800)));}
 private void reserve(ActivityReservationRequest request){tx.executeWithoutResult(status->service.reserve(request));}
 private void settle(long user,long item,boolean consume){tx.executeWithoutResult(status->service.settle(new ActivitySettlementRequest(user,"business-event",List.of(item)),consume));}
 private long value(String table,String field){return jdbc.queryForObject("SELECT SUM("+field+") FROM "+table,Long.class);}
 @Test void duplicateReservationPaymentAndRefundPolicyPreserveCapacity(){
  var input=request(7,100,"group-old",null,2);reserve(input);reserve(input);assertEquals(2,value("morrow_marketing_activity_sku","reserved_stock"));
  settle(7,100,true);settle(7,100,true);settle(7,100,false);
  assertEquals(0,value("morrow_marketing_activity_sku","reserved_stock"));assertEquals(2,value("morrow_marketing_activity_sku","sold_stock"));assertEquals(2,value("morrow_marketing_activity_user_quota","purchased_quantity"));assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM morrow_activity_reservation_event",Long.class));
 }
 @Test void replacementRetainsOwnQuotaWithoutReleaseAndCancellationReleasesOnce(){
  reserve(request(7,100,"group-old",null,3));var offer=service.preview(new ActivityPreviewRequest(7L,10L,3,List.of(100L))).get(0);assertEquals(3,offer.remainingLimit());assertEquals(5,offer.availableQuantity());
  reserve(request(7,100,"group-new","group-old",3));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM morrow_activity_reservation_event WHERE type='RELEASE'",Long.class));
  settle(7,100,false);settle(7,100,false);assertEquals(0,value("morrow_marketing_activity_sku","reserved_stock"));assertEquals(0,value("morrow_marketing_activity_user_quota","reserved_quantity"));assertThrows(ApiV1Exception.class,()->reserve(request(7,100,"group-new","group-old",3)));
 }
 @Test void quotaFailureRollsBackStockAndReplacementFailurePreservesOriginalHold(){
  reserve(request(7,100,"group-old",null,3));assertThrows(ApiV1Exception.class,()->reserve(request(7,101,"group-other",null,1)));assertEquals(3,value("morrow_marketing_activity_sku","reserved_stock"));
  var invalid=new ActivityReservationRequest(7L,"group-new","group-old",List.of(new ActivityReservationRequest.Line(100L,10L,1L,2,2,700)));
  assertThrows(ApiV1Exception.class,()->reserve(invalid));assertEquals(3,value("morrow_marketing_activity_sku","reserved_stock"));assertEquals("group-old",jdbc.queryForObject("SELECT payment_group_id FROM morrow_marketing_activity_reservation",String.class));
 }
 @Test void competingUsersCannotOversell() throws Exception{
  var pool=Executors.newFixedThreadPool(2);var start=new CountDownLatch(1);try{
   List<Future<Boolean>> results=new ArrayList<>();for(long user:List.of(7L,8L))results.add(pool.submit(()->{start.await();try{reserve(request(user,user+100,"group-"+user,null,3));return true;}catch(ApiV1Exception rejected){return false;}}));start.countDown();int accepted=0;for(var r:results)if(r.get(20,TimeUnit.SECONDS))accepted++;assertEquals(1,accepted);assertEquals(3,value("morrow_marketing_activity_sku","reserved_stock"));assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM morrow_marketing_activity_reservation",Long.class));
  }finally{pool.shutdownNow();}
 }
 @Test void disabledCapabilityRejectsNewActivityHoldsButStillReleasesExistingOnes(){reserve(request(7,100,"group-old",null,2));ReflectionTestUtils.setField(service,"enabled",false);assertTrue(service.preview(new ActivityPreviewRequest(7L,10L,1,List.of())).isEmpty());assertThrows(ApiV1Exception.class,()->reserve(request(8,101,"group-new",null,1)));settle(7,100,false);assertEquals(0,value("morrow_marketing_activity_sku","reserved_stock"));}
}
