package com.mall4j.cloud.rbac.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.rbac.model.Role;
import io.seata.spring.annotation.GlobalTransactional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;
import static com.mall4j.cloud.common.util.BusinessInput.*;

/** Frozen role projections and CAS, retaining the existing global administrator fence. */
@Service
public class ManagementRoleService {
    private final JdbcTemplate jdbc;
    private final RoleService roles;
    private final com.mall4j.cloud.api.auth.feign.AccountFeignClient accounts;
    public ManagementRoleService(JdbcTemplate jdbc, RoleService roles,com.mall4j.cloud.api.auth.feign.AccountFeignClient accounts) { this.jdbc=jdbc;this.roles=roles;this.accounts=accounts; }
    private UserInfoInTokenBO actor() {
        var a=AuthUserContext.get();
        if(a==null||a.getUserId()==null||a.getUserId()<=0||a.getSysType()==null||!Set.of(1,2).contains(a.getSysType())
                ||a.getSysType()==1&&(a.getTenantId()==null||a.getTenantId()<=0)
                ||a.getSysType()==2&&a.getTenantId()!=null&&a.getTenantId()!=0)throw ApiV1Exception.rejected("FORBIDDEN");
        return a;
    }
    private Long tenant(UserInfoInTokenBO a) { return a.getSysType()==2?null:a.getTenantId(); }
    public Map<String,Object> page(int pageNum,int pageSize,String keyword) {
        var a=actor();com.mall4j.cloud.common.util.BusinessInput.page(pageNum,pageSize);if(keyword!=null&&keyword.length()>100)throw field("keyword","关键词过长");
        String where=" WHERE biz_type=? AND ((tenant_id IS NULL AND ? IS NULL) OR tenant_id=?) AND LOCATE(?,role_name)>0";
        var args=new Object[]{a.getSysType(),tenant(a),tenant(a),Objects.toString(keyword,"")};
        long total=Objects.requireNonNull(jdbc.queryForObject("SELECT COUNT(*) FROM role"+where,Long.class,args));
        var ids=jdbc.queryForList("SELECT role_id FROM role"+where+" ORDER BY role_id DESC LIMIT ? OFFSET ?",Long.class,a.getSysType(),tenant(a),tenant(a),Objects.toString(keyword,""),pageSize,(pageNum-1)*pageSize);
        return Map.of("list",ids.stream().map(this::get).toList(),"total",total,"pages",(total+pageSize-1)/pageSize,"pageNum",pageNum,"pageSize",pageSize);
    }
    public List<Map<String,Object>> list() {
        var a=actor();return jdbc.queryForList("SELECT role_id FROM role WHERE biz_type=? AND ((tenant_id IS NULL AND ? IS NULL) OR tenant_id=?) AND status=1 ORDER BY role_id",Long.class,a.getSysType(),tenant(a),tenant(a)).stream().map(this::get).toList();
    }
    public Map<String,Object> get(long id) {
        var a=actor();if(id<=0)throw field("roleId","角色编号无效");
        var r=roles.getByRoleId(id,a.getSysType(),tenant(a));
        var facts=jdbc.queryForMap("SELECT status,version FROM role WHERE role_id=? AND biz_type=? AND ((tenant_id IS NULL AND ? IS NULL) OR tenant_id=?)",id,a.getSysType(),tenant(a),tenant(a));
        return Map.of("roleId",Long.toString(id),"roleName",r.getRoleName(),"remark",Objects.toString(r.getRemark(),""),"menuIds",r.getMenuIds()==null?List.of():r.getMenuIds().stream().map(Object::toString).toList(),"menuPermissionIds",r.getMenuPermissionIds()==null?List.of():r.getMenuPermissionIds().stream().map(Object::toString).toList(),"status",facts.get("status"),"version",facts.get("version"));
    }
    @GlobalTransactional(rollbackFor=Exception.class)
    @Transactional(rollbackFor=Exception.class)
    public long save(JsonNode body,boolean update) {
        var a=actor();fence(a);fields(body,Set.of("roleId","roleName","remark","menuIds","menuPermissionIds","status","version"),"roleName","remark","menuIds","menuPermissionIds","status");
        if(!update&&(body.has("roleId")||body.has("version")))throw field("roleId","创建不能携带旧编号或版本");
        String name=text(body,"roleName",1,50),remark=text(body,"remark",0,500);int status=(int)number(body,"status",0,1);
        var menus=ids(body,"menuIds",500);var permissions=ids(body,"menuPermissionIds",1000);
        // Serialize assignment with resource deletion; no dangling grants after a concurrent delete.
        lockCatalog("menu","menu_id",menus,a.getSysType());lockCatalog("menu_permission","menu_permission_id",permissions,a.getSysType());
        Role role=new Role();role.setRoleName(name);role.setRemark(remark);role.setBizType(a.getSysType());role.setTenantId(tenant(a));role.setCreateUserId(a.getUserId());
        if(update) {
            long id=id(body,"roleId");int expected=version(body);role.setRoleId(id);
            var facts=lock(id,a);if(((Number)facts.get("version")).intValue()!=expected)throw ApiV1Exception.rejected("VERSION_CONFLICT");
            if(status==0&&Objects.requireNonNull(jdbc.queryForObject("SELECT COUNT(*) FROM user_role WHERE role_id=?",Long.class,id))>0)throw ApiV1Exception.rejected("RESOURCE_IN_USE");
            if(jdbc.update("UPDATE role SET status=?,version=version+1 WHERE role_id=? AND version=? AND version<2147483647",status,id,expected)!=1)throw ApiV1Exception.rejected("VERSION_CONFLICT");
            roles.update(role,menus,permissions,a.getSysType(),tenant(a));
        } else {
            roles.save(role,menus,permissions);
            jdbc.update("UPDATE role SET status=? WHERE role_id=?",status,role.getRoleId());
        }
        return Objects.requireNonNull(role.getRoleId());
    }
    @GlobalTransactional(rollbackFor=Exception.class)
    @Transactional(rollbackFor=Exception.class)
    public void delete(long id,int expected) {
        var a=actor();fence(a);if(expected<1)throw field("version","版本无效");var facts=lock(id,a);
        if(((Number)facts.get("version")).intValue()!=expected)throw ApiV1Exception.rejected("VERSION_CONFLICT");
        roles.deleteById(id,a.getSysType(),tenant(a));
    }
    private void fence(UserInfoInTokenBO a){var result=accounts.touchAdminScope(a.getSysType(),tenant(a));if(result==null||!result.isSuccess())throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");}
    private Map<String,Object> lock(long id,UserInfoInTokenBO a) {
        var rows=jdbc.queryForList("SELECT status,version FROM role WHERE role_id=? AND biz_type=? AND ((tenant_id IS NULL AND ? IS NULL) OR tenant_id=?) FOR UPDATE",id,a.getSysType(),tenant(a),tenant(a));
        if(rows.isEmpty()){roles.getByRoleId(id,a.getSysType(),tenant(a));throw ApiV1Exception.rejected("NOT_FOUND");}return rows.get(0);
    }
    private void lockCatalog(String table,String key,List<Long> values,int type) {
        for(long value:values)if(jdbc.queryForList("SELECT "+key+" FROM "+table+" WHERE "+key+"=? AND biz_type=? FOR UPDATE",Long.class,value,type).isEmpty())throw ApiV1Exception.rejected("FORBIDDEN");
    }
    private List<Long> ids(JsonNode body,String key,int max) {
        var v=body.get(key);if(v==null||!v.isArray()||v.size()>max)throw field(key,"编号列表无效");var result=new TreeSet<Long>();for(var item:v){if(!item.isTextual())throw field(key,"编号须为字符串");result.add(id(item.textValue()));}return List.copyOf(result);
    }
}
