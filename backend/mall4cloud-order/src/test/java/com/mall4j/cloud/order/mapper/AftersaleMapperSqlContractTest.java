package com.mall4j.cloud.order.mapper;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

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
        String blocking=statement(xml,"select","hasBlockingAftersale");
        assertTrue(blocking.contains("FOR UPDATE"));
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
}
