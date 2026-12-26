package com.mall4j.cloud.order.mapper;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Date;
import java.util.Map;

import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.scripting.defaults.DefaultParameterHandler;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.type.DateTypeHandler;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AftersaleMapperSqlContractTest {
    private String mapperXml() throws Exception {
        try(var input=new ClassPathResource("mapper/AftersaleMapper.xml").getInputStream()){
            return new String(input.readAllBytes(),StandardCharsets.UTF_8);
        }
    }
    private String statement(String xml,String tag,String id){
        Matcher matcher=Pattern.compile("<"+tag+"\\s+id=\""+id+"\"[^>]*>(.*?)</"+tag+">",Pattern.DOTALL).matcher(xml);
        assertTrue(matcher.find(),"missing mapper statement: "+id);return matcher.group(1);
    }

    @Test void merchantReadsAndMutationsStayShopScopedAndUseVersionCompareAndSet() throws Exception {
        String xml=mapperXml();
        for(String id:new String[]{"countMerchant","pageMerchant","getMerchant","lockMerchant"})
            assertTrue(statement(xml,"select",id).contains("shop_id=#{shopId}"),id+" must filter by authenticated shop");
        assertTrue(statement(xml,"select","lockMerchant").contains("FOR UPDATE"));
        String update=statement(xml,"update","changeStatus");
        assertTrue(update.contains("shop_id=#{shopId}")&&update.contains("version=#{version}")
                &&update.contains("status=#{expectedStatus}"));
    }

    @Test void shipmentGuardUsesCurrentLockingReadForBlockingAftersaleState() throws Exception {
        String xml=mapperXml();
        assertTrue(statement(xml,"select","lockFulfillmentGuard").contains("FOR UPDATE"));
        Configuration configuration = mapperConfiguration();
        String namespace = AftersaleMapper.class.getName() + ".";
        var parameters = Map.of("orderId", 609L);
        String blocking = configuration.getMappedStatement(namespace + "hasBlockingAftersale")
                .getBoundSql(parameters).getSql().replaceAll("\\s+", " ");
        String snapshot = configuration.getMappedStatement(namespace + "hasBlockingAftersaleSnapshot")
                .getBoundSql(parameters).getSql().replaceAll("\\s+", " ");
        assertTrue(blocking.contains(" FOR UPDATE"));
        assertEquals(blocking.replace(" FOR UPDATE", "").replace(" )", ")"), snapshot.replace(" )", ")"));
        for(String status:new String[]{"PENDING_REVIEW","WAIT_RETURN","RETURNING","WAIT_INSPECTION","REFUNDING","PLATFORM_PENDING"})
            assertTrue(blocking.contains("'"+status+"'"));
    }

    @Test void restockAuthorizationRequiresCompletedRefundAndMatchingSuccessfulLine() throws Exception {
        String approved=statement(mapperXml(),"select","getApprovedRestock");
        assertTrue(approved.contains("a.status='COMPLETED'"));
        assertTrue(approved.contains("l.status='SUCCEEDED'")&&approved.contains("l.quantity&gt;=r.quantity"));
        assertTrue(approved.contains("e.authorization_id=a.refund_authorization_id")&&approved.contains("e.refund_id=a.refund_id")&&approved.contains("e.status='SUCCEEDED'"));
        assertTrue(approved.contains("oi.sku_id=r.sku_id")&&approved.contains("r.business_id=#{businessId}"));
    }

    private Configuration mapperConfiguration() throws Exception {
        Configuration configuration = new Configuration();
        try (var input = new ClassPathResource("mapper/AftersaleMapper.xml").getInputStream()) {
            new XMLMapperBuilder(input, configuration, "mapper/AftersaleMapper.xml", configuration.getSqlFragments()).parse();
        }
        return configuration;
    }

    @Test void deadlineSelectionAndCasBindApplicationDatesThroughTheSameJdbcHandlerAsApplicationWrites() throws Exception {
        Configuration configuration = mapperConfiguration();
        Date cutoff=Date.from(Instant.parse("2026-12-10T05:00:00.123Z"));
        Map<String,Object> parameters=Map.of("limit",100,"aftersaleId",900L,"now",cutoff);
        for(String id:new String[]{"overdueMerchantReviews","moveOverdueToPlatform"}){
            var statement=configuration.getMappedStatement(AftersaleMapper.class.getName()+"."+id);
            var bound=statement.getBoundSql(parameters);
            assertTrue(bound.getSql().replaceAll("\\s+"," ").contains("review_deadline<=?"));
            int nowIndex=-1;
            for(int i=0;i<bound.getParameterMappings().size();i++){
                var parameter=bound.getParameterMappings().get(i);
                if("now".equals(parameter.getProperty())){
                    nowIndex=i+1;assertEquals(Date.class,parameter.getJavaType());
                    assertEquals(org.apache.ibatis.type.JdbcType.TIMESTAMP,parameter.getJdbcType());
                    assertInstanceOf(DateTypeHandler.class,parameter.getTypeHandler());
                }
            }
            assertTrue(nowIndex>0);
            PreparedStatement jdbc=mock(PreparedStatement.class);
            new DefaultParameterHandler(statement,parameters,bound).setParameters(jdbc);
            verify(jdbc).setTimestamp(nowIndex,new Timestamp(cutoff.getTime()));
        }
    }
}
