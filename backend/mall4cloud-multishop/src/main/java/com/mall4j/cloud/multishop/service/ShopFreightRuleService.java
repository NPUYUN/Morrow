package com.mall4j.cloud.multishop.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.api.multishop.dto.FreightMeasurement;
import com.mall4j.cloud.api.rbac.feign.PermissionFeignClient;
import com.mall4j.cloud.api.user.feign.UserAddrFeignClient;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.security.AuthUserContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;

@Service
public class ShopFreightRuleService {
    private static final long MAX_FEE=1_000_000_000_000L;
    private final JdbcTemplate jdbc;
    private final PermissionFeignClient permissions;
    private final UserAddrFeignClient areas;
    private final ObjectMapper json;
    public ShopFreightRuleService(JdbcTemplate jdbc, PermissionFeignClient permissions, UserAddrFeignClient areas, ObjectMapper json) {
        this.jdbc=jdbc; this.permissions=permissions; this.areas=areas; this.json=json;
    }
    private UserInfoInTokenBO authorize(int method) {
        var user=AuthUserContext.get();
        if(user==null || user.getUserId()==null || !Integer.valueOf(1).equals(user.getSysType()) || user.getTenantId()==null || user.getTenantId()<=0) throw ApiV1Exception.rejected("FORBIDDEN");
        try {
            var check=permissions.checkPermission(user.getUserId(),user.getSysType(),"/m/freight-rule",user.getIsAdmin(),user.getTenantId(),method);
            if(check==null || !check.isSuccess() || !Boolean.TRUE.equals(check.getData())) throw ApiV1Exception.rejected("FORBIDDEN");
        } catch(ApiV1Exception e) { throw e; } catch(RuntimeException e) { throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE"); }
        return user;
    }
    public Map<String,Object> read() { return projection(authorize(1).getTenantId()); }
    public Map<String,Object> projection(long shopId) {
        var rows=jdbc.queryForList("SELECT default_fee,free_threshold_fee,regions_json,measurement_json,version FROM morrow_shop_freight_rule WHERE shop_id=?",shopId);
        Map<String,Object> out=new LinkedHashMap<>();
        if(rows.isEmpty()) { out.put("configured",false);out.put("defaultFee",0);out.put("freeThresholdFee",null);out.put("regions",List.of());out.put("version",0);return out; }
        var row=rows.get(0);
        try {
            out.put("configured",true);out.put("defaultFee",row.get("default_fee"));out.put("freeThresholdFee",row.get("free_threshold_fee"));
            Object measurement = row.get("measurement_json");
            if (measurement != null) out.put("measurement", json.readTree(measurement.toString()));
            out.put("regions",json.readTree(row.get("regions_json").toString()));out.put("version",row.get("version"));return out;
        } catch(Exception e) { throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE"); }
    }
    private long amount(JsonNode value,String name) {
        if(value==null || !value.isIntegralNumber() || !value.canConvertToLong() || value.longValue()<0 || value.longValue()>MAX_FEE) throw ApiV1Exception.fieldError("VALIDATION_FAILED",name,"金额须为非负整数分且不超过上限");
        return value.longValue();
    }
    @Transactional(rollbackFor=Exception.class)
    public Map<String,Object> save(JsonNode body) {
        var user=authorize(3);
        if(body==null || !body.isObject()) throw ApiV1Exception.rejected("VALIDATION_FAILED");
        body.fieldNames().forEachRemaining(key->{if(!Set.of("defaultFee","freeThresholdFee","regions","measurement","version").contains(key))throw ApiV1Exception.rejected("VALIDATION_FAILED");});
        long fee=amount(body.get("defaultFee"),"defaultFee");
        JsonNode threshold=body.get("freeThresholdFee"); if(threshold==null)throw ApiV1Exception.rejected("VALIDATION_FAILED");
        Long free=threshold.isNull()?null:amount(threshold,"freeThresholdFee");
        JsonNode regions=body.get("regions"),versionNode=body.get("version");
        if(regions==null || !regions.isArray() || regions.size()>100 || versionNode==null || !versionNode.isIntegralNumber() || !versionNode.canConvertToInt() || versionNode.intValue()<0) throw ApiV1Exception.rejected("VALIDATION_FAILED");
        Set<String> provinces;
        try { var response=areas.provinceIds(); if(response==null || !response.isSuccess() || response.getData()==null)throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE"); provinces=new HashSet<>(response.getData()); }
        catch(ApiV1Exception e){throw e;} catch(RuntimeException e){throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");}
        Set<String> used=new HashSet<>();
        for(JsonNode region:regions) {
            if(!region.isObject() || region.size()!=2 || !region.path("provinceIds").isArray() || region.path("provinceIds").isEmpty())throw ApiV1Exception.rejected("VALIDATION_FAILED");
            amount(region.get("fixedFee"),"fixedFee");
            for(JsonNode id:region.path("provinceIds")) if(!id.isTextual() || !provinces.contains(id.textValue()) || !used.add(id.textValue())) throw ApiV1Exception.fieldError("VALIDATION_FAILED","provinceIds","省份无效或重复");
        }
        String measurement = measurementJson(body.get("measurement"));
        int version=versionNode.intValue(),changed;
        if(version==0)changed=jdbc.update("INSERT IGNORE INTO morrow_shop_freight_rule(shop_id,default_fee,free_threshold_fee,regions_json,measurement_json,version,updated_by) VALUES(?,?,?,?,?,1,?)",user.getTenantId(),fee,free,regions.toString(),measurement,user.getUserId());
        else changed=jdbc.update("UPDATE morrow_shop_freight_rule SET default_fee=?,free_threshold_fee=?,regions_json=?,measurement_json=IF(?, ?, measurement_json),version=version+1,updated_by=? WHERE shop_id=? AND version=?",fee,free,regions.toString(),body.has("measurement"),measurement,user.getUserId(),user.getTenantId(),version);
        if(changed!=1)throw ApiV1Exception.rejected("VERSION_CONFLICT");
        return projection(user.getTenantId());
    }

    private String measurementJson(JsonNode input) {
        if (input == null || input.isNull()) return null;
        if (!input.isObject() || !input.path("unitFee").isIntegralNumber()) {
            throw ApiV1Exception.fieldError("VALIDATION_FAILED", "measurement", "运费计量方式、步长或每步金额无效");
        }
        try {
            var value = FreightMeasurement.parse(json.convertValue(input, Map.class));
            return json.writeValueAsString(value);
        } catch (Exception invalid) {
            throw ApiV1Exception.fieldError("VALIDATION_FAILED", "measurement", "运费计量方式、步长或每步金额无效");
        }
    }
}
