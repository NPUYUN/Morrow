package com.mall4j.cloud.multishop.service;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.core.type.TypeReference;
import com.mall4j.cloud.api.product.feign.ProductFeignClient;
import com.mall4j.cloud.api.product.dto.ConsumerCardQuery;
import com.mall4j.cloud.api.leaf.feign.SegmentFeignClient;
import com.mall4j.cloud.api.rbac.feign.PermissionFeignClient;
import com.mall4j.cloud.api.biz.feign.FileReferenceFeignClient;
import com.mall4j.cloud.api.biz.dto.FileReferenceRequest;
import com.mall4j.cloud.api.feign.SearchSpuFeignClient;
import com.mall4j.cloud.api.dto.StorefrontSearchQuery;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;
import java.time.*;
@Service
public class StorefrontContentService {
 @org.springframework.beans.factory.annotation.Value("${morrow.storefront.allowed-link-hosts:}") private String allowedLinkHosts;
 @org.springframework.beans.factory.annotation.Autowired private com.mall4j.cloud.api.product.feign.CategoryFeignClient categories;
 private void category(long id){var response=categories.consumerCategory(id);if(response==null||!response.isSuccess()||response.getData()==null)throw ApiV1Exception.rejected("NOT_FOUND");}
 @org.springframework.beans.factory.annotation.Value("${biz.oss.resources-url:}") private String mediaBase;
 @org.springframework.beans.factory.annotation.Autowired private ShopDetailService shops;
 private boolean open(long shop){if(shop==0)return true;var details=shops.getByShopId(shop);return details!=null&&Integer.valueOf(1).equals(details.getShopStatus());}
 private final JdbcTemplate jdbc;private final ObjectMapper json;private final ProductFeignClient products;private final SearchSpuFeignClient search;private final SegmentFeignClient leaf;private final PermissionFeignClient permissions;private final FileReferenceFeignClient files;private final FileReleaseOutboxService releases;
 public StorefrontContentService(JdbcTemplate jdbc,ObjectMapper json,ProductFeignClient products,SearchSpuFeignClient search,SegmentFeignClient leaf,PermissionFeignClient permissions,FileReferenceFeignClient files,FileReleaseOutboxService releases){this.jdbc=jdbc;this.json=json;this.products=products;this.search=search;this.leaf=leaf;this.permissions=permissions;this.files=files;this.releases=releases;}
 private RuntimeException invalid(){return ApiV1Exception.rejected("VALIDATION_FAILED");}
 private long scope(String role,int method){var user=AuthUserContext.get();boolean platform="p".equals(role);if(user==null||user.getUserId()==null||!Objects.equals(user.getSysType(),platform?2:1)||!platform&&(user.getTenantId()==null||user.getTenantId()<=0))throw ApiV1Exception.rejected("FORBIDDEN");var result=permissions.checkPermission(user.getUserId(),user.getSysType(),"/"+role+"/storefront",user.getIsAdmin(),user.getTenantId(),method);if(result==null||!result.isSuccess()||!Boolean.TRUE.equals(result.getData()))throw ApiV1Exception.rejected("FORBIDDEN");return platform?0:user.getTenantId();}
 private long id(String raw){try{if(raw==null||!raw.matches("[1-9][0-9]{0,18}"))throw invalid();return Long.parseLong(raw);}catch(RuntimeException e){throw invalid();}}
 private String text(JsonNode node,String key,int max){var value=node.get(key);if(value==null||!value.isTextual()||value.textValue().isBlank()||value.textValue().length()>max)throw invalid();return value.textValue().trim();}
 private long number(JsonNode node,String key,long min,long max){var value=node.get(key);if(value==null||!value.isIntegralNumber()||!value.canConvertToLong()||value.longValue()<min||value.longValue()>max)throw invalid();return value.longValue();}
 private Instant timestamp(JsonNode node,String key){try{return Instant.parse(text(node,key,40));}catch(Exception e){throw invalid();}}
 private String client(JsonNode node){String value=text(node,"client",4);if(!Set.of("WEB","MINI").contains(value))throw invalid();return value;}
 private String table(String resource){return switch(resource){case "sections"->"morrow_storefront_section";case "banners"->"index_img";default->throw invalid();};}
 private String column(String resource){return "sections".equals(resource)?"section_id":"img_id";}
 private Map<String,Object> owned(String resource,long shop,long id,boolean lock){var rows=jdbc.queryForList("SELECT * FROM "+table(resource)+" WHERE "+column(resource)+"=? AND shop_id=?"+(lock?" FOR UPDATE":""),id,shop);if(rows.size()!=1)throw ApiV1Exception.rejected("NOT_FOUND");return rows.get(0);}
 private Map<String,Object> section(Map<String,Object> row){try{var out=json.readValue(row.get("body_json").toString(),new TypeReference<Map<String,Object>>(){});out.put("sectionId",row.get("section_id").toString());out.put("status",row.get("status"));out.put("version",row.get("version"));return out;}catch(Exception e){throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");}}
 private Map<String,Object> banner(Map<String,Object> row){var out=new LinkedHashMap<String,Object>();out.put("imgId",row.get("img_id").toString());out.put("title",row.get("title"));String image=Objects.toString(row.get("img_url"),"");out.put("imgUrl",image.startsWith("https://")||image.startsWith("http://")?image:mediaBase+image);out.put("position",row.get("position"));out.put("linkType",row.get("link_type")!=null?row.get("link_type"):row.get("spu_id")!=null?"SPU":null);out.put("linkValue",row.get("link_value")!=null?row.get("link_value"):row.get("spu_id")!=null?row.get("spu_id").toString():null);out.put("spuId",row.get("spu_id")==null?null:row.get("spu_id").toString());out.put("client",flag(row.get("img_type"))==1?"WEB":"MINI");out.put("seq",row.get("seq"));out.put("status",flag(row.get("status"))==1?"PUBLISHED":"DRAFT");out.put("version",row.get("version"));out.put("fileId",row.get("file_id")==null?null:row.get("file_id").toString());for(String name:List.of("starts_at","ends_at")){Object value=row.get(name);out.put(name.equals("starts_at")?"startsAt":"endsAt",value==null?null:instant(value).toString());}return out;}
 private int flag(Object value){if(value instanceof Boolean bool)return bool?1:0;if(value instanceof Number number)return number.intValue();throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");}
 private Instant instant(Object raw){return raw instanceof java.sql.Timestamp value?value.toLocalDateTime().toInstant(ZoneOffset.UTC):((LocalDateTime)raw).toInstant(ZoneOffset.UTC);}
 public Map<String,Object> list(String role,String resource){long shop=scope(role,1);var rows=jdbc.queryForList("SELECT * FROM "+table(resource)+" WHERE shop_id=? ORDER BY seq DESC,"+column(resource)+" DESC LIMIT 100",shop);return Map.of("list",rows.stream().map(row->resource.equals("sections")?section(row):banner(row)).toList(),"total",rows.size());}
 private FileReferenceRequest reference(long shop,long owner,long file,String ref){var request=new FileReferenceRequest();request.setFileIds(List.of(file));request.setScene("SHOP_BANNER");request.setReferenceType("SHOP_BANNER");request.setReferenceId(ref);request.setOwnerSysType(shop==0?2:1);request.setOwnerUserId(owner);request.setTenantId(shop==0?null:shop);return request;}
 private void releaseOld(Map<String,Object> row){if(row.get("file_reference_id")!=null&&row.get("file_owner_user_id")!=null)releases.enqueue(reference(((Number)row.get("shop_id")).longValue(),((Number)row.get("file_owner_user_id")).longValue(),((Number)row.get("file_id")).longValue(),row.get("file_reference_id").toString()));}
 @io.seata.spring.annotation.GlobalTransactional(name="storefront-content-write",rollbackFor=Exception.class)
 @Transactional(rollbackFor=Exception.class)
 public Map<String,Object> save(String role,String resource,JsonNode body,boolean update){
  long shop=scope(role,update?3:2);if(body==null||!body.isObject())throw invalid();boolean sections=resource.equals("sections");table(resource);
  jdbc.update("INSERT IGNORE INTO morrow_storefront_scope(shop_id) VALUES(?)",shop);jdbc.queryForList("SELECT shop_id FROM morrow_storefront_scope WHERE shop_id=? FOR UPDATE",shop);
  String title=text(body,"title",100),client=client(body);Instant starts=timestamp(body,"startsAt"),ends=timestamp(body,"endsAt");if(!ends.isAfter(starts))throw invalid();int seq=Math.toIntExact(number(body,"seq",0,9999));long version=update?number(body,"version",1,Integer.MAX_VALUE-1):0;
  var user=AuthUserContext.get();long contentId;Map<String,Object> old=null;
  if(update){contentId=id(text(body,sections?"sectionId":"imgId",19));old=owned(resource,shop,contentId,true);if(((Number)old.get("version")).longValue()!=version)throw ApiV1Exception.rejected("VERSION_CONFLICT");}
  else{var response=leaf.getSegmentId("mall4cloud-storefront-section");if(response==null||!response.isSuccess()||response.getData()==null)throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");contentId=response.getData();}
  if(sections){
   Set<String> fields=Set.of("sectionId","version","title","subtitle","type","categoryId","spuIds","keyword","limit","seq","client","startsAt","endsAt");body.fieldNames().forEachRemaining(key->{if(!fields.contains(key))throw invalid();});
   String type=text(body,"type",12);int limit=Math.toIntExact(number(body,"limit",1,10));
   if(!Set.of("CATEGORY","SPU_LIST","KEYWORD").contains(type))throw invalid();
   if(type.equals("CATEGORY")){category(id(text(body,"categoryId",19)));if(body.hasNonNull("keyword")||body.hasNonNull("spuIds"))throw invalid();}
   if(type.equals("KEYWORD")){text(body,"keyword",100);if(body.hasNonNull("categoryId")||body.hasNonNull("spuIds"))throw invalid();}
   if(type.equals("SPU_LIST")){var ids=body.path("spuIds");if(!ids.isArray()||ids.isEmpty()||ids.size()>10||body.hasNonNull("categoryId")||body.hasNonNull("keyword"))throw invalid();var seen=new HashSet<Long>();for(var value:ids)if(!value.isTextual()||!seen.add(id(value.textValue())))throw invalid();var response=products.consumerCards(new ConsumerCardQuery("SPU",new ArrayList<>(seen),shop));if(response==null||!response.isSuccess()||response.getData()==null||response.getData().size()!=seen.size())throw ApiV1Exception.rejected("PRODUCT_UNAVAILABLE");}
   if(body.has("subtitle")&&(!body.path("subtitle").isTextual()||body.path("subtitle").textValue().length()>200))throw invalid();
   long count=Objects.requireNonNull(jdbc.queryForObject("SELECT COUNT(*) FROM morrow_storefront_section WHERE shop_id=? AND client=? AND section_id<>?",Long.class,shop,client,contentId));if(count>=10)throw ApiV1Exception.rejected("RESOURCE_CONFLICT");
   if(update)jdbc.update("UPDATE morrow_storefront_section SET body_json=?,client=?,seq=?,starts_at=?,ends_at=?,status='DRAFT',version=version+1,updated_by=? WHERE section_id=? AND version=?",body.toString(),client,seq,LocalDateTime.ofInstant(starts,ZoneOffset.UTC),LocalDateTime.ofInstant(ends,ZoneOffset.UTC),user.getUserId(),contentId,version);
   else jdbc.update("INSERT INTO morrow_storefront_section(section_id,shop_id,client,body_json,seq,starts_at,ends_at,updated_by) VALUES(?,?,?,?,?,?,?,?)",contentId,shop,client,body.toString(),seq,LocalDateTime.ofInstant(starts,ZoneOffset.UTC),LocalDateTime.ofInstant(ends,ZoneOffset.UTC),user.getUserId());
   return section(owned(resource,shop,contentId,false));
  }
  Set<String> fields=Set.of("imgId","version","title","position","linkType","linkValue","fileId","seq","client","startsAt","endsAt");body.fieldNames().forEachRemaining(key->{if(!fields.contains(key))throw invalid();});String position=text(body,"position",16);if(!Set.of("HERO","SIDE_A","SIDE_B","FLOOR").contains(position))throw invalid();String linkType=body.hasNonNull("linkType")?text(body,"linkType",16):null,linkValue=body.hasNonNull("linkValue")?text(body,"linkValue",2048):null;
  if(linkType!=null){if(linkValue==null||!Set.of("SPU","CATEGORY","URL").contains(linkType))throw invalid();if(linkType.equals("URL")){try{var uri=new java.net.URI(linkValue);var hosts=Arrays.stream(allowedLinkHosts.split(",")).map(String::trim).filter(host->!host.isEmpty()).collect(java.util.stream.Collectors.toSet());if(!"https".equals(uri.getScheme())||uri.getHost()==null||uri.getUserInfo()!=null||uri.getPort()!=-1&&uri.getPort()!=443||!hosts.contains(uri.getHost()))throw invalid();}catch(java.net.URISyntaxException e){throw invalid();}}else{long target=id(linkValue);if(linkType.equals("CATEGORY"))category(target);if(linkType.equals("SPU")){var response=products.consumerCards(new ConsumerCardQuery("SPU",List.of(target),shop));if(response==null||!response.isSuccess()||response.getData()==null||response.getData().size()!=1)throw ApiV1Exception.rejected("PRODUCT_UNAVAILABLE");}}}else if(linkValue!=null)throw invalid();
  long bannerCount=Objects.requireNonNull(jdbc.queryForObject("SELECT COUNT(*) FROM index_img WHERE shop_id=? AND img_type=? AND img_id<>?",Long.class,shop,client.equals("WEB")?1:0,contentId));if(bannerCount>=30)throw ApiV1Exception.rejected("RESOURCE_CONFLICT");
  long file=id(text(body,"fileId",19));var claim=reference(shop,user.getUserId(),file,"banner-"+contentId+"-v"+(version+1));
  org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(new org.springframework.transaction.support.TransactionSynchronization(){@Override public void afterCompletion(int status){if(status==STATUS_ROLLED_BACK){String xid=io.seata.core.context.RootContext.unbind();try{releases.enqueueAfterRollback(claim);}finally{if(xid!=null)io.seata.core.context.RootContext.bind(xid);}}}});
  var accepted=files.claim(claim);if(accepted==null||!accepted.isSuccess()||accepted.getData()==null||accepted.getData().size()!=1||accepted.getData().get(0).getUrl()==null)throw ApiV1Exception.rejected("FILE_NOT_READY");String url=accepted.getData().get(0).getUrl();
  if(update)jdbc.update("UPDATE index_img SET title=?,position=?,link_type=?,link_value=?,spu_id=?,img_url=?,img_type=?,seq=?,starts_at=?,ends_at=?,file_id=?,file_owner_user_id=?,file_reference_id=?,status=0,version=version+1 WHERE img_id=? AND version=?",title,position,linkType,linkValue,"SPU".equals(linkType)?id(linkValue):null,url,client.equals("WEB")?1:0,seq,LocalDateTime.ofInstant(starts,ZoneOffset.UTC),LocalDateTime.ofInstant(ends,ZoneOffset.UTC),file,user.getUserId(),claim.getReferenceId(),contentId,version);
  else jdbc.update("INSERT INTO index_img(img_id,shop_id,title,position,link_type,link_value,spu_id,img_url,img_type,seq,starts_at,ends_at,file_id,file_owner_user_id,file_reference_id,status) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,0)",contentId,shop,title,position,linkType,linkValue,"SPU".equals(linkType)?id(linkValue):null,url,client.equals("WEB")?1:0,seq,LocalDateTime.ofInstant(starts,ZoneOffset.UTC),LocalDateTime.ofInstant(ends,ZoneOffset.UTC),file,user.getUserId(),claim.getReferenceId());
  if(old!=null)releaseOld(old);return banner(owned(resource,shop,contentId,false));
 }
 @Transactional(rollbackFor=Exception.class)
 public Map<String,Object> action(String role,String resource,String rawId,long version,String action){long shop=scope(role,action.equals("delete")?4:3),content=id(rawId);var old=owned(resource,shop,content,true);if(((Number)old.get("version")).longValue()!=version)throw ApiV1Exception.rejected("VERSION_CONFLICT");if(!Set.of("publish","disable","delete").contains(action))throw invalid();String table=table(resource),column=column(resource);if(action.equals("delete")){jdbc.update("DELETE FROM "+table+" WHERE "+column+"=? AND shop_id=?",content,shop);if(resource.equals("banners"))releaseOld(old);return Map.of("deleted",true);}if(old.get("ends_at")!=null&&!instant(old.get("ends_at")).isAfter(Instant.now())&&action.equals("publish"))throw ApiV1Exception.rejected("RESOURCE_EXPIRED");Object state=resource.equals("sections")?(action.equals("publish")?"PUBLISHED":"DRAFT"):(action.equals("publish")?1:0);jdbc.update("UPDATE "+table+" SET status=?,version=version+1 WHERE "+column+"=? AND version=?",state,content,version);return resource.equals("sections")?section(owned(resource,shop,content,false)):banner(owned(resource,shop,content,false));}
 private boolean allowedUrl(String value){try{var uri=new java.net.URI(value);return "https".equals(uri.getScheme())&&uri.getHost()!=null&&uri.getUserInfo()==null&&(uri.getPort()==-1||uri.getPort()==443)&&Arrays.stream(allowedLinkHosts.split(",")).map(String::trim).anyMatch(host->host.equalsIgnoreCase(uri.getHost()));}catch(Exception e){return false;}}
 public List<Map<String,Object>> publicBanners(long shop,String client,String position){
  if(shop<0||client==null||!Set.of("WEB","MINI").contains(client)||position!=null&&!Set.of("HERO","SIDE_A","SIDE_B","FLOOR").contains(position))throw invalid();
  if(!open(shop))return List.of();
  // Legacy images without a file reference or schedule remain on the no-client endpoint.
  var rows=jdbc.queryForList("""
    SELECT * FROM index_img
    WHERE shop_id=? AND img_type=? AND status=1 AND (? IS NULL OR position=?)
      AND file_id>0 AND CHAR_LENGTH(TRIM(title)) BETWEEN 1 AND 100
      AND starts_at<=UTC_TIMESTAMP(3) AND ends_at>UTC_TIMESTAMP(3)
    ORDER BY seq DESC,img_id DESC LIMIT 30
    """,shop,client.equals("WEB")?1:0,position,position);
  var items=rows.stream().map(this::banner).toList();
  var targets=items.stream().filter(item->"SPU".equals(item.get("linkType"))).map(item->id(Objects.toString(item.get("linkValue")))).distinct().toList();
  var available=new HashSet<String>();boolean targetUnknown=false;
  try{if(!targets.isEmpty()){var result=products.consumerCards(new ConsumerCardQuery("SPU",targets,shop));if(result==null||!result.isSuccess()||result.getData()==null)throw invalid();for(var card:result.getData())available.add(card.spuId());}}catch(RuntimeException e){targetUnknown=true;}
  var output=new ArrayList<Map<String,Object>>();
  for(var item:items){String type=Objects.toString(item.get("linkType"),""),value=Objects.toString(item.get("linkValue"),"");
   if(type.equals("SPU")&&!targetUnknown&&!available.contains(value))continue;
   if(type.equals("URL")&&!allowedUrl(value))continue;
   if(type.equals("SPU")&&targetUnknown||type.equals("URL")&&client.equals("MINI")){item.put("linkType",null);item.put("linkValue",null);item.put("spuId",null);item.put("linkDisabledReason",type.equals("URL")?"小程序不支持此外链跳转":"商品跳转暂不可用");}
   output.add(item);
  }
  return output;
 }

 public Map<String,Object> home(long shop,String client){if(shop<0||client==null||!Set.of("WEB","MINI").contains(client))throw invalid();if(!open(shop))return Map.of("serverTime",Instant.now().toString(),"configured",false,"banners",List.of(),"sections",List.of());var configured=jdbc.queryForList("SELECT * FROM morrow_storefront_section WHERE shop_id=? AND client=? ORDER BY seq DESC,section_id DESC LIMIT 10",shop,client);var visible=configured.stream().filter(row->"PUBLISHED".equals(row.get("status"))&&!instant(row.get("starts_at")).isAfter(Instant.now())&&instant(row.get("ends_at")).isAfter(Instant.now())).map(this::section).toList();
  var queries=new ArrayList<StorefrontSearchQuery>();var queryPositions=new HashMap<Integer,Integer>();var ordered=new ArrayList<List<Long>>();
  for(int i=0;i<visible.size();i++){var section=visible.get(i);if("SPU_LIST".equals(section.get("type"))){ordered.add(((List<?>)section.get("spuIds")).stream().map(value->id(value.toString())).toList());}else{queryPositions.put(i,queries.size());queries.add(new StorefrontSearchQuery(shop,section.get("categoryId")==null?null:id(section.get("categoryId").toString()),Objects.toString(section.get("keyword"),null),((Number)section.get("limit")).intValue()));ordered.add(List.of());}}
  boolean unavailable=false;
  try{if(!queries.isEmpty()){var found=search.storefrontBatch(queries);if(found==null||!found.isSuccess()||found.getData()==null||found.getData().size()!=queries.size())throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");for(var entry:queryPositions.entrySet())ordered.set(entry.getKey(),found.getData().get(entry.getValue()).stream().map(value->value.getSpuId()).toList());}}
  catch(RuntimeException e){unavailable=true;}
  var ids=ordered.stream().flatMap(Collection::stream).distinct().limit(100).toList();Map<String,com.mall4j.cloud.api.product.vo.ConsumerProductCardVO> cards=new HashMap<>();boolean cardUnavailable=false;
  try{if(!ids.isEmpty()){var found=products.consumerCards(new ConsumerCardQuery("SPU",ids,shop,com.mall4j.cloud.common.security.BusinessAccess.optionalConsumer()));if(found==null||!found.isSuccess()||found.getData()==null)throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");for(var value:found.getData())cards.put(value.spuId(),value);}}catch(RuntimeException e){cardUnavailable=true;}
  var result=new ArrayList<Map<String,Object>>();for(int i=0;i<visible.size();i++){var section=new LinkedHashMap<>(visible.get(i));boolean failed=cardUnavailable||unavailable&&queryPositions.containsKey(i);var list=ordered.get(i).stream().map(value->cards.get(value.toString())).filter(Objects::nonNull).limit(((Number)section.get("limit")).intValue()).toList();section.put("products",list);section.put("state",failed?"UNAVAILABLE":list.isEmpty()?"EMPTY":"AVAILABLE");result.add(section);}
  return Map.of("serverTime",Instant.now().toString(),"configured",!visible.isEmpty(),"banners",publicBanners(shop,client,null),"sections",result);
 }
}
