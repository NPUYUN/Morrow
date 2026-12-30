package com.mall4j.cloud.user.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.mall4j.cloud.common.cache.constant.UserCacheNames;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.mall4j.cloud.user.mapper.ConsumerAddressReadMapper;
import com.mall4j.cloud.user.model.ConsumerAddressRow;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.cache.CacheManager;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.sql.Statement;
import java.util.*;

/** The durable parent user row serializes all writes, including first-address and limit races. */
@Service
public class ConsumerAddressService {
    private final JdbcTemplate jdbc;
    private final CacheManager caches;
    private final ConsumerAddressReadMapper addressReads;
    private final SqlSessionTemplate sessions;
    public ConsumerAddressService(JdbcTemplate jdbc, CacheManager caches,
                                  ConsumerAddressReadMapper addressReads, SqlSessionTemplate sessions) {
        this.jdbc=jdbc; this.caches=caches; this.addressReads=addressReads; this.sessions=sessions;
    }
    public long id(String value,String field) {
        if(value==null || !value.matches("[1-9][0-9]{0,18}")) throw error(field,"必须为正整数ID字符串");
        try { return Long.parseLong(value); } catch(NumberFormatException e) { throw error(field,"ID超出允许范围"); }
    }
    public long version(String value) {
        long result=id(value,"version");
        if(result>Integer.MAX_VALUE) throw error("version","版本超出允许范围");
        return result;
    }
    @Transactional(readOnly=true)
    public List<Map<String,Object>> list(long userId) {
        // JDBC writes do not invalidate MyBatis's transaction-local first-level cache.
        // Refresh only this read boundary; retain legacy mapper cache policy elsewhere.
        sessions.clearCache();
        return addressReads.selectList(Wrappers.<ConsumerAddressRow>lambdaQuery()
                .eq(ConsumerAddressRow::getUserId,userId)
                .orderByDesc(ConsumerAddressRow::getIsDefault,ConsumerAddressRow::getAddrId))
                .stream().map(row -> project(row.columns())).toList();
    }
    @Transactional(readOnly=true)
    public Map<String,Object> get(long userId,long addrId) { return project(owned(userId,addrId)); }
    private Map<String,Object> owned(long userId,long addrId) {
        var rows=jdbc.queryForList("SELECT * FROM user_addr WHERE user_id=? AND addr_id=?",userId,addrId);
        if(rows.isEmpty()) throw ApiV1Exception.rejected("NOT_FOUND");
        return rows.get(0);
    }
    private void lockBook(long userId) {
        if(jdbc.queryForList("SELECT user_id FROM user WHERE user_id=? FOR UPDATE",userId).isEmpty()) throw ApiV1Exception.rejected("NOT_FOUND");
    }
    @Transactional(rollbackFor=Exception.class)
    public Map<String,Object> write(long userId,JsonNode body,boolean update) {
        Input in=validate(body,update);
        lockBook(userId);
        Map<String,Object> current=update ? owned(userId,in.addrId) : null;
        if(update && number(current.get("version"))!=in.version) throw ApiV1Exception.rejected("VERSION_CONFLICT");
        int count=Objects.requireNonNull(jdbc.queryForObject("SELECT COUNT(*) FROM user_addr WHERE user_id=?",Integer.class,userId));
        if(!update && count>=10) throw ApiV1Exception.rejected("ADDRESS_LIMIT");
        if(update && number(current.get("is_default"))==1 && in.isDefault==0) throw ApiV1Exception.rejected("DEFAULT_ADDRESS_REQUIRED");
        validateRegion(in);
        int selected=!update && count==0 ? 1 : in.isDefault;
        // A first address is already the only default. Avoid scanning/locking the
        // empty user_addr index range: different users can create their first
        // address concurrently, and an unnecessary UPDATE can deadlock in MySQL.
        if(selected==1 && count>0) jdbc.update("UPDATE user_addr SET is_default=0,version=version+1 WHERE user_id=? AND is_default=1 AND addr_id<>?",userId,update ? in.addrId : -1L);
        long addrId;
        if(update) {
            int changed=jdbc.update("UPDATE user_addr SET consignee=?,mobile=?,province_id=?,city_id=?,area_id=?,province=?,city=?,area=?,addr=?,post_code=?,is_default=?,version=version+1 WHERE user_id=? AND addr_id=? AND version=?",
                    in.consignee,in.mobile,in.provinceId,in.cityId,in.areaId,in.province,in.city,in.area,in.addr,in.postCode,selected,userId,in.addrId,in.version);
            if(changed!=1) throw ApiV1Exception.rejected("VERSION_CONFLICT");
            addrId=in.addrId;
        } else {
            GeneratedKeyHolder key=new GeneratedKeyHolder();
            jdbc.update(connection -> {
                var statement=connection.prepareStatement("INSERT INTO user_addr(user_id,consignee,mobile,province_id,city_id,area_id,province,city,area,addr,post_code,is_default,version) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,1)",Statement.RETURN_GENERATED_KEYS);
                Object[] values={userId,in.consignee,in.mobile,in.provinceId,in.cityId,in.areaId,in.province,in.city,in.area,in.addr,in.postCode,selected};
                for(int i=0;i<values.length;i++) statement.setObject(i+1,values[i]);
                return statement;
            },key);
            addrId=Objects.requireNonNull(key.getKey()).longValue();
        }
        evictAfterCommit(userId);
        return project(owned(userId,addrId));
    }
    @Transactional(rollbackFor=Exception.class)
    public void delete(long userId,long addrId,long version) {
        lockBook(userId);
        var row=owned(userId,addrId);
        if(number(row.get("version"))!=version) throw ApiV1Exception.rejected("VERSION_CONFLICT");
        if(number(row.get("is_default"))==1) throw ApiV1Exception.rejected("DEFAULT_ADDRESS_REQUIRED");
        if(jdbc.update("DELETE FROM user_addr WHERE user_id=? AND addr_id=? AND version=?",userId,addrId,version)!=1) throw ApiV1Exception.rejected("VERSION_CONFLICT");
        evictAfterCommit(userId);
    }
    private void evictAfterCommit(long userId) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() { var cache=caches.getCache(UserCacheNames.USER_DEFAULT_ADDR); if(cache!=null) cache.evict(userId); }
        });
    }
    public List<Map<String,Object>> areas(String rawParent) {
        long parent="0".equals(rawParent) ? 0 : id(rawParent,"pid");
        var rows=parent==0 ? jdbc.queryForList("SELECT area_id,parent_id,area_name,level FROM area WHERE level=1 ORDER BY area_id")
                : jdbc.queryForList("SELECT area_id,parent_id,area_name,level FROM area WHERE parent_id=? AND level IN(2,3) ORDER BY area_id",parent);
        return rows.stream().map(row -> {
            Map<String,Object> result=new LinkedHashMap<>(); int level=(int)number(row.get("level"))-1;
            result.put("areaId",row.get("area_id").toString()); result.put("parentId",level==0 ? "0" : row.get("parent_id").toString());
            result.put("name",row.get("area_name")); result.put("level",level); return result;
        }).toList();
    }
    private Map<String,Object> project(Map<String,Object> row) {
        Map<String,Object> out=new AddressProjection(); out.put("addrId",row.get("addr_id").toString());
        for(String key:List.of("consignee","mobile","province","city","area","addr")) out.put(key,row.get(key));
        boolean missing=false;
        for(String name:List.of("province","city","area")) {
            Object value=row.get(name+"_id"); boolean absent=value==null || number(value)<=0; missing|=absent;
            out.put(name+"Id",absent ? null : value.toString());
        }
        out.put("postCode",Objects.toString(row.get("post_code"),"")); out.put("isDefault",number(row.get("is_default")));
        out.put("version",number(row.get("version"))); out.put("unavailableReason",missing ? "历史地址未保存完整地区ID，请核对并更新地址" : null); return out;
    }
    private Input validate(JsonNode body,boolean update) {
        if(body==null || !body.isObject()) throw error("body","地址必须为JSON对象");
        Set<String> fields=new HashSet<>(List.of("consignee","mobile","provinceId","cityId","areaId","province","city","area","addr","isDefault","postCode"));
        if(update) fields.addAll(List.of("addrId","version"));
        body.fieldNames().forEachRemaining(key -> { if(!fields.contains(key)) throw error(key,"不支持此字段"); });
        String name=text(body,"consignee",2,20),phone=text(body,"mobile",11,11);
        if(!phone.matches("1[3-9][0-9]{9}")) throw error("mobile","请输入有效手机号");
        String post=body.has("postCode") ? text(body,"postCode",0,6) : "";
        if(!post.isEmpty() && !post.matches("[0-9]{6}")) throw error("postCode","邮编必须为6位数字或空字符串");
        JsonNode flag=body.get("isDefault");
        if(flag==null || !flag.isIntegralNumber() || !flag.canConvertToInt() || flag.intValue()<0 || flag.intValue()>1) throw error("isDefault","必须为整数0或1");
        long ver=0,addrId=0;
        if(update) { JsonNode value=body.get("version"); if(value==null || !value.isIntegralNumber() || !value.canConvertToLong()) throw error("version","必须为正整数");
            ver=version(value.asText()); addrId=id(text(body,"addrId",1,19),"addrId"); }
        return new Input(addrId,ver,name,phone,id(text(body,"provinceId",1,19),"provinceId"),id(text(body,"cityId",1,19),"cityId"),id(text(body,"areaId",1,19),"areaId"),
                text(body,"province",1,30),text(body,"city",1,30),text(body,"area",1,30),text(body,"addr",5,100),post,flag.intValue());
    }
    private void validateRegion(Input in) {
        long[] ids={in.provinceId,in.cityId,in.areaId}; String[] names={in.province,in.city,in.area};
        for(int i=0;i<3;i++) {
            var rows=jdbc.queryForList("SELECT parent_id,area_name,level FROM area WHERE area_id=?",ids[i]);
            if(rows.size()!=1 || number(rows.get(0).get("level"))!=i+1 || !names[i].equals(rows.get(0).get("area_name")) || i>0 && number(rows.get(0).get("parent_id"))!=ids[i-1])
                throw ApiV1Exception.fieldError("REGION_INVALID",List.of("provinceId","cityId","areaId").get(i),"地区ID、名称或从属关系不匹配");
        }
    }
    private String text(JsonNode body,String name,int min,int max) {
        JsonNode node=body.get(name); if(node==null || !node.isTextual()) throw error(name,"必须为字符串");
        String text=node.textValue().trim(); int size=text.codePointCount(0,text.length());
        if(size<min || size>max || text.codePoints().anyMatch(Character::isISOControl)) throw error(name,"长度或字符不符合要求"); return text;
    }
    private static long number(Object value) { return value instanceof Number n ? n.longValue() : Long.parseLong(value.toString()); }
    private static ApiV1Exception error(String field,String message) { return ApiV1Exception.fieldError("VALIDATION_FAILED",field,message); }
    @com.fasterxml.jackson.databind.annotation.JsonSerialize(using=AddressProjectionSerializer.class)
    public static class AddressProjection extends LinkedHashMap<String,Object> { }
    public static class AddressProjectionSerializer extends com.fasterxml.jackson.databind.JsonSerializer<AddressProjection> {
        @Override public void serialize(AddressProjection value,com.fasterxml.jackson.core.JsonGenerator output,com.fasterxml.jackson.databind.SerializerProvider provider) throws java.io.IOException {
            output.writeStartObject();
            for (var field:value.entrySet()) { output.writeFieldName(field.getKey()); provider.defaultSerializeValue(field.getValue(),output); }
            output.writeEndObject();
        }
    }
    private record Input(long addrId,long version,String consignee,String mobile,long provinceId,long cityId,long areaId,String province,String city,String area,String addr,String postCode,int isDefault) { }
}
