package com.mall4j.cloud.product.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.api.user.feign.MemberFeignClient;
import com.mall4j.cloud.common.security.BusinessAccess;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;
import static com.mall4j.cloud.common.util.BusinessInput.*;

/** Member prices are explicit SKU configuration under the merchant product CAS and transaction. */
@Service
public class MemberSkuPriceService {
    private final JdbcTemplate jdbc;private final MemberFeignClient members;private final ObjectMapper json;
    public MemberSkuPriceService(JdbcTemplate jdbc,MemberFeignClient members,ObjectMapper json){this.jdbc=jdbc;this.members=members;this.json=json;}
    @Transactional
    public void replace(long sku,List<Object> prices){
        if(prices==null)return;var actor=BusinessAccess.identity(1);if(prices.size()>20)throw field("memberPrices","会员价最多20档");
        var skus=jdbc.queryForList("SELECT sku_id,spu_id FROM sku WHERE sku_id=? FOR UPDATE",sku);
        var owners=skus.isEmpty()?List.<Long>of():jdbc.queryForList("SELECT spu_id FROM spu WHERE spu_id=? AND shop_id=? FOR UPDATE",Long.class,skus.get(0).get("spu_id"),actor.getTenantId());
        if(owners.isEmpty())throw ApiV1Exception.rejected("NOT_FOUND");
        var levels=members.activeLevelIds();if(levels==null || !levels.isSuccess() || levels.getData()==null)throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        Set<Long> seen=new HashSet<>();Map<Long,Long> values=new LinkedHashMap<>();
        for(var price:prices){var body=json.valueToTree(price);fields(body,Set.of("memberLevelId","priceFee"),"memberLevelId","priceFee");long level=id(body,"memberLevelId"),fee=number(body,"priceFee",0,1_000_000_000_000L);if(!seen.add(level) || !levels.getData().contains(Long.toString(level)))throw field("memberPrices","等级已停用、不存在或重复");values.put(level,fee);}
        if(jdbc.queryForList("SELECT sku_id FROM sku_member_price_revision WHERE sku_id=?",Long.class,sku).isEmpty())jdbc.update("INSERT INTO sku_member_price_revision(sku_id,version) VALUES(?,1)",sku);
        if(jdbc.update("UPDATE sku_member_price_revision SET version=version+1 WHERE sku_id=? AND version<2147483647",sku)!=1)throw ApiV1Exception.rejected("VERSION_CONFLICT");
        jdbc.update("DELETE FROM sku_member_price WHERE sku_id=?",sku);for(var price:values.entrySet())jdbc.update("INSERT INTO sku_member_price(sku_id,member_level_id,price_fee) VALUES(?,?,?)",sku,price.getKey(),price.getValue());
    }
    public List<Map<String,Object>> configured(long sku){return jdbc.query("SELECT member_level_id,price_fee FROM sku_member_price WHERE sku_id=? ORDER BY member_level_id",(rs,n)->Map.<String,Object>of("memberLevelId",Long.toString(rs.getLong(1)),"priceFee",rs.getLong(2)),sku);}
}
