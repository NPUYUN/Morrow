package com.mall4j.cloud.multishop.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.mall4j.cloud.api.biz.dto.FileReferenceRequest;
import com.mall4j.cloud.api.biz.feign.FileReferenceFeignClient;
import com.mall4j.cloud.api.leaf.feign.SegmentFeignClient;
import com.mall4j.cloud.api.product.feign.ProductFeignClient;
import com.mall4j.cloud.api.product.feign.SkuFeignClient;
import com.mall4j.cloud.api.rbac.feign.PermissionFeignClient;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.security.AuthUserContext;
import org.springframework.stereotype.Service;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import io.seata.spring.annotation.GlobalTransactional;
import java.util.*;
import java.time.*;

@Service
public class ActivityManagementService {
    @org.springframework.beans.factory.annotation.Value("${morrow.marketing.transactions-enabled:false}") private boolean transactionsEnabled;
    @org.springframework.beans.factory.annotation.Autowired private FileReleaseOutboxService fileReleases;
    private final JdbcTemplate jdbc; private final PermissionFeignClient permissions; private final SegmentFeignClient leaf;
    private final FileReferenceFeignClient files; private final SkuFeignClient skus; private final ProductFeignClient products;
    public ActivityManagementService(JdbcTemplate jdbc,PermissionFeignClient permissions,SegmentFeignClient leaf,FileReferenceFeignClient files,SkuFeignClient skus,ProductFeignClient products){this.jdbc=jdbc;this.permissions=permissions;this.leaf=leaf;this.files=files;this.skus=skus;this.products=products;}
    private long scope(String role,int method) {
        var user=AuthUserContext.get(); boolean platform="p".equals(role);
        if(user==null || user.getUserId()==null || !Objects.equals(user.getSysType(),platform?2:1) || !platform&&(user.getTenantId()==null||user.getTenantId()<=0))throw ApiV1Exception.rejected("FORBIDDEN");
        var result=permissions.checkPermission(user.getUserId(),user.getSysType(),"/"+role+"/activities",user.getIsAdmin(),user.getTenantId(),method);
        if(result==null||!result.isSuccess()||!Boolean.TRUE.equals(result.getData()))throw ApiV1Exception.rejected("FORBIDDEN");
        return platform?0:user.getTenantId();
    }
    private long id(String value){try {if(value==null||!value.matches("[1-9][0-9]{0,18}"))throw new IllegalArgumentException();return Long.parseLong(value);}catch(RuntimeException e){throw ApiV1Exception.rejected("VALIDATION_FAILED");}}
    private Map<String,Object> owned(long shop,long activity,boolean lock){var rows=jdbc.queryForList("SELECT * FROM morrow_marketing_activity WHERE activity_id=? AND (shop_id=? OR (?=0 AND owner_scope='PLATFORM' AND shop_id IS NULL))"+(lock?" FOR UPDATE":""),activity,shop,shop);if(rows.size()!=1)throw ApiV1Exception.rejected("NOT_FOUND");return rows.get(0);}
    private Map<String,Object> project(Map<String,Object> row,boolean publicRead){
        long activity=((Number)row.get("activity_id")).longValue();Map<String,Object> out=new LinkedHashMap<>();out.put("activityId",Long.toString(activity));out.put("name",row.get("name"));out.put("bannerFileId",row.get("banner_file_id").toString());out.put("bannerUrl",Objects.toString(row.get("banner_url"),""));out.put("startsAt",time(row.get("starts_at")).toString());out.put("endsAt",time(row.get("ends_at")).toString());
        String state=row.get("status").toString(); if(Set.of("ACTIVE","SCHEDULED").contains(state))state=Instant.now().isBefore(time(row.get("starts_at")))?"SCHEDULED":Instant.now().isBefore(time(row.get("ends_at")))?"ACTIVE":"ENDED";
        out.put("shopId",row.get("shop_id")==null?null:row.get("shop_id").toString());out.put("scope",row.get("owner_scope"));out.put("status",state);out.put("version",row.get("version"));out.put("serverTime",Instant.now().toString());out.put("transactionEnabled",transactionsEnabled);
        var lines=jdbc.queryForList("SELECT sku_id,activity_price_fee,activity_stock,reserved_stock,sold_stock,per_user_limit FROM morrow_marketing_activity_sku WHERE activity_id=? ORDER BY sku_id",activity);
        out.put("skus",lines.stream().map(line->{Map<String,Object> result=new LinkedHashMap<>();result.put("skuId",line.get("sku_id").toString());result.put("activityPriceFee",line.get("activity_price_fee"));result.put("activityStock",line.get("activity_stock"));result.put("reservedStock",line.get("reserved_stock"));result.put("soldStock",line.get("sold_stock"));result.put("perUserLimit",line.get("per_user_limit"));return result;}).toList());
        out.put("products",List.of());out.put("productsStatus","NOT_REQUESTED");return out;
    }
    private Instant time(Object raw){return raw instanceof java.sql.Timestamp t?t.toLocalDateTime().toInstant(ZoneOffset.UTC):raw instanceof LocalDateTime t?t.toInstant(ZoneOffset.UTC):Instant.parse(raw.toString());}
    public Map<String,Object> detail(String role,String activity){return project(owned(scope(role,1),id(activity),false),false);}
    public Map<String,Object> page(String role,int page,int size){return page(role,page,size,null);}
    public Map<String,Object> page(String role,int page,int size,String keyword){long shop=scope(role,1);return pageRows(shop,false,page,size,keyword);}
    private Map<String,Object> pageRows(Long shop,boolean published,int page,int size,String keyword){if(page<1||page>500||size<1||size>100||keyword!=null&&keyword.length()>100)throw ApiV1Exception.rejected("VALIDATION_FAILED");String where=published?" WHERE status IN ('ACTIVE','SCHEDULED')":" WHERE (shop_id=? OR (?=0 AND owner_scope='PLATFORM' AND shop_id IS NULL))";List<Object> args=new ArrayList<>();if(!published){args.add(shop);args.add(shop);}if(keyword!=null&&!keyword.isBlank()){where+=" AND name LIKE ?";args.add("%"+keyword+"%");}long total=Objects.requireNonNull(jdbc.queryForObject("SELECT COUNT(*) FROM morrow_marketing_activity"+where,Long.class,args.toArray()));args.add(size);args.add((page-1)*size);var rows=jdbc.queryForList("SELECT * FROM morrow_marketing_activity"+where+" ORDER BY activity_id DESC LIMIT ? OFFSET ?",args.toArray());return Map.of("list",rows.stream().map(row->project(row,published)).toList(),"total",total,"pages",(total+size-1)/size,"pageNum",page,"pageSize",size);}
    public Map<String,Object> publicPage(int page,int size){return pageRows(null,true,page,size,null);}
    public Map<String,Object> publicDetail(String activity){var rows=jdbc.queryForList("SELECT * FROM morrow_marketing_activity WHERE activity_id=? AND status IN ('ACTIVE','SCHEDULED')",id(activity));if(rows.isEmpty())throw ApiV1Exception.rejected("NOT_FOUND");var out=project(rows.get(0),true);
        try {
            var entries=jdbc.queryForList("SELECT sku_id FROM morrow_marketing_activity_sku WHERE activity_id=? ORDER BY sku_id LIMIT 100",id(activity));
            var response=products.consumerCards(new com.mall4j.cloud.api.product.dto.ConsumerCardQuery("SKU",entries.stream().map(entry->((Number)entry.get("sku_id")).longValue()).toList(),rows.get(0).get("shop_id")==null?0L:((Number)rows.get(0).get("shop_id")).longValue()));
            if(response==null||!response.isSuccess()||response.getData()==null)throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
            var cards=new LinkedHashMap<String,com.mall4j.cloud.api.product.vo.ConsumerProductCardVO>();
            for(var card:response.getData())cards.putIfAbsent(card.spuId(),card);
            out.put("products",new ArrayList<>(cards.values()));out.put("productsStatus",cards.isEmpty()?"EMPTY":"AVAILABLE");
        }catch(RuntimeException e){out.put("productsStatus","UNAVAILABLE");}
        return out;}
    private long integer(JsonNode body,String key,long min,long max){var value=body.get(key);if(value==null||!value.isIntegralNumber()||!value.canConvertToLong()||value.longValue()<min||value.longValue()>max)throw ApiV1Exception.fieldError("VALIDATION_FAILED",key,"整数范围无效");return value.longValue();}
    @GlobalTransactional(name="activity-management-write",rollbackFor=Exception.class)
    @Transactional(rollbackFor=Exception.class)
    public Map<String,Object> save(String role,JsonNode body,boolean update){
        long shop=scope(role,update?3:2);var user=AuthUserContext.get();
        if(body==null||!body.isObject())throw ApiV1Exception.rejected("VALIDATION_FAILED");
        Set<String> allowed=Set.of("activityId","version","name","bannerFileId","startsAt","endsAt","skus");body.fieldNames().forEachRemaining(key->{if(!allowed.contains(key))throw ApiV1Exception.rejected("VALIDATION_FAILED");});
        String name=body.path("name").asText("").trim();if(name.isEmpty()||name.length()>100||!body.path("bannerFileId").isTextual())throw ApiV1Exception.rejected("VALIDATION_FAILED");
        Instant start,end;try{start=Instant.parse(body.path("startsAt").textValue());end=Instant.parse(body.path("endsAt").textValue());}catch(Exception e){throw ApiV1Exception.rejected("VALIDATION_FAILED");}if(!end.isAfter(start))throw ApiV1Exception.rejected("VALIDATION_FAILED");
        var lines=body.path("skus");if(!lines.isArray()||lines.isEmpty()||lines.size()>100)throw ApiV1Exception.rejected("VALIDATION_FAILED");Set<Long> seen=new HashSet<>();
        for(var line:lines){long sku=id(line.path("skuId").asText());if(!seen.add(sku)||line.size()!=4)throw ApiV1Exception.rejected("VALIDATION_FAILED");integer(line,"activityPriceFee",0,1_000_000_000_000L);integer(line,"activityStock",0,Integer.MAX_VALUE);integer(line,"perUserLimit",1,999);}
        validateSkuScope(shop,new ArrayList<>(seen));
        long activity,version=1; Long previousBanner=null; Map<String,Object> previous=null;
        if(update){activity=id(body.path("activityId").asText());version=integer(body,"version",1,Integer.MAX_VALUE-1);var old=owned(shop,activity,true);previous=old;previousBanner=((Number)old.get("banner_file_id")).longValue();if(!"DRAFT".equals(old.get("status"))||((Number)old.get("version")).longValue()!=version)throw ApiV1Exception.rejected("VERSION_CONFLICT");}
        else{var generated=leaf.getSegmentId("mall4cloud-marketing-activity");if(generated==null||!generated.isSuccess()||generated.getData()==null)throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");activity=generated.getData();}
        long banner=id(body.path("bannerFileId").textValue());var claim=new FileReferenceRequest();claim.setFileIds(List.of(banner));claim.setScene("SHOP_BANNER");claim.setReferenceType("SHOP_BANNER");claim.setReferenceId("activity-"+activity+"-v"+(update?version+1:1));claim.setOwnerSysType(user.getSysType());claim.setOwnerUserId(user.getUserId());claim.setTenantId(shop==0?null:shop);
        if(org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive()) {
            org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(new org.springframework.transaction.support.TransactionSynchronization(){
                @Override public void afterCompletion(int status){if(status==STATUS_ROLLED_BACK){String xid=io.seata.core.context.RootContext.unbind();try{fileReleases.enqueueAfterRollback(claim);}finally{if(xid!=null)io.seata.core.context.RootContext.bind(xid);}}}
            });
        }
        var result=files.claim(claim);if(result==null||!result.isSuccess()||result.getData()==null||result.getData().size()!=1||result.getData().get(0).getUrl()==null)throw ApiV1Exception.rejected("FILE_NOT_READY");String url=result.getData().get(0).getUrl();
        if(update){if(jdbc.update("UPDATE morrow_marketing_activity SET name=?,banner_file_id=?,banner_url=?,banner_owner_user_id=?,banner_reference_id=?,starts_at=?,ends_at=?,version=version+1 WHERE activity_id=? AND version=? AND status='DRAFT'",name,banner,url,user.getUserId(),claim.getReferenceId(),LocalDateTime.ofInstant(start,ZoneOffset.UTC),LocalDateTime.ofInstant(end,ZoneOffset.UTC),activity,version)!=1)throw ApiV1Exception.rejected("VERSION_CONFLICT");jdbc.update("DELETE FROM morrow_marketing_activity_sku WHERE activity_id=?",activity);}
        else jdbc.update("INSERT INTO morrow_marketing_activity(activity_id,owner_scope,shop_id,name,banner_file_id,banner_url,banner_owner_user_id,banner_reference_id,starts_at,ends_at,status,version,created_by) VALUES(?,?,?,?,?,?,?,?,?,?,'DRAFT',1,?)",activity,shop==0?"PLATFORM":"SHOP",shop==0?null:shop,name,banner,url,user.getUserId(),claim.getReferenceId(),LocalDateTime.ofInstant(start,ZoneOffset.UTC),LocalDateTime.ofInstant(end,ZoneOffset.UTC),user.getUserId());
        for(var line:lines)jdbc.update("INSERT INTO morrow_marketing_activity_sku(activity_id,sku_id,activity_price_fee,activity_stock,per_user_limit) VALUES(?,?,?,?,?)",activity,id(line.path("skuId").asText()),line.path("activityPriceFee").longValue(),line.path("activityStock").intValue(),line.path("perUserLimit").intValue());
        if(previous!=null)queueOldImage(previous);
        return project(owned(shop,activity,false),false);
    }
    private void queueOldImage(Map<String,Object> row){
        if(row.get("banner_owner_user_id")==null || row.get("banner_reference_id")==null)return;
        var request=new FileReferenceRequest();request.setFileIds(List.of(((Number)row.get("banner_file_id")).longValue()));request.setScene("SHOP_BANNER");request.setReferenceType("SHOP_BANNER");request.setReferenceId(row.get("banner_reference_id").toString());request.setOwnerSysType("PLATFORM".equals(row.get("owner_scope"))?2:1);request.setOwnerUserId(((Number)row.get("banner_owner_user_id")).longValue());request.setTenantId(row.get("shop_id")==null?null:((Number)row.get("shop_id")).longValue());fileReleases.enqueue(request);
    }
    private void validateSkuScope(long shop,List<Long> ids){var response=products.consumerCards(new com.mall4j.cloud.api.product.dto.ConsumerCardQuery("SKU",ids,shop));if(response==null||!response.isSuccess()||response.getData()==null)throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");if(response.getData().size()!=ids.size())throw ApiV1Exception.rejected("PRODUCT_UNAVAILABLE");}
    @Transactional(rollbackFor=Exception.class)
    public Map<String,Object> action(String role,String activityId,String action,long version,String key,String reason) {
        long shop=scope(role,2),activity=id(activityId);var user=AuthUserContext.get();
        if(!Set.of("publish","disable").contains(action)||key==null||!key.matches("[A-Za-z0-9_-]{16,128}")||version<1)throw ApiV1Exception.rejected("VALIDATION_FAILED");
        var current=owned(shop,activity,true);
        if("disable".equals(action)&&(reason==null||reason.isBlank()||reason.length()>500))throw ApiV1Exception.rejected("VALIDATION_FAILED");
        String requestText=version+"|"+action+"|"+Objects.toString(reason,"");
        String requestHash;
        try{requestHash=java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(requestText.getBytes(java.nio.charset.StandardCharsets.UTF_8)));}catch(Exception e){throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");}
        String hashed;
        try {hashed=java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(key.getBytes(java.nio.charset.StandardCharsets.UTF_8)));}catch(Exception e){throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");}
        String operation="activity-"+action+"-"+activity+"-"+hashed;
        var grant=permissions.checkPermission(user.getUserId(),user.getSysType(),"/"+role+"/activities/"+action,user.getIsAdmin(),user.getTenantId(),2);
        if(grant==null||!grant.isSuccess()||!Boolean.TRUE.equals(grant.getData()))throw ApiV1Exception.rejected("FORBIDDEN");
        var replay=jdbc.queryForList("SELECT actor_id,request_digest,response_json FROM morrow_marketing_idempotent_operation WHERE business_key=? FOR UPDATE",operation);
        if(!replay.isEmpty()){
            var row=replay.get(0);if(((Number)row.get("actor_id")).longValue()!=user.getUserId()||!requestHash.equals(row.get("request_digest")))throw ApiV1Exception.rejected("IDEMPOTENCY_CONFLICT");
            try{return new com.fasterxml.jackson.databind.ObjectMapper().readValue(row.get("response_json").toString(),new com.fasterxml.jackson.core.type.TypeReference<Map<String,Object>>(){});}catch(Exception e){throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");}
        }
        if(((Number)current.get("version")).longValue()!=version)throw ApiV1Exception.rejected("VERSION_CONFLICT");
        if("publish".equals(action)&&(!"DRAFT".equals(current.get("status"))||!time(current.get("ends_at")).isAfter(Instant.now())||current.get("banner_url")==null))throw ApiV1Exception.rejected("RESOURCE_CONFLICT");
        if("publish".equals(action)){var ids=jdbc.queryForList("SELECT sku_id FROM morrow_marketing_activity_sku WHERE activity_id=? ORDER BY sku_id",Long.class,activity);if(ids.isEmpty()||ids.size()>100)throw ApiV1Exception.rejected("VALIDATION_FAILED");validateSkuScope(shop,ids);}
        String state="publish".equals(action)?"SCHEDULED":"DISABLED";
        if(jdbc.update("UPDATE morrow_marketing_activity SET status=?,version=version+1 WHERE activity_id=? AND version=?",state,activity,version)!=1)throw ApiV1Exception.rejected("VERSION_CONFLICT");
        var result=project(owned(shop,activity,false),false);
        try{jdbc.update("INSERT INTO morrow_marketing_idempotent_operation(business_key,request_digest,action,resource_id,actor_id,request_json,response_json) VALUES(?,?,?,?,?,CAST(? AS JSON),CAST(? AS JSON))",operation,requestHash,"ACTIVITY_"+action,activity,user.getUserId(),new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(Map.of("version",version,"reason",Objects.toString(reason,""))),new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(result));}catch(com.fasterxml.jackson.core.JsonProcessingException e){throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");}
        return result;
    }
    @Transactional(rollbackFor=Exception.class)
    public void delete(String role,String activityId,long version){long shop=scope(role,4),activity=id(activityId);var row=owned(shop,activity,true);if(!"DRAFT".equals(row.get("status"))||((Number)row.get("version")).longValue()!=version)throw ApiV1Exception.rejected("VERSION_CONFLICT");jdbc.update("DELETE FROM morrow_marketing_activity_sku WHERE activity_id=?",activity);jdbc.update("DELETE FROM morrow_marketing_activity WHERE activity_id=? AND version=?",activity,version);queueOldImage(row);}
}
