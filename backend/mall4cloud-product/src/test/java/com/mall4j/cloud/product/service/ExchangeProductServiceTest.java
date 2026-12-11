package com.mall4j.cloud.product.service;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.api.product.dto.*;
import com.mall4j.cloud.api.product.vo.ProductAvailabilityVO;
import com.mall4j.cloud.api.leaf.feign.SegmentFeignClient;
import com.mall4j.cloud.common.security.BusinessAccess;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class ExchangeProductServiceTest {
 private JdbcTemplate jdbc;private TransactionTemplate tx;private ExchangeProductService service;
 @BeforeEach void setup(){
  var ds=new DriverManagerDataSource("jdbc:h2:mem:"+UUID.randomUUID()+";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000","sa","");jdbc=new JdbcTemplate(ds);tx=new TransactionTemplate(new DataSourceTransactionManager(ds));
  jdbc.execute("CREATE TABLE morrow_exchange_product(exchange_product_id BIGINT PRIMARY KEY,sku_id BIGINT,points_required BIGINT,exchange_stock INT,reserved_stock INT DEFAULT 0,sold_stock INT DEFAULT 0,per_user_limit INT,status INT,deleted INT DEFAULT 0,version INT DEFAULT 1,CHECK(exchange_stock>=reserved_stock+sold_stock))");
  jdbc.execute("CREATE TABLE sku(sku_id BIGINT PRIMARY KEY,spu_id BIGINT,sku_name VARCHAR(40),status INT,img_url VARCHAR(100))");jdbc.execute("CREATE TABLE spu(spu_id BIGINT PRIMARY KEY,shop_id BIGINT,name VARCHAR(40),main_img_url VARCHAR(100),status INT,review_status VARCHAR(16))");jdbc.execute("CREATE TABLE sku_stock(sku_id BIGINT PRIMARY KEY,stock INT)");
  jdbc.execute("CREATE TABLE morrow_exchange_user_quota(exchange_product_id BIGINT,user_id BIGINT,reserved_quantity INT DEFAULT 0,purchased_quantity INT DEFAULT 0,PRIMARY KEY(exchange_product_id,user_id))");jdbc.execute("CREATE TABLE morrow_exchange_reservation(order_item_id BIGINT PRIMARY KEY,user_id BIGINT,exchange_product_id BIGINT,payment_group_id VARCHAR(100) UNIQUE,quantity INT,points_required BIGINT,status VARCHAR(16))");jdbc.execute("CREATE TABLE morrow_exchange_reservation_event(event_key VARCHAR(120) PRIMARY KEY,order_item_id BIGINT,user_id BIGINT,exchange_product_id BIGINT,quantity INT,type VARCHAR(16))");
  jdbc.update("INSERT INTO sku VALUES(10,20,'SKU',1,'/test.png')");jdbc.update("INSERT INTO spu VALUES(20,30,'Product','/test.png',1,'APPROVED')");jdbc.update("INSERT INTO sku_stock VALUES(10,100)");jdbc.update("INSERT INTO morrow_exchange_product(exchange_product_id,sku_id,points_required,exchange_stock,per_user_limit,status) VALUES(1,10,100,5,3,1)");var availability=mock(ProductAvailabilityService.class);var available=new ProductAvailabilityVO();available.setAvailable(true);when(availability.getSpuSaleability(20L)).thenReturn(available);service=new ExchangeProductService(jdbc,new ObjectMapper(),availability,mock(BusinessAccess.class),mock(SegmentFeignClient.class));
 }
 private ExchangeReserveRequest request(long user,long item,int quantity){return new ExchangeReserveRequest(user,1,item,"exchange-"+item,quantity,1,quantity*100L);}
 private void reserve(ExchangeReserveRequest request){tx.executeWithoutResult(status->service.reserve(request));}
 private void settle(long user,long item,boolean consume){tx.executeWithoutResult(status->service.settle(new ExchangeSettlementRequest(user,item,"exchange-"+item),consume));}
 @Test void duplicateConfirmationConsumesCapacityOnlyOnce(){reserve(request(7,100,2));reserve(request(7,100,2));settle(7,100,true);settle(7,100,true);assertEquals(0,jdbc.queryForObject("SELECT reserved_stock FROM morrow_exchange_product",Integer.class));assertEquals(2,jdbc.queryForObject("SELECT sold_stock FROM morrow_exchange_product",Integer.class));assertEquals(2,jdbc.queryForObject("SELECT purchased_quantity FROM morrow_exchange_user_quota",Integer.class));assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM morrow_exchange_reservation_event",Integer.class));}
 @Test void quotaRejectionRollsBackCapacityAndReleaseRestoresPendingHold(){reserve(request(7,100,3));assertThrows(ApiV1Exception.class,()->reserve(request(7,101,1)));assertEquals(3,jdbc.queryForObject("SELECT reserved_stock FROM morrow_exchange_product",Integer.class));settle(7,100,false);settle(7,100,false);assertEquals(0,jdbc.queryForObject("SELECT reserved_stock FROM morrow_exchange_product",Integer.class));assertEquals(0,jdbc.queryForObject("SELECT reserved_quantity FROM morrow_exchange_user_quota",Integer.class));}
 @Test void changedPriceVersionAndForeignOwnerCannotMutateAnOriginalIntent(){reserve(request(7,100,1));assertThrows(ApiV1Exception.class,()->reserve(request(8,100,1)));assertThrows(ApiV1Exception.class,()->reserve(new ExchangeReserveRequest(7,1,101,"exchange-101",1,2,100)));assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM morrow_exchange_reservation",Integer.class));assertThrows(ApiV1Exception.class,()->settle(8,100,true));}
 @Test void concurrentBuyersCannotExceedTheSameExchangeCapacity() throws Exception {var pool=Executors.newFixedThreadPool(2);var start=new CountDownLatch(1);try{List<Future<Boolean>> results=new ArrayList<>();for(long user:List.of(7L,8L))results.add(pool.submit(()->{start.await();try{reserve(request(user,user+100,3));return true;}catch(ApiV1Exception rejected){return false;}}));start.countDown();int accepted=0;for(var result:results)if(result.get(15,TimeUnit.SECONDS))accepted++;assertEquals(1,accepted);assertEquals(3,jdbc.queryForObject("SELECT reserved_stock FROM morrow_exchange_product",Integer.class));}finally{pool.shutdownNow();}}
}
