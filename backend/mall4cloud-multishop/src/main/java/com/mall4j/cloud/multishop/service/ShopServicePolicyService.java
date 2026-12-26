package com.mall4j.cloud.multishop.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.api.rbac.feign.PermissionFeignClient;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.security.AuthUserContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;

@Service
public class ShopServicePolicyService {
    private final JdbcTemplate jdbc;
    private final PermissionFeignClient permissions;
    public ShopServicePolicyService(JdbcTemplate jdbc, PermissionFeignClient permissions) { this.jdbc=jdbc; this.permissions=permissions; }

    private UserInfoInTokenBO authorize(int method) {
        var u=AuthUserContext.get();
        if (u==null || u.getUserId()==null || !Integer.valueOf(1).equals(u.getSysType()) || u.getTenantId()==null || u.getTenantId()<=0) throw ApiV1Exception.rejected("FORBIDDEN");
        try {
            var result=permissions.checkPermission(u.getUserId(),u.getSysType(),"/m/service-policy",u.getIsAdmin(),u.getTenantId(),method);
            if(result==null || !result.isSuccess() || !Boolean.TRUE.equals(result.getData())) throw ApiV1Exception.rejected("FORBIDDEN");
        } catch(ApiV1Exception e) { throw e; } catch(RuntimeException e) { throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE"); }
        return u;
    }
    public Map<String,Object> read() { return projection(authorize(1).getTenantId()); }
    public Map<String,Object> projection(long shopId) {
        var rows = jdbc.query("SELECT seven_day_enabled,invoice_request_enabled,customer_service_hours,version " +
                        "FROM morrow_shop_service_policy WHERE shop_id=?",
                (rs, row) -> Map.<String, Object>of("configured", true,
                        "sevenDayEnabled", rs.getBoolean("seven_day_enabled"),
                        "invoiceRequestEnabled", rs.getBoolean("invoice_request_enabled"),
                        "customerServiceHours", rs.getString("customer_service_hours"),
                        "version", rs.getInt("version")), shopId);
        if (rows.isEmpty()) return Map.of("configured", false, "sevenDayEnabled", false,
                "invoiceRequestEnabled", false, "customerServiceHours", "", "version", 0);
        return rows.get(0);
    }
    @Transactional(rollbackFor=Exception.class)
    public Map<String,Object> save(JsonNode body) {
        var user=authorize(3);
        if(body==null || !body.isObject()) throw ApiV1Exception.fieldError("VALIDATION_FAILED","body","必须为对象");
        var fields=Set.of("sevenDayEnabled","invoiceRequestEnabled","customerServiceHours","version");
        body.fieldNames().forEachRemaining(key->{if(!fields.contains(key))throw ApiV1Exception.fieldError("VALIDATION_FAILED",key,"不支持此字段");});
        if(!body.path("sevenDayEnabled").isBoolean() || !body.path("invoiceRequestEnabled").isBoolean() || !body.path("customerServiceHours").isTextual() || body.path("customerServiceHours").textValue().length()>100 || !body.path("version").isIntegralNumber() || !body.path("version").canConvertToInt() || body.path("version").intValue()<0) throw ApiV1Exception.rejected("VALIDATION_FAILED");
        int version=body.path("version").intValue(); String hours=body.path("customerServiceHours").textValue().trim();
        int changed;
        if(version==0) changed=jdbc.update("INSERT IGNORE INTO morrow_shop_service_policy(shop_id,seven_day_enabled,invoice_request_enabled,customer_service_hours,version,updated_by) VALUES(?,?,?,?,1,?)",user.getTenantId(),body.path("sevenDayEnabled").booleanValue(),body.path("invoiceRequestEnabled").booleanValue(),hours,user.getUserId());
        else changed=jdbc.update("UPDATE morrow_shop_service_policy SET seven_day_enabled=?,invoice_request_enabled=?,customer_service_hours=?,version=version+1,updated_by=? WHERE shop_id=? AND version=?",body.path("sevenDayEnabled").booleanValue(),body.path("invoiceRequestEnabled").booleanValue(),hours,user.getUserId(),user.getTenantId(),version);
        if(changed!=1)throw ApiV1Exception.rejected("VERSION_CONFLICT");
        return projection(user.getTenantId());
    }
}
