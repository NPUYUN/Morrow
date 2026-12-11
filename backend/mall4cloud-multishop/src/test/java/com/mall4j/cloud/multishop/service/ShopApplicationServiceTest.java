package com.mall4j.cloud.multishop.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.api.auth.dto.MerchantProvisionRequest;
import com.mall4j.cloud.api.auth.feign.MerchantProvisionFeignClient;
import com.mall4j.cloud.api.biz.feign.FileReferenceFeignClient;
import com.mall4j.cloud.api.biz.vo.FileReferenceVO;
import com.mall4j.cloud.api.leaf.feign.SegmentFeignClient;
import com.mall4j.cloud.api.product.feign.CategoryFeignClient;
import com.mall4j.cloud.api.product.vo.CategoryVO;
import com.mall4j.cloud.api.user.feign.ConsumerMessageFeignClient;
import com.mall4j.cloud.api.multishop.vo.MerchantActivationContext;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.BusinessAccess;
import com.mall4j.cloud.multishop.controller.WorkbenchApplicationController;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.support.TransactionTemplate;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

public class ShopApplicationServiceTest {
    private final ObjectMapper json=new ObjectMapper();
    private final JdbcTemplate jdbc=mock(JdbcTemplate.class);
    private final BusinessAccess access=mock(BusinessAccess.class);
    private final SegmentFeignClient leaf=mock(SegmentFeignClient.class);
    private final FileReferenceFeignClient files=mock(FileReferenceFeignClient.class);
    private final CategoryFeignClient categories=mock(CategoryFeignClient.class);
    private final MerchantProvisionFeignClient auth=mock(MerchantProvisionFeignClient.class);
    private final ConsumerMessageFeignClient messages=mock(ConsumerMessageFeignClient.class);
    private final ShopApplicationService service=new ShopApplicationService(jdbc,json,access,leaf,files,categories,auth,messages);

    private Map<String,Object> application() throws Exception {
        Map<String,Object> row=new LinkedHashMap<>();row.put("application_id",55L);row.put("applicant_user_id",1L);row.put("status","SUBMITTED");row.put("version",2);row.put("merchant_activated",0);
        row.put("submitted_time","2026-12-11T00:00:00Z");row.put("decision_time",null);row.put("shop_id",null);row.put("rejection_reason",null);row.put("merchant_username",null);
        row.put("details",json.writeValueAsString(Map.of("shopName","Fixture Shop","contactName","Fixture Owner","contactPhone","19900000001","categoryIds",List.of("3"),"description","Fixture description","businessAddress","Fixture address","qualificationFileIds",List.of("88"))));return row;
    }
    @Test void approvesWithADefaultAccountThatCanRepresentTheFullLeafRange() throws Exception {
        var actor=new UserInfoInTokenBO();actor.setUserId(99L);actor.setSysType(2);when(access.require(2,"/p/shop_applications/55/review",2)).thenReturn(actor);
        var row=application();when(jdbc.queryForList(anyString(),any(Object[].class))).thenAnswer(call->call.<String>getArgument(0).startsWith("SELECT action,")?List.of():List.of(row));
        when(jdbc.queryForObject(anyString(),eq(Long.class),any(Object[].class))).thenReturn(0L);
        when(jdbc.update(anyString(),any(Object[].class))).thenAnswer(call->{if(call.<String>getArgument(0).startsWith("UPDATE morrow_shop_application SET status=")){row.put("status","APPROVED");row.put("version",3);row.put("shop_id",Long.MAX_VALUE);row.put("merchant_user_id",44L);row.put("merchant_username","s"+Long.toString(Long.MAX_VALUE,36));}return 1;});
        when(leaf.getSegmentId("mall4cloud-shop-detail")).thenReturn(ServerResponseEntity.success(Long.MAX_VALUE));when(leaf.getSegmentId("mall4cloud-multishop-user")).thenReturn(ServerResponseEntity.success(44L));
        var category=new CategoryVO();category.setCategoryId(3L);category.setLevel(2);category.setParentId(2L);when(categories.consumerCategory(anyLong())).thenReturn(ServerResponseEntity.success(category));
        var ready=new FileReferenceVO();ready.setFileId(88L);ready.setPrivateFile(true);ready.setScanState("CLEAN");ready.setStatus("READY");when(files.claim(any())).thenReturn(ServerResponseEntity.success(List.of(ready)));
        when(auth.provision(any())).thenReturn(ServerResponseEntity.success(true));when(messages.accept(any())).thenReturn(ServerResponseEntity.success("91"));
        var decision=json.createObjectNode().put("decision","APPROVE").put("reason","Fixture approval").put("version",2);
        var result=service.review(55,decision,"fixture-approve-0001");
        var request=ArgumentCaptor.forClass(MerchantProvisionRequest.class);verify(auth).provision(request.capture());
        assertTrue(request.getValue().userName().matches("[A-Za-z][A-Za-z0-9_]{3,15}"));assertEquals(Long.MAX_VALUE,request.getValue().shopId());assertEquals("APPROVED",result.get("status"));
        assertEquals(request.getValue().userName(),result.get("merchantUserName"));
    }
    @Test void workbenchUsesTheCompleteRealApplicationProjection() throws Exception {
        var row=application();when(jdbc.queryForList(contains("WHERE status<>'DRAFT'"))).thenReturn(List.of(row));
        when(jdbc.queryForObject("SELECT COUNT(*) FROM morrow_shop_application WHERE status='SUBMITTED'",Long.class)).thenReturn(1L);
        var result=new WorkbenchApplicationController(jdbc,service).facts().getData();
        assertEquals(1L,result.get("pendingApplications"));var recent=(List<?>)result.get("recentApplications");var item=(Map<?,?>)recent.get(0);
        assertTrue(item.keySet().containsAll(List.of("applicationId","contactName","contactPhone","categoryIds","description","businessAddress","qualificationFileIds","decisionAt","rejectionReason","merchantUserName","merchantActivated")));
        assertEquals("Fixture Owner",item.get("contactName"));assertEquals(List.of("88"),item.get("qualificationFileIds"));assertNull(item.get("decisionAt"));assertEquals(false,item.get("merchantActivated"));
    }

