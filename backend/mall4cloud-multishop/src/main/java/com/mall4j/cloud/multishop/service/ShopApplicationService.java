package com.mall4j.cloud.multishop.service;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.mall4j.cloud.api.auth.dto.MerchantProvisionRequest;
import com.mall4j.cloud.api.auth.feign.MerchantProvisionFeignClient;
import com.mall4j.cloud.api.biz.dto.*;
import com.mall4j.cloud.api.biz.feign.FileReferenceFeignClient;
import com.mall4j.cloud.api.leaf.feign.SegmentFeignClient;
import com.mall4j.cloud.api.product.feign.CategoryFeignClient;
import com.mall4j.cloud.api.multishop.vo.MerchantActivationContext;
import com.mall4j.cloud.api.user.dto.ConsumerMessageEvent;
import com.mall4j.cloud.api.user.feign.ConsumerMessageFeignClient;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.BusinessAccess;
import io.seata.spring.annotation.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.time.Instant;
import java.util.*;
import static com.mall4j.cloud.common.util.BusinessInput.*;

@Service
public class ShopApplicationService {
 private static final Set<String> DETAILS=Set.of("shopName","contactName","contactPhone","categoryIds","description","businessAddress","qualificationFileIds");
 @org.springframework.beans.factory.annotation.Autowired private ShopDetailService shopDetails;
 private final JdbcTemplate jdbc;private final ObjectMapper json;private final BusinessAccess access;private final SegmentFeignClient leaf;private final FileReferenceFeignClient files;private final CategoryFeignClient categories;private final MerchantProvisionFeignClient auth;private final ConsumerMessageFeignClient messages;
 public ShopApplicationService(JdbcTemplate jdbc,ObjectMapper json,BusinessAccess access,SegmentFeignClient leaf,FileReferenceFeignClient files,CategoryFeignClient categories,MerchantProvisionFeignClient auth,ConsumerMessageFeignClient messages){this.jdbc=jdbc;this.json=json;this.access=access;this.leaf=leaf;this.files=files;this.categories=categories;this.auth=auth;this.messages=messages;}
 private String select(){return "SELECT *,CAST(details_json AS CHAR) AS details,DATE_FORMAT(submitted_at,'%Y-%m-%dT%H:%i:%s.%fZ') AS submitted_time,DATE_FORMAT(decision_at,'%Y-%m-%dT%H:%i:%s.%fZ') AS decision_time FROM morrow_shop_application";}
 public Map<String,Object> mine(){var rows=jdbc.queryForList(select()+" WHERE applicant_user_id=?",BusinessAccess.consumer());return rows.isEmpty()?null:view(rows.get(0));}
 @GlobalTransactional(name="shop-application-save",rollbackFor=Exception.class) @Transactional(rollbackFor=Exception.class)
 public Map<String,Object> save(JsonNode body,boolean submit,String key){
  long user=BusinessAccess.consumer();Set<String> allowed=new HashSet<>(DETAILS);allowed.add("version");fields(body,allowed,"version");int expected=(int)number(body,"version",0,Integer.MAX_VALUE-1);if(submit)key(key);
  var rows=jdbc.queryForList(select()+" WHERE applicant_user_id=? FOR UPDATE",user);Map<String,Object> previous=rows.isEmpty()?null:rows.get(0);
  String digest=hash("SUBMIT|"+canonical(body));if(submit){var replay=replay(0,user,key,"SUBMIT",digest);if(replay!=null)return replay;}
  if(previous!=null && !Set.of("DRAFT","REJECTED").contains(previous.get("status")))throw ApiV1Exception.rejected("APPLICATION_STATE_CONFLICT");
  if(expected!=(previous==null?0:n(previous,"version")))throw ApiV1Exception.rejected("VERSION_CONFLICT");
  ObjectNode details=previous==null?json.createObjectNode():(ObjectNode)decode(previous.get("details").toString());for(String field:DETAILS)if(body.has(field))details.set(field,body.get(field));
  if(submit)for(String field:DETAILS)if(!body.has(field))throw field(field,"提交必须提供完整资料");
  validate(details,submit);long application=previous==null?next("mall4cloud-shop-application"):n(previous,"application_id");
  if(submit)nameAvailable(text(details,"shopName",2,30));
  var ids=fileIds(details);claim(user,application,ids);
  if(previous==null){try{jdbc.update("INSERT INTO morrow_shop_application(application_id,applicant_user_id,details_json,status,submitted_at) VALUES(?,?,CAST(? AS JSON),?,?)",application,user,encode(details),submit?"SUBMITTED":"DRAFT",submit?java.time.LocalDateTime.now(java.time.ZoneOffset.UTC):null);}catch(DuplicateKeyException concurrent){throw ApiV1Exception.rejected("VERSION_CONFLICT");}}
  else if(jdbc.update("UPDATE morrow_shop_application SET details_json=CAST(? AS JSON),status=?,version=version+1,submitted_at=CASE WHEN ?=1 THEN UTC_TIMESTAMP(3) ELSE submitted_at END,decision_at=NULL,rejection_reason=NULL WHERE application_id=? AND version=? AND version<2147483647",encode(details),submit?"SUBMITTED":"DRAFT",submit?1:0,application,expected)!=1)throw ApiV1Exception.rejected("VERSION_CONFLICT");
  if(previous!=null && "DRAFT".equals(previous.get("status"))){var removed=new ArrayList<>(fileIds(decode(previous.get("details").toString())));removed.removeAll(ids);if(!removed.isEmpty())ensure(files.release(reference(user,application,removed)));}
  var updated=load(application,false);audit(updated,0,user,submit?"SUBMIT":"DRAFT",submit?"申请人提交审核":"保存本人草稿");var result=view(updated);if(submit){remember(0,user,key,"SUBMIT",digest,application,result);notice(updated,"SUBMITTED","入驻申请已提交","平台将审核你的入驻资料。");}return result;
 }
 public Map<String,Object> page(int page,int size,String status,String keyword){
  access.require(2,"/p/shop_applications/page",1);com.mall4j.cloud.common.util.BusinessInput.page(page,size);if(status!=null && !Set.of("DRAFT","SUBMITTED","APPROVED","REJECTED").contains(status) || keyword!=null && keyword.length()>100)throw ApiV1Exception.rejected("VALIDATION_FAILED");
  List<Object> args=new ArrayList<>();String filter=" WHERE 1=1";if(status!=null){filter+=" AND status=?";args.add(status);}if(keyword!=null && !keyword.isBlank()){filter+=" AND JSON_UNQUOTE(JSON_EXTRACT(details_json,'$.shopName')) LIKE ?";args.add("%"+keyword+"%");}
  long total=jdbc.queryForObject("SELECT COUNT(*) FROM morrow_shop_application"+filter,Long.class,args.toArray());args.add(size);args.add((page-1)*size);var list=jdbc.queryForList(select()+filter+" ORDER BY application_id DESC LIMIT ? OFFSET ?",args.toArray()).stream().map(this::view).toList();return Map.of("list",list,"total",total,"pageNum",page,"pageSize",size,"pages",(total+size-1)/size);
 }
 public Map<String,Object> detail(long application){access.require(2,"/p/shop_applications/"+application,1);return view(load(application,false));}
 /** Only the protected workbench bridge calls this projection; use the same facts as application detail. */
 public List<Map<String,Object>> workbenchApplications(){return jdbc.queryForList(select()+" WHERE status<>'DRAFT' ORDER BY submitted_at DESC,application_id DESC LIMIT 5").stream().map(row->{var full=view(row);Map<String,Object> minimal=new LinkedHashMap<>();for(String key:List.of("applicationId","shopName","status","submittedAt","shopId","version"))minimal.put(key,full.get(key));minimal.put("minimalSummary",true);return minimal;}).toList();}
 public Map<String,Object> qualification(long application,long file){access.require(2,"/p/shop_applications/"+application+"/qualifications/"+file,1);var row=load(application,false);if(!fileIds(decode(row.get("details").toString())).contains(file))throw ApiV1Exception.rejected("NOT_FOUND");var request=new FileReferenceAccessRequest();request.setFileId(file);request.setReferenceType("SHOP_APPLICATION");request.setReferenceId(Long.toString(application));var response=files.signedRead(request);ensure(response);if(response.getData()==null)throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");return Map.of("fileId",Long.toString(file),"url",response.getData());}
 @GlobalTransactional(name="shop-application-review",rollbackFor=Exception.class) @Transactional(rollbackFor=Exception.class)
 public Map<String,Object> review(long application,JsonNode body,String key){
  var actor=access.require(2,"/p/shop_applications/"+application+"/review",2);key(key);fields(body,Set.of("decision","reason","version","merchantAccount"),"decision","reason","version");int version=version(body);String decision=text(body,"decision",1,16),reason=text(body,"reason",1,500);if(!Set.of("APPROVE","REJECT").contains(decision))throw field("decision","审核决定无效");
  var row=load(application,true);String digest=hash(application+"|"+canonical(body));var replay=replay(2,actor.getUserId(),key,"REVIEW",digest);if(replay!=null)return replay;
  if(!"SUBMITTED".equals(row.get("status")))throw ApiV1Exception.rejected("APPLICATION_STATE_CONFLICT");if(n(row,"version")!=version)throw ApiV1Exception.rejected("VERSION_CONFLICT");
  Long shop=null,merchant=null;String username=null;
  if("APPROVE".equals(decision)){
   var details=decode(row.get("details").toString());validate(details,true);claim(n(row,"applicant_user_id"),application,fileIds(details));String name=text(details,"shopName",2,30);nameAvailable(name);
   shop=next("mall4cloud-shop-detail");merchant=next("mall4cloud-multishop-user");username="m"+Long.toString(shop,36);
   if(body.has("merchantAccount")){fields(body.get("merchantAccount"),Set.of("userName"),"userName");username=text(body.get("merchantAccount"),"userName",4,16);}if(!username.matches("(?![0-9]+$)[A-Za-z0-9_]{4,16}"))throw field("merchantAccount","账号格式无效");
   try{jdbc.update("INSERT INTO morrow_shop_name_claim(shop_name,shop_id,application_id) VALUES(?,?,?)",name,shop,application);}catch(DuplicateKeyException conflict){throw ApiV1Exception.rejected("SHOP_NAME_EXISTS");}
   jdbc.update("INSERT INTO shop_detail(shop_id,shop_name,intro,shop_status,business_license,type,onboarding_pending,create_time,update_time) VALUES(?,?,?,0,'',2,1,UTC_TIMESTAMP(3),UTC_TIMESTAMP(3))",shop,name,text(details,"description",0,500).substring(0,Math.min(200,text(details,"description",0,500).length())));
   jdbc.update("INSERT INTO shop_user(shop_user_id,shop_id,nick_name,phone_num,has_account,status,create_time,update_time) VALUES(?,?,?,?,1,1,UTC_TIMESTAMP(3),UTC_TIMESTAMP(3))",merchant,shop,text(details,"contactName",2,20),text(details,"contactPhone",11,11));
   var provision=auth.provision(new MerchantProvisionRequest(application,n(row,"applicant_user_id"),shop,merchant,username));ensure(provision);if(!Boolean.TRUE.equals(provision.getData()))throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
  }else if(body.has("merchantAccount"))throw field("merchantAccount","驳回不接受账号字段");
  if(jdbc.update("UPDATE morrow_shop_application SET status=?,version=version+1,decision_at=UTC_TIMESTAMP(3),rejection_reason=?,shop_id=?,merchant_user_id=?,merchant_username=? WHERE application_id=? AND version=? AND status='SUBMITTED' AND version<2147483647","APPROVE".equals(decision)?"APPROVED":"REJECTED","REJECT".equals(decision)?reason:null,shop,merchant,username,application,version)!=1)throw ApiV1Exception.rejected("VERSION_CONFLICT");
  var updated=load(application,false);audit(updated,2,actor.getUserId(),decision,reason);var result=view(updated);remember(2,actor.getUserId(),key,"REVIEW",digest,application,result);notice(updated,decision,"APPROVE".equals(decision)?"入驻申请已通过":"入驻申请需修改","APPROVE".equals(decision)?"请在本人入驻页验证短信，设置商家密码后激活店铺。":reason);return result;
 }
 public MerchantActivationContext context(long user,long shop){if(user<=0 || shop<=0)throw ApiV1Exception.rejected("NOT_FOUND");var rows=jdbc.queryForList(select()+" WHERE applicant_user_id=? AND shop_id=? AND status='APPROVED'",user,shop);if(rows.isEmpty())throw ApiV1Exception.rejected("APPLICATION_STATE_CONFLICT");var row=rows.get(0);return new MerchantActivationContext(n(row,"application_id"),user,shop,n(row,"merchant_user_id"),row.get("merchant_username").toString(),n(row,"merchant_activated")==1);}
 @Transactional(rollbackFor=Exception.class) @GlobalLock(lockRetryTimes=0)
 public boolean activate(MerchantActivationContext input){if(input==null)throw ApiV1Exception.rejected("VALIDATION_FAILED");var row=load(input.applicationId(),true);if(!"APPROVED".equals(row.get("status")) || n(row,"applicant_user_id")!=input.applicantUserId() || n(row,"shop_id")!=input.shopId() || n(row,"merchant_user_id")!=input.merchantUserId() || !Objects.equals(row.get("merchant_username"),input.userName()))throw ApiV1Exception.rejected("APPLICATION_STATE_CONFLICT");if(n(row,"merchant_activated")==1){evictShopAfterCommit(input.shopId());return true;}
  if(jdbc.update("UPDATE shop_detail SET onboarding_pending=0,shop_status=1,update_time=UTC_TIMESTAMP(3) WHERE shop_id=? AND onboarding_pending=1 AND shop_status=0",input.shopId())!=1)throw ApiV1Exception.rejected("APPLICATION_STATE_CONFLICT");
  if(jdbc.update("UPDATE morrow_shop_application SET merchant_activated=1,version=version+1 WHERE application_id=? AND merchant_activated=0 AND version<2147483647",input.applicationId())!=1)throw ApiV1Exception.rejected("VERSION_CONFLICT");
  jdbc.update("UPDATE morrow_shop_settings SET version=version+1 WHERE shop_id=? AND version<2147483647",input.shopId());var updated=load(input.applicationId(),false);audit(updated,0,input.applicantUserId(),"ACTIVATE","申请人短信验证并设置商家密码");notice(updated,"ACTIVATED","商家账号已激活","可使用商家账号登录并维护商品与经营设置。");evictShopAfterCommit(input.shopId());return true;
 }
 private void evictShopAfterCommit(long shop){Runnable evict=()->shopDetails.removeCacheByShopId(shop);if(TransactionSynchronizationManager.isSynchronizationActive())TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void afterCommit(){evict.run();}});else evict.run();}
 private void validate(JsonNode details,boolean complete){
  for(String name:List.of("shopName","contactName","contactPhone","description","businessAddress"))if(details.has(name)){int max=switch(name){case "shopName"->30;case "contactName"->20;case "contactPhone"->11;case "businessAddress"->200;default->500;};int min=complete?switch(name){case "shopName","contactName"->2;case "contactPhone"->11;case "businessAddress"->5;default->0;}:0;String value=text(details,name,min,max);if(name.equals("shopName") && !value.equals(value.trim()))throw field(name,"店名不能有首尾空白");if(name.equals("contactPhone") && !value.isEmpty() && !value.matches("1[3-9][0-9]{9}"))throw field(name,"手机号无效");}else if(complete)throw field(name,"字段必填");
  for(String field:List.of("categoryIds","qualificationFileIds")){var array=details.get(field);int max=field.equals("categoryIds")?20:9;if(array==null){if(complete)throw field(field,"字段必填");continue;}if(!array.isArray() || array.size()>max || complete && array.isEmpty())throw field(field,"列表长度无效");Set<Long> unique=new HashSet<>();for(var value:array){if(!value.isTextual() || !unique.add(id(value.textValue())))throw field(field,"ID必须是唯一字符串");if(complete && field.equals("categoryIds")){long category=id(value.textValue());var response=categories.consumerCategory(category);ensure(response);if(response.getData()==null || !Integer.valueOf(2).equals(response.getData().getLevel()))throw field(field,"请选择启用的平台叶子分类");var current=response.getData();for(int depth=0;depth<2;depth++){var parent=categories.consumerCategory(current.getParentId());ensure(parent);if(parent.getData()==null)throw field(field,"分类上级不可用");current=parent.getData();}}}}
 }
 private List<Long> fileIds(JsonNode details){List<Long> ids=new ArrayList<>();if(details.path("qualificationFileIds").isArray())for(var item:details.get("qualificationFileIds"))ids.add(id(item.textValue()));return ids;}
 private FileReferenceRequest reference(long user,long application,List<Long> ids){var request=new FileReferenceRequest();request.setFileIds(ids);request.setScene("SHOP_QUALIFICATION");request.setReferenceType("SHOP_APPLICATION");request.setReferenceId(Long.toString(application));request.setOwnerSysType(0);request.setOwnerUserId(user);return request;}
 private void claim(long user,long application,List<Long> ids){if(ids.isEmpty())return;var response=files.claim(reference(user,application,ids));ensure(response);if(response.getData()==null || response.getData().size()!=ids.size() || response.getData().stream().anyMatch(file->!Boolean.TRUE.equals(file.getPrivateFile()) || !"CLEAN".equals(file.getScanState()) || !"READY".equals(file.getStatus())))throw ApiV1Exception.rejected("FILE_NOT_READY");}
 private void nameAvailable(String name){if(jdbc.queryForObject("SELECT COUNT(*) FROM morrow_shop_name_claim WHERE shop_name=?",Long.class,name)>0 || jdbc.queryForObject("SELECT COUNT(*) FROM shop_detail WHERE shop_name=? AND shop_status<>-1",Long.class,name)>0)throw ApiV1Exception.rejected("SHOP_NAME_EXISTS");}
 private Map<String,Object> load(long application,boolean lock){var rows=jdbc.queryForList(select()+" WHERE application_id=?"+(lock?" FOR UPDATE":""),application);if(rows.isEmpty())throw ApiV1Exception.rejected("NOT_FOUND");return rows.get(0);}
 private Map<String,Object> view(Map<String,Object> row){Map<String,Object> out=new LinkedHashMap<>();var details=decode(row.get("details").toString());for(String name:DETAILS)out.put(name,details.has(name)?json.convertValue(details.get(name),Object.class):name.endsWith("Ids")?List.of():"");out.put("applicationId",row.get("application_id").toString());out.put("status",row.get("status"));out.put("version",row.get("version"));out.put("submittedAt",row.get("submitted_time"));out.put("decisionAt",row.get("decision_time"));out.put("rejectionReason",row.get("rejection_reason"));out.put("shopId",row.get("shop_id")==null?null:row.get("shop_id").toString());out.put("merchantUserName",row.get("merchant_username"));out.put("merchantActivated",n(row,"merchant_activated")==1);return out;}
 private Map<String,Object> replay(int sys,long actor,String key,String action,String digest){var old=jdbc.queryForList("SELECT action,request_digest,CAST(response_json AS CHAR) AS response FROM morrow_shop_application_operation WHERE actor_sys_type=? AND actor_id=? AND business_key=?",sys,actor,key);if(old.isEmpty())return null;if(!action.equals(old.get(0).get("action")) || !digest.equals(old.get(0).get("request_digest")))throw ApiV1Exception.rejected("IDEMPOTENCY_CONFLICT");return json.convertValue(decode(old.get(0).get("response").toString()),Map.class);}
 private void remember(int sys,long actor,String key,String action,String digest,long application,Map<String,Object> result){jdbc.update("INSERT INTO morrow_shop_application_operation(actor_sys_type,actor_id,business_key,action,request_digest,application_id,response_json) VALUES(?,?,?,?,?,?,CAST(? AS JSON))",sys,actor,key,action,digest,application,encode(result));}
 private void audit(Map<String,Object> row,int sys,long actor,String action,String reason){jdbc.update("INSERT INTO morrow_shop_application_audit(application_id,actor_sys_type,actor_id,action,version,reason,details_json) VALUES(?,?,?,?,?,?,CAST(? AS JSON))",row.get("application_id"),sys,actor,action,row.get("version"),reason,row.get("details"));}
 private void notice(Map<String,Object> row,String action,String title,String content){var response=messages.accept(new ConsumerMessageEvent("application-"+row.get("application_id")+"-"+action+"-"+row.get("version"),n(row,"applicant_user_id"),"SHOP_APPLICATION",title,content,"SHOP_APPLICATION",row.get("application_id").toString(),Instant.now().toString()));ensure(response);if(response.getData()==null)throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");}
 private long next(String tag){var response=leaf.getSegmentId(tag);ensure(response);if(response.getData()==null || response.getData()<=0)throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");return response.getData();}
 private void ensure(ServerResponseEntity<?> response){if(response==null || !response.isSuccess())throw ApiV1Exception.rejected(response!=null && Set.of("FILE_NOT_READY","NOT_FOUND","RESOURCE_CONFLICT","FORBIDDEN").contains(response.getCode())?response.getCode():"SERVICE_UNAVAILABLE");}
 private long n(Map<String,Object> row,String name){return ((Number)row.get(name)).longValue();}
 private JsonNode decode(String value){try{return json.readTree(value);}catch(Exception ex){throw new IllegalStateException("Application snapshot unavailable",ex);}}
 private String encode(Object value){try{return json.writeValueAsString(value);}catch(Exception ex){throw new IllegalStateException("Application snapshot unavailable",ex);}}
 private String canonical(JsonNode value){try{return json.writer().with(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS).writeValueAsString(json.convertValue(value,Object.class));}catch(Exception ex){throw new IllegalStateException("Application request unavailable",ex);}}
 private String hash(String value){try{return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8)));}catch(Exception ex){throw new IllegalStateException(ex);}}
}
