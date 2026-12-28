package com.mall4j.cloud.rbac.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.mall4j.cloud.common.cache.constant.CacheNames;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.security.AuthUserContext;
import org.springframework.cache.CacheManager;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.util.*;
import static com.mall4j.cloud.common.util.BusinessInput.*;

/** Platform-owned API resource catalog; target menu scope is independent of caller identity. */
@Service
public class ManagementPermissionService {
    private static final List<String> METHODS=List.of("GET","POST","PUT","DELETE","PATCH");
    private final JdbcTemplate jdbc;private final CacheManager caches;
    public ManagementPermissionService(JdbcTemplate jdbc,CacheManager caches){this.jdbc=jdbc;this.caches=caches;}
    private void authorize(){var a=AuthUserContext.get();if(a==null||a.getUserId()==null||a.getUserId()<=0||!Integer.valueOf(2).equals(a.getSysType())||a.getTenantId()!=null&&a.getTenantId()!=0)throw ApiV1Exception.rejected("FORBIDDEN");}
    private int scope(int value){if(value!=1&&value!=2)throw field("sysType","目录身份无效");return value;}
    public Map<String,Object> page(int pageNum,int pageSize,Integer type){return page(pageNum,pageSize,type,null);}
    public Map<String,Object> page(int pageNum,int pageSize,Integer type,String keyword){
        authorize();com.mall4j.cloud.common.util.BusinessInput.page(pageNum,pageSize);
        if(keyword!=null&&keyword.length()>100)throw field("keyword","关键词过长");
        List<String> clauses=new ArrayList<>();List<Object> args=new ArrayList<>();
        if(type!=null){clauses.add("biz_type=?");args.add(scope(type));}
        if(keyword!=null&&!keyword.isBlank()){
            clauses.add("(LOCATE(?,name)>0 OR LOCATE(?,uri)>0 OR LOCATE(?,permission)>0)");
            args.add(keyword);args.add(keyword);args.add(keyword);
        }
        String where=clauses.isEmpty()?"":" WHERE "+String.join(" AND ",clauses);
        long total=Objects.requireNonNull(jdbc.queryForObject("SELECT COUNT(*) FROM menu_permission"+where,Long.class,args.toArray()));
        List<Object> pageArgs=new ArrayList<>(args);pageArgs.add(pageSize);pageArgs.add((pageNum-1)*pageSize);
        var list=jdbc.queryForList("SELECT * FROM menu_permission"+where+" ORDER BY menu_permission_id DESC LIMIT ? OFFSET ?",pageArgs.toArray()).stream().map(this::view).toList();
        return Map.of("list",list,"total",total,"pages",(total+pageSize-1)/pageSize,"pageNum",pageNum,"pageSize",pageSize);
    }
    public Map<String,Object> get(long id){authorize();return view(row(id,false));}
    @Transactional(rollbackFor=Exception.class)
    public long save(JsonNode body,boolean update){
        authorize();fields(body,Set.of("menuPermissionId","menuId","name","method","path","permission","sysType","version"),"menuId","name","method","path","permission","sysType");
        if(!update&&(body.has("menuPermissionId")||body.has("version")))throw field("menuPermissionId","创建不能携带旧编号或版本");
        long menu=id(body,"menuId");int type=scope((int)number(body,"sysType",1,2));String name=text(body,"name",1,100),method=text(body,"method",1,6),path=text(body,"path",1,300),permission=text(body,"permission",1,100);
        if(!METHODS.contains(method)||!path.matches("/(?!/)[A-Za-z0-9_/:.*{}-]+")||!permission.matches("[A-Za-z0-9_:-]+"))throw field("path","方法、路径或权限码无效");
        if(jdbc.queryForList("SELECT menu_id FROM menu WHERE menu_id=? AND biz_type=? FOR UPDATE",Long.class,menu,type).isEmpty())throw ApiV1Exception.rejected("NOT_FOUND");
        int code=METHODS.indexOf(method)+1;long resource=update?id(body,"menuPermissionId"):0;
        if(update){var old=row(resource,true);int expected=version(body);if(((Number)old.get("version")).intValue()!=expected)throw ApiV1Exception.rejected("VERSION_CONFLICT");
            boolean changing=type!=((Number)old.get("biz_type")).intValue()||menu!=((Number)old.get("menu_id")).longValue()||!permission.equals(old.get("permission"))||!path.equals(old.get("uri"))||code!=((Number)old.get("method")).intValue();
            if(changing&&referenced(resource))throw ApiV1Exception.rejected("RESOURCE_IN_USE");
            try{if(jdbc.update("UPDATE menu_permission SET menu_id=?,biz_type=?,name=?,uri=?,method=?,permission=?,version=version+1,update_time=CURRENT_TIMESTAMP(3) WHERE menu_permission_id=? AND version=? AND version<2147483647",menu,type,name,path,code,permission,resource,expected)!=1)throw ApiV1Exception.rejected("VERSION_CONFLICT");}catch(org.springframework.dao.DuplicateKeyException e){throw ApiV1Exception.rejected("RESOURCE_CONFLICT");}
        }else{try{var key=new GeneratedKeyHolder();jdbc.update(c->{var ps=c.prepareStatement("INSERT INTO menu_permission(menu_id,biz_type,name,uri,method,permission) VALUES(?,?,?,?,?,?)",java.sql.Statement.RETURN_GENERATED_KEYS);ps.setLong(1,menu);ps.setInt(2,type);ps.setString(3,name);ps.setString(4,path);ps.setInt(5,code);ps.setString(6,permission);return ps;},key);resource=Objects.requireNonNull(key.getKey()).longValue();}catch(org.springframework.dao.DuplicateKeyException e){throw ApiV1Exception.rejected("RESOURCE_CONFLICT");}}
        evict();return resource;
    }
    @Transactional(rollbackFor=Exception.class)
    public void delete(long id,int expected){authorize();if(expected<1)throw field("version","版本无效");var row=row(id,true);if(((Number)row.get("version")).intValue()!=expected)throw ApiV1Exception.rejected("VERSION_CONFLICT");if(referenced(id))throw ApiV1Exception.rejected("RESOURCE_IN_USE");if(jdbc.update("DELETE FROM menu_permission WHERE menu_permission_id=? AND version=?",id,expected)!=1)throw ApiV1Exception.rejected("VERSION_CONFLICT");evict();}
    private boolean referenced(long id){return Objects.requireNonNull(jdbc.queryForObject("SELECT COUNT(*) FROM role_menu WHERE menu_permission_id=?",Long.class,id))>0;}
    private Map<String,Object> row(long id,boolean lock){if(id<=0)throw field("menuPermissionId","编号无效");var rows=jdbc.queryForList("SELECT * FROM menu_permission WHERE menu_permission_id=?"+(lock?" FOR UPDATE":""),id);if(rows.isEmpty())throw ApiV1Exception.rejected("NOT_FOUND");return rows.get(0);}
    private Map<String,Object> view(Map<String,Object> r){int method=((Number)r.get("method")).intValue();if(method<1||method>METHODS.size())throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");return Map.of("menuPermissionId",r.get("menu_permission_id").toString(),"menuId",r.get("menu_id").toString(),"name",Objects.toString(r.get("name"),""),"method",METHODS.get(method-1),"path",Objects.toString(r.get("uri"),""),"permission",Objects.toString(r.get("permission"),""),"sysType",r.get("biz_type"),"version",r.get("version"));}
    private void evict(){Runnable clear=()->{for(var name:List.of(CacheNames.URI_PERMISSION_KEY,CacheNames.USER_PERMISSIONS_KEY,CacheNames.MENU_ID_LIST_KEY)){var c=caches.getCache(name);if(c!=null)c.clear();}};if(TransactionSynchronizationManager.isSynchronizationActive())TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void afterCommit(){clear.run();}});else clear.run();}
}