    public static String format(Timestamp value,String ignored){return value==null?null:value.toLocalDateTime().toInstant(ZoneOffset.UTC).toString();}
    public static Timestamp utc(int ignored){return Timestamp.valueOf(LocalDateTime.now(ZoneOffset.UTC));}
    private record ActivationFixture(JdbcTemplate database,TransactionTemplate tx,ShopApplicationService service,ShopDetailService shops) { }
    private ActivationFixture activationFixture() throws Exception {
        var source=new DriverManagerDataSource("jdbc:h2:mem:"+UUID.randomUUID()+";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1","sa","");
        var database=new JdbcTemplate(source);var tx=new TransactionTemplate(new DataSourceTransactionManager(source));
        database.execute("CREATE ALIAS DATE_FORMAT FOR 'com.mall4j.cloud.multishop.service.ShopApplicationServiceTest.format'");
        database.execute("CREATE ALIAS UTC_TIMESTAMP FOR 'com.mall4j.cloud.multishop.service.ShopApplicationServiceTest.utc'");
        database.execute("CREATE TABLE morrow_shop_application(application_id BIGINT PRIMARY KEY,applicant_user_id BIGINT,details_json VARCHAR(3000),status VARCHAR(20),version INT,submitted_at TIMESTAMP,decision_at TIMESTAMP,rejection_reason VARCHAR(500),shop_id BIGINT,merchant_user_id BIGINT,merchant_username VARCHAR(16),merchant_activated INT)");
        database.execute("CREATE TABLE shop_detail(shop_id BIGINT PRIMARY KEY,onboarding_pending INT,shop_status INT,update_time TIMESTAMP)");
        database.execute("CREATE TABLE morrow_shop_settings(shop_id BIGINT PRIMARY KEY,version INT)");
        database.execute("CREATE TABLE morrow_shop_application_audit(application_id BIGINT,actor_sys_type INT,actor_id BIGINT,action VARCHAR(20),version INT,reason VARCHAR(500),details_json JSON)");
        database.update("INSERT INTO morrow_shop_application(application_id,applicant_user_id,details_json,status,version,shop_id,merchant_user_id,merchant_username,merchant_activated) VALUES(55,1,?,'APPROVED',1,100,44,'fixture_shop',0)",application().get("details"));
        database.update("INSERT INTO shop_detail(shop_id,onboarding_pending,shop_status) VALUES(100,1,0)");database.update("INSERT INTO morrow_shop_settings VALUES(100,1)");
        var coordinator=new ShopApplicationService(database,json,access,leaf,files,categories,auth,messages);var shops=mock(ShopDetailService.class);
        org.springframework.test.util.ReflectionTestUtils.setField(coordinator,"shopDetails",shops);
        when(messages.accept(any())).thenReturn(ServerResponseEntity.success("91"));
        return new ActivationFixture(database,tx,coordinator,shops);
    }
    @Test void activationAndOriginalReplayClearTheShopCacheOnlyAfterCommit() throws Exception {
        var fixture=activationFixture();var context=new MerchantActivationContext(55,1,100,44,"fixture_shop",false);
        fixture.tx().executeWithoutResult(status->{assertTrue(fixture.service().activate(context));verifyNoInteractions(fixture.shops());});
        verify(fixture.shops()).removeCacheByShopId(100L);
        fixture.tx().executeWithoutResult(status->assertTrue(fixture.service().activate(context)));
        verify(fixture.shops(),times(2)).removeCacheByShopId(100L);
        assertEquals(1,fixture.database().queryForObject("SELECT shop_status FROM shop_detail WHERE shop_id=100",Integer.class));
        assertEquals(1,fixture.database().queryForObject("SELECT COUNT(*) FROM morrow_shop_application_audit",Integer.class));verify(messages).accept(any());
    }
    @Test void failedActivationTransactionKeepsTheOriginalClosedShopAndCache() throws Exception {
        var fixture=activationFixture();var context=new MerchantActivationContext(55,1,100,44,"fixture_shop",false);
        fixture.tx().executeWithoutResult(status->{assertTrue(fixture.service().activate(context));status.setRollbackOnly();});
        verifyNoInteractions(fixture.shops());assertEquals(0,fixture.database().queryForObject("SELECT shop_status FROM shop_detail WHERE shop_id=100",Integer.class));
        assertEquals(0,fixture.database().queryForObject("SELECT merchant_activated FROM morrow_shop_application WHERE application_id=55",Integer.class));
        assertEquals(0,fixture.database().queryForObject("SELECT COUNT(*) FROM morrow_shop_application_audit",Integer.class));
    }
}
