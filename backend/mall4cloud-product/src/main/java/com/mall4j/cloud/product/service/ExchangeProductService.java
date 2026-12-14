package com.mall4j.cloud.product.service;

import com.fasterxml.jackson.databind.*;
import com.mall4j.cloud.api.product.dto.*;
import com.mall4j.cloud.api.product.vo.ExchangeProductView;
import com.mall4j.cloud.api.leaf.feign.SegmentFeignClient;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.security.BusinessAccess;
import io.seata.spring.annotation.GlobalLock;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;
import static com.mall4j.cloud.common.util.BusinessInput.*;

@Service public class ExchangeProductService {
 private final JdbcTemplate jdbc;private final ObjectMapper json;private final ProductAvailabilityService availability;private final BusinessAccess access;private final SegmentFeignClient leaf;
 public ExchangeProductService(JdbcTemplate jdbc,ObjectMapper json,ProductAvailabilityService availability,BusinessAccess access,SegmentFeignClient leaf){this.jdbc=jdbc;this.json=json;this.availability=availability;this.access=access;this.leaf=leaf;}
 public Map<String,Object> page(boolean platform,int page,int size,String keyword,Integer status){
  com.mall4j.cloud.common.util.BusinessInput.page(page,size);if(platform)access.require(2,"/p/exchanges/page",1);if(keyword!=null && keyword.length()>100 || status!=null && status!=0 && status!=1)throw ApiV1Exception.rejected("VALIDATION_FAILED");
  List<Object> args=new ArrayList<>();String filter=" WHERE e.deleted=0";if(!platform){filter+=" AND e.status=1 AND s.status=1 AND p.status=1 AND p.review_status='APPROVED'";}else if(status!=null){filter+=" AND e.status=?";args.add(status);}if(keyword!=null && !keyword.isBlank()){filter+=" AND p.name LIKE ?";args.add("%"+keyword+"%");}
  var rows=jdbc.queryForList(select()+filter+" ORDER BY e.exchange_product_id DESC",args.toArray());
  // Availability is authoritative and applied before pagination, including category and shop state.
  if(!platform){Map<Long,Boolean> saleable=new HashMap<>();rows=rows.stream().filter(row->saleable.computeIfAbsent(n(row,"spu_id"),spu->Boolean.TRUE.equals(availability.getSpuSaleability(spu).getAvailable()))).toList();}
  long total=rows.size();int from=Math.min((page-1)*size,rows.size()),to=Math.min(from+size,rows.size());var list=rows.subList(from,to).stream().map(this::view).toList();return Map.of("list",list,"total",total,"pageNum",page,"pageSize",size,"pages",(total+size-1)/size);
 }
 public ExchangeProductView detail(long id,boolean platform){if(platform)access.require(2,"/p/exchanges",1);var row=load(id,false);if(!platform && (n(row,"status")!=1 || n(row,"sku_status")!=1 || !Boolean.TRUE.equals(availability.getSpuSaleability(n(row,"spu_id")).getAvailable())))throw ApiV1Exception.rejected("PRODUCT_UNAVAILABLE");return view(row);}
 @Transactional(rollbackFor=Exception.class) @GlobalLock(lockRetryTimes=0)
 public ExchangeProductView save(JsonNode body,boolean update){
  var actor=access.require(2,"/p/exchanges",update?3:2);fields(body,Set.of("exchangeProductId","version","skuId","pointsRequired","exchangeStock","perUserLimit","status"),"skuId","pointsRequired","exchangeStock","perUserLimit","status");
  long sku=id(body,"skuId"),points=number(body,"pointsRequired",1,Integer.MAX_VALUE);int capacity=(int)number(body,"exchangeStock",0,Integer.MAX_VALUE),limit=(int)number(body,"perUserLimit",1,999),status=(int)number(body,"status",0,1);long product;
  var skus=jdbc.queryForList("SELECT s.spu_id,s.status FROM sku s JOIN spu p ON p.spu_id=s.spu_id WHERE s.sku_id=? AND s.status<>-1 AND p.status<>-1",sku);if(skus.isEmpty())throw ApiV1Exception.rejected("NOT_FOUND");if(status==1 && (!Boolean.TRUE.equals(availability.getSpuSaleability(n(skus.get(0),"spu_id")).getAvailable()) || n(skus.get(0),"status")!=1))throw ApiV1Exception.rejected("PRODUCT_UNAVAILABLE");
  if(update){product=id(body,"exchangeProductId");int expected=version(body);var row=load(product,true);if(n(row,"sku_id")!=sku)throw field("skuId","兑换配置不能更换关联SKU");if(capacity<n(row,"reserved_stock")+n(row,"sold_stock"))throw ApiV1Exception.rejected("RESOURCE_IN_USE");long max=jdbc.queryForObject("SELECT COALESCE(MAX(reserved_quantity+purchased_quantity),0) FROM morrow_exchange_user_quota WHERE exchange_product_id=?",Long.class,product);if(limit<max)throw ApiV1Exception.rejected("RESOURCE_IN_USE");
   if(jdbc.update("UPDATE morrow_exchange_product SET points_required=?,exchange_stock=?,per_user_limit=?,status=?,version=version+1 WHERE exchange_product_id=? AND version=? AND version<2147483647",points,capacity,limit,status,product,expected)!=1)throw ApiV1Exception.rejected("VERSION_CONFLICT");
  }else{if(body.has("exchangeProductId") || body.has("version"))throw ApiV1Exception.rejected("VALIDATION_FAILED");
   var deleted=jdbc.queryForList("SELECT exchange_product_id,version FROM morrow_exchange_product WHERE sku_id=? AND deleted=1 FOR UPDATE",sku);
   if(!deleted.isEmpty()){product=n(deleted.get(0),"exchange_product_id");if(jdbc.update("UPDATE morrow_exchange_product SET deleted=0,points_required=?,exchange_stock=?,per_user_limit=?,status=?,version=version+1 WHERE exchange_product_id=? AND deleted=1 AND reserved_stock=0 AND sold_stock=0 AND version<2147483647",points,capacity,limit,status,product)!=1)throw ApiV1Exception.rejected("RESOURCE_IN_USE");}
   else{var id=leaf.getSegmentId("mall4cloud-exchange-product");if(id==null || !id.isSuccess() || id.getData()==null)throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");product=id.getData();try{jdbc.update("INSERT INTO morrow_exchange_product(exchange_product_id,sku_id,points_required,exchange_stock,per_user_limit,status) VALUES(?,?,?,?,?,?)",product,sku,points,capacity,limit,status);}catch(DuplicateKeyException conflict){throw ApiV1Exception.rejected("RESOURCE_CONFLICT");}}
  }
  audit(product,actor.getUserId(),update?"UPDATE":"CREATE",body);return view(load(product,false));
 }
 @Transactional(rollbackFor=Exception.class) @GlobalLock(lockRetryTimes=0)
 public void delete(long product,int version){var actor=access.require(2,"/p/exchanges",4);load(product,true);if(jdbc.queryForObject("SELECT COUNT(*) FROM morrow_exchange_reservation WHERE exchange_product_id=?",Long.class,product)>0)throw ApiV1Exception.rejected("RESOURCE_IN_USE");if(jdbc.update("UPDATE morrow_exchange_product SET deleted=1,status=0,version=version+1 WHERE exchange_product_id=? AND version=? AND deleted=0 AND version<2147483647",product,version)!=1)throw ApiV1Exception.rejected("VERSION_CONFLICT");audit(product,actor.getUserId(),"DELETE",Map.of("version",version));}
 @Transactional(rollbackFor=Exception.class) @GlobalLock(lockRetryTimes=0)
 public Map<String,Object> reserve(ExchangeReserveRequest request){
  if(request==null || request.userId()<=0 || request.exchangeProductId()<=0 || request.orderItemId()<=0 || !group(request.paymentGroupId()) || request.quantity()<1 || request.quantity()>999 || request.version()<1 || request.pointsUsed()<1 || request.pointsUsed()>Integer.MAX_VALUE)throw ApiV1Exception.rejected("VALIDATION_FAILED");
  var offer=load(request.exchangeProductId(),true);var old=jdbc.queryForList("SELECT * FROM morrow_exchange_reservation WHERE order_item_id=? FOR UPDATE",request.orderItemId());
  if(!old.isEmpty()){var row=old.get(0);if(n(row,"user_id")!=request.userId() || n(row,"exchange_product_id")!=request.exchangeProductId() || !Objects.equals(row.get("payment_group_id"),request.paymentGroupId()) || n(row,"quantity")!=request.quantity() || Math.multiplyExact(n(row,"points_required"),request.quantity())!=request.pointsUsed())throw ApiV1Exception.rejected("IDEMPOTENCY_CONFLICT");if("RELEASED".equals(row.get("status")))throw ApiV1Exception.rejected("ORDER_STATE_CONFLICT");return Map.of("status",row.get("status"));}
  if(n(offer,"status")!=1 || n(offer,"sku_status")!=1 || !Boolean.TRUE.equals(availability.getSpuSaleability(n(offer,"spu_id")).getAvailable()))throw ApiV1Exception.rejected("PRODUCT_UNAVAILABLE");if(n(offer,"version")!=request.version() || Math.multiplyExact(n(offer,"points_required"),request.quantity())!=request.pointsUsed())throw ApiV1Exception.rejected("PRICE_CHANGED");
  jdbc.update("INSERT IGNORE INTO morrow_exchange_user_quota(exchange_product_id,user_id) VALUES(?,?)",request.exchangeProductId(),request.userId());jdbc.queryForMap("SELECT reserved_quantity,purchased_quantity FROM morrow_exchange_user_quota WHERE exchange_product_id=? AND user_id=? FOR UPDATE",request.exchangeProductId(),request.userId());
  if(jdbc.update("UPDATE morrow_exchange_product SET reserved_stock=reserved_stock+? WHERE exchange_product_id=? AND exchange_stock>=reserved_stock+sold_stock+?",request.quantity(),request.exchangeProductId(),request.quantity())!=1)throw ApiV1Exception.rejected("OUT_OF_STOCK");
  if(jdbc.update("UPDATE morrow_exchange_user_quota SET reserved_quantity=reserved_quantity+? WHERE exchange_product_id=? AND user_id=? AND reserved_quantity+purchased_quantity+?<=?",request.quantity(),request.exchangeProductId(),request.userId(),request.quantity(),n(offer,"per_user_limit"))!=1)throw ApiV1Exception.rejected("PURCHASE_LIMIT");
  jdbc.update("INSERT INTO morrow_exchange_reservation(order_item_id,user_id,exchange_product_id,payment_group_id,quantity,points_required,status) VALUES(?,?,?,?,?,?,'RESERVED')",request.orderItemId(),request.userId(),request.exchangeProductId(),request.paymentGroupId(),request.quantity(),n(offer,"points_required"));event(request.orderItemId(),request.userId(),request.exchangeProductId(),request.quantity(),"RESERVE");return Map.of("status","RESERVED");
 }
 @Transactional(rollbackFor=Exception.class) @GlobalLock(lockRetryTimes=0)
 public Map<String,Object> settle(ExchangeSettlementRequest request,boolean consume){
  if(request==null || request.userId()<=0 || request.orderItemId()<=0 || !group(request.paymentGroupId()))throw ApiV1Exception.rejected("VALIDATION_FAILED");
  var found=jdbc.queryForList("SELECT exchange_product_id FROM morrow_exchange_reservation WHERE order_item_id=? AND user_id=? AND payment_group_id=?",Long.class,request.orderItemId(),request.userId(),request.paymentGroupId());if(found.isEmpty())throw ApiV1Exception.rejected("NOT_FOUND");long product=found.get(0);load(product,true);
  var row=jdbc.queryForMap("SELECT * FROM morrow_exchange_reservation WHERE order_item_id=? AND user_id=? AND payment_group_id=? FOR UPDATE",request.orderItemId(),request.userId(),request.paymentGroupId());String target=consume?"CONSUMED":"RELEASED";if(target.equals(row.get("status")))return Map.of("status",target);if(!"RESERVED".equals(row.get("status")))throw ApiV1Exception.rejected("ORDER_STATE_CONFLICT");int quantity=Math.toIntExact(n(row,"quantity"));
  if(jdbc.update("UPDATE morrow_exchange_product SET reserved_stock=reserved_stock-?,sold_stock=sold_stock+? WHERE exchange_product_id=? AND reserved_stock>=?",quantity,consume?quantity:0,product,quantity)!=1)throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
  if(jdbc.update("UPDATE morrow_exchange_user_quota SET reserved_quantity=reserved_quantity-?,purchased_quantity=purchased_quantity+? WHERE exchange_product_id=? AND user_id=? AND reserved_quantity>=?",quantity,consume?quantity:0,product,request.userId(),quantity)!=1)throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
  jdbc.update("UPDATE morrow_exchange_reservation SET status=? WHERE order_item_id=? AND status='RESERVED'",target,request.orderItemId());event(request.orderItemId(),request.userId(),product,quantity,consume?"CONSUME":"RELEASE");return Map.of("status",target);
 }
 private String select(){return "SELECT e.*,s.spu_id,s.sku_name,s.status AS sku_status,p.shop_id,p.name,COALESCE(NULLIF(s.img_url,''),p.main_img_url) AS image_url,COALESCE(k.stock,0) AS native_stock FROM morrow_exchange_product e JOIN sku s ON s.sku_id=e.sku_id JOIN spu p ON p.spu_id=s.spu_id LEFT JOIN sku_stock k ON k.sku_id=s.sku_id";}
 private Map<String,Object> load(long product,boolean lock){if(lock)jdbc.queryForList("SELECT exchange_product_id FROM morrow_exchange_product WHERE exchange_product_id=? AND deleted=0 FOR UPDATE",product);var rows=jdbc.queryForList(select()+" WHERE e.exchange_product_id=? AND e.deleted=0",product);if(rows.isEmpty())throw ApiV1Exception.rejected("NOT_FOUND");return rows.get(0);}
 private ExchangeProductView view(Map<String,Object> row){long available=Math.min(Math.max(0,n(row,"native_stock")),n(row,"exchange_stock")-n(row,"reserved_stock")-n(row,"sold_stock"));return new ExchangeProductView(row.get("exchange_product_id").toString(),row.get("spu_id").toString(),row.get("sku_id").toString(),row.get("shop_id").toString(),row.get("name").toString(),row.get("sku_name").toString(),Objects.toString(row.get("image_url"),""),n(row,"points_required"),Math.toIntExact(Math.max(0,available)),Math.toIntExact(n(row,"per_user_limit")),Math.toIntExact(n(row,"status")),Math.toIntExact(n(row,"version")),Math.toIntExact(n(row,"exchange_stock")),Math.toIntExact(n(row,"reserved_stock")),Math.toIntExact(n(row,"sold_stock")));}
 private void audit(long product,long actor,String action,Object body){try{jdbc.update("INSERT INTO morrow_exchange_audit(exchange_product_id,actor_id,action,details_json) VALUES(?,?,?,CAST(? AS JSON))",product,actor,action,json.writeValueAsString(body));}catch(java.io.IOException ex){throw new IllegalStateException("Cannot audit exchange config",ex);}}
 private void event(long item,long user,long product,int quantity,String type){jdbc.update("INSERT INTO morrow_exchange_reservation_event(event_key,order_item_id,user_id,exchange_product_id,quantity,type) VALUES(?,?,?,?,?,?)",type+"-"+item,item,user,product,quantity,type);}
 private long n(Map<String,Object> row,String name){return ((Number)row.get(name)).longValue();}
 private boolean group(String group){return group!=null && group.matches("[A-Za-z0-9_-]{1,100}");}
}
