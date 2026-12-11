package com.mall4j.cloud.multishop.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.mall4j.cloud.api.rbac.feign.PermissionFeignClient;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.security.AuthUserContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;

@Service
public class HotSearchManagementService {
    private final JdbcTemplate jdbc;
    private final PermissionFeignClient permissions;
    private final HotSearchService cache;
    public HotSearchManagementService(JdbcTemplate jdbc,PermissionFeignClient permissions,HotSearchService cache){this.jdbc=jdbc;this.permissions=permissions;this.cache=cache;}
    private long scope(int method){
        var user=AuthUserContext.get();
        if(user==null||user.getUserId()==null||user.getSysType()==null||!Set.of(1,2).contains(user.getSysType())||Integer.valueOf(1).equals(user.getSysType())&&(user.getTenantId()==null||user.getTenantId()<=0))throw ApiV1Exception.rejected("FORBIDDEN");
        var response=permissions.checkPermission(user.getUserId(),user.getSysType(),"/admin/hot_search",user.getIsAdmin(),user.getTenantId(),method);
        if(response==null||!response.isSuccess()||!Boolean.TRUE.equals(response.getData()))throw ApiV1Exception.rejected("FORBIDDEN");
        return Integer.valueOf(2).equals(user.getSysType())?0:user.getTenantId();
    }
    private Map<String,Object> project(Map<String,Object> row){return Map.of("hotSearchId",row.get("hot_search_id").toString(),"shopId",row.get("shop_id").toString(),"content",row.get("content"),"seq",row.get("seq"),"status",row.get("status"),"version",row.get("version"));}
    private Map<String,Object> owned(long shop,long id){var result=jdbc.queryForList("SELECT hot_search_id,shop_id,content,COALESCE(seq,0) AS seq,status,version FROM hot_search WHERE shop_id=? AND hot_search_id=?",shop,id);if(result.size()!=1)throw ApiV1Exception.rejected("NOT_FOUND");return result.get(0);}
    public Map<String,Object> detail(long id){return project(owned(scope(1),id));}
    public Map<String,Object> page(int page,int size,String keyword,Integer status){
        long shop=scope(1);if(page<1||page>500||size<1||size>100||keyword!=null&&keyword.length()>100||status!=null&&status!=0&&status!=1)throw ApiV1Exception.rejected("VALIDATION_FAILED");
        String where=" WHERE shop_id=?";var args=new ArrayList<Object>();args.add(shop);
        if(keyword!=null&&!keyword.isBlank()){where+=" AND content LIKE ?";args.add("%"+keyword.trim()+"%");}
        if(status!=null){where+=" AND status=?";args.add(status);}
        Long total=jdbc.queryForObject("SELECT COUNT(*) FROM hot_search"+where,Long.class,args.toArray());args.add(size);args.add((page-1)*size);
        var rows=jdbc.queryForList("SELECT hot_search_id,shop_id,content,COALESCE(seq,0) AS seq,status,version FROM hot_search"+where+" ORDER BY seq DESC,hot_search_id DESC LIMIT ? OFFSET ?",args.toArray());
        return Map.of("list",rows.stream().map(this::project).toList(),"total",total,"pages",(total+size-1)/size,"pageNum",page,"pageSize",size);
    }
    private long integer(JsonNode body,String name,long min,long max){var value=body.get(name);if(value==null||!value.isIntegralNumber()||!value.canConvertToLong()||value.longValue()<min||value.longValue()>max)throw ApiV1Exception.fieldError("VALIDATION_FAILED",name,"整数范围无效");return value.longValue();}
    private long id(JsonNode body){try{var value=body.get("hotSearchId");if(value==null||!value.isTextual()||!value.textValue().matches("[1-9][0-9]{0,18}"))throw new IllegalArgumentException();return Long.parseLong(value.textValue());}catch(RuntimeException e){throw ApiV1Exception.rejected("VALIDATION_FAILED");}}
    @Transactional(rollbackFor=Exception.class)
    public Map<String,Object> save(JsonNode body,boolean update){
        long shop=scope(update?3:2);if(body==null||!body.isObject())throw ApiV1Exception.rejected("VALIDATION_FAILED");
        var fields=update?Set.of("hotSearchId","version","content","seq","status"):Set.of("content","seq","status");body.fieldNames().forEachRemaining(field->{if(!fields.contains(field))throw ApiV1Exception.rejected("VALIDATION_FAILED");});
        var content=body.get("content");if(content==null||!content.isTextual()||content.textValue().isBlank()||content.textValue().trim().length()>30)throw ApiV1Exception.fieldError("VALIDATION_FAILED","content","请填写30字以内热搜词");
        String text=content.textValue().trim();long seq=integer(body,"seq",0,999999),status=integer(body,"status",0,1),id;
        if(update){id=id(body);long version=integer(body,"version",1,Integer.MAX_VALUE-1);owned(shop,id);if(jdbc.update("UPDATE hot_search SET content=?,title=?,seq=?,status=?,version=version+1 WHERE hot_search_id=? AND shop_id=? AND version=?",text,text,seq,status,id,shop,version)!=1)throw ApiV1Exception.rejected("VERSION_CONFLICT");}
        else{var holder=new GeneratedKeyHolder();jdbc.update(connection->{var statement=connection.prepareStatement("INSERT INTO hot_search(shop_id,content,title,seq,status,version) VALUES(?,?,?,?,?,1)",new String[]{"hot_search_id"});statement.setLong(1,shop);statement.setString(2,text);statement.setString(3,text);statement.setLong(4,seq);statement.setLong(5,status);return statement;},holder);id=Objects.requireNonNull(holder.getKey()).longValue();}
        cache.removeHotSearchListCache(shop);return project(owned(shop,id));
    }
    @Transactional(rollbackFor=Exception.class)
    public void delete(long id,long version){long shop=scope(4);owned(shop,id);if(version<1||jdbc.update("DELETE FROM hot_search WHERE hot_search_id=? AND shop_id=? AND version=?",id,shop,version)!=1)throw ApiV1Exception.rejected("VERSION_CONFLICT");cache.removeHotSearchListCache(shop);}
}
