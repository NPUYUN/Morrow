package com.mall4j.cloud.order.service;

import com.fasterxml.jackson.databind.*;
import com.mall4j.cloud.api.product.dto.*;
import com.mall4j.cloud.api.product.feign.*;
import com.mall4j.cloud.api.product.vo.ExchangeProductView;
import com.mall4j.cloud.api.user.dto.*;
import com.mall4j.cloud.api.user.feign.*;
import com.mall4j.cloud.api.multishop.feign.ShopDetailFeignClient;
import com.mall4j.cloud.api.order.vo.CheckoutPaymentGroupVO;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.BusinessAccess;
import com.mall4j.cloud.common.order.vo.*;
import com.mall4j.cloud.order.dto.app.AftersaleApplyRequest;
import com.mall4j.cloud.order.mapper.CheckoutMapper;
import com.mall4j.cloud.order.model.*;
import io.seata.spring.annotation.GlobalTransactional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.Instant;
import java.util.*;
import static com.mall4j.cloud.common.util.BusinessInput.*;

@Service public class ExchangeOrderService {
 private final JdbcTemplate jdbc;private final ObjectMapper json;private final ExchangeFeignClient exchange;private final PointsFeignClient points;private final UserAddrFeignClient addresses;private final ShopDetailFeignClient shops;private final SkuStockLockFeignClient stock;private final OrderService orders;private final CheckoutMapper checkout;private final MarketingRefundOutboxService rights;private final ConsumerAftersaleService aftersales;private final MerchantAftersaleService approval;
 public ExchangeOrderService(JdbcTemplate jdbc,ObjectMapper json,ExchangeFeignClient exchange,PointsFeignClient points,UserAddrFeignClient addresses,ShopDetailFeignClient shops,SkuStockLockFeignClient stock,OrderService orders,CheckoutMapper checkout,MarketingRefundOutboxService rights,ConsumerAftersaleService aftersales,MerchantAftersaleService approval){this.jdbc=jdbc;this.json=json;this.exchange=exchange;this.points=points;this.addresses=addresses;this.shops=shops;this.stock=stock;this.orders=orders;this.checkout=checkout;this.rights=rights;this.aftersales=aftersales;this.approval=approval;}
 @GlobalTransactional(name="point-exchange-create",rollbackFor=Exception.class) @Transactional(rollbackFor=Exception.class)
 public Map<String,Object> create(JsonNode body,String key){
  long user=BusinessAccess.consumer();key(key);fields(body,Set.of("exchangeProductId","quantity","addressId"),"exchangeProductId","quantity","addressId");long product=id(body,"exchangeProductId"),address=id(body,"addressId");int quantity=(int)number(body,"quantity",1,999);guard(user);String digest=hash(canonical(body));var replay=replay(user,key,"CREATE",digest);if(replay!=null)return replay;
  var result=exchange.product(product);ensure(result);ExchangeProductView offer=result.getData();if(offer==null || offer.status()!=1 || !offer.exchangeProductId().equals(Long.toString(product)))throw ApiV1Exception.rejected("PRODUCT_UNAVAILABLE");if(offer.availableStock()<quantity)throw ApiV1Exception.rejected("OUT_OF_STOCK");if(quantity>offer.perUserLimit())throw ApiV1Exception.rejected("PURCHASE_LIMIT");long used=Math.multiplyExact(offer.pointsRequired(),quantity);if(used<1 || used>Integer.MAX_VALUE)throw field("quantity","本笔兑换积分超过允许范围");
  var addr=addresses.getUserAddrByAddrId(address);ensure(addr);if(addr.getData()==null)throw ApiV1Exception.rejected("ADDRESS_REQUIRED");var name=shops.getShopNameByShopId(Long.valueOf(offer.shopId()));ensure(name);if(name.getData()==null)throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
  ShopCartItemVO item=new ShopCartItemVO();item.setUserId(user);item.setShopId(Long.valueOf(offer.shopId()));item.setSpuId(Long.valueOf(offer.spuId()));item.setSkuId(Long.valueOf(offer.skuId()));item.setCount(quantity);item.setSpuName(offer.name());item.setSkuName(offer.skuName());item.setImgUrl(offer.imgUrl());item.setSkuPriceFee(0L);item.setPriceFee(0L);item.setTotalAmount(0L);item.setIsChecked(1);
  ShopCartOrderVO shop=new ShopCartOrderVO();shop.setShopId(Long.valueOf(offer.shopId()));shop.setShopName(name.getData());shop.setTotal(0L);shop.setTotalCount(quantity);shop.setShopCartItemVO(List.of(item));
  ShopCartOrderMergerVO merger=new ShopCartOrderMergerVO();merger.setDvyType(1);merger.setTotal(0L);merger.setTotalCount(quantity);merger.setUserAddr(addr.getData());merger.setShopCartOrders(List.of(shop));
  var created=orders.submit(user,merger,CartCleanupPolicy.NONE);if(created==null || created.size()!=1)throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");long order=created.get(0);
  var items=jdbc.queryForList("SELECT order_item_id FROM order_item WHERE order_id=? AND user_id=? AND sku_id=? AND `count`=? FOR UPDATE",Long.class,order,user,Long.valueOf(offer.skuId()),quantity);if(items.size()!=1)throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");long orderItem=items.get(0);
  String group="exchange-"+hash(user+"|"+key).substring(0,27),quote="exchange-"+order;
  CheckoutTrade trade=new CheckoutTrade();trade.setUserId(user);trade.setStatus("PENDING");trade.setExpiresAtEpochMs(Instant.now().plusSeconds(1800).toEpochMilli());checkout.insertTrade(trade);
  CheckoutPaymentGroupVO payment=new CheckoutPaymentGroupVO();payment.setUserId(user);payment.setPaymentGroupId(group);payment.setTradeId(trade.getTradeId());payment.setPayableFee(0L);payment.setStatus("OPEN");payment.setExpiresAtEpochMs(trade.getExpiresAtEpochMs());payment.setOrderIds(List.of(order));checkout.insertPaymentGroup(payment);checkout.insertPaymentGroupOrders(group,List.of(new CheckoutPaymentGroupOrder(order,0L)));
  jdbc.update("UPDATE `order` SET order_type='POINT_EXCHANGE' WHERE order_id=? AND user_id=? AND status=1 AND is_payed=0",order,user);
  jdbc.update("INSERT INTO morrow_exchange_order(exchange_order_id,order_id,user_id,order_item_id,exchange_product_id,payment_group_id,quantity,points_required,points_used,product_snapshot_json) VALUES(?,?,?,?,?,?,?,?,?,CAST(? AS JSON))",order,order,user,orderItem,product,group,quantity,offer.pointsRequired(),used,encode(offer));
  snapshot(user,order,orderItem,Long.valueOf(offer.shopId()),quantity,quote);
  String reservationDigest=hash(user+"|"+group+"|"+orderItem+"|"+used);
  var held=points.reserveExchange(new PointsReservationRequest(user,"exchange-reserve-"+order,group,used,0L,reservationDigest,List.of(new PointsReservationLineDTO(Long.toString(orderItem),used))));requireState(held,"RESERVED");
  var offerHeld=exchange.reserve(new ExchangeReserveRequest(user,product,orderItem,group,quantity,offer.version(),used));requireState(offerHeld,"RESERVED");
  var stockConsumed=stock.consume(List.of(order));ensure(stockConsumed);if(stockConsumed.getData()==null || stockConsumed.getData().getOrders()==null || stockConsumed.getData().getOrders().size()!=1 || !Long.toString(order).equals(stockConsumed.getData().getOrders().get(0).getOrderId()) || !Set.of("CONSUMED","ALREADY_CONSUMED").contains(stockConsumed.getData().getOrders().get(0).getStatus()))throw ApiV1Exception.rejected("STOCK_STATE_CONFLICT");
  requireState(exchange.consume(new ExchangeSettlementRequest(user,orderItem,group)),"CONSUMED");requireState(points.confirmPaid(new PointsSettlementRequest(user,group,"exchange-confirm-"+order)),"CONSUMED");
  if(checkout.transitionPaymentGroup(group,user,"OPEN","PAID","zero"+hash(group).substring(0,32))!=1)throw ApiV1Exception.rejected("ORDER_STATE_CONFLICT");orders.completeZeroAmountOrders(List.of(order));checkout.setTradeActiveGroup(trade.getTradeId(),group,"SUCCEEDED");rights.beginPaid(user,group,0);rights.completePaid(user,group);
  var response=view(load(order,user));remember(user,key,"CREATE",digest,order,response);return response;
 }
 public Map<String,Object> page(int page,int size){long user=BusinessAccess.consumer();com.mall4j.cloud.common.util.BusinessInput.page(page,size);long total=jdbc.queryForObject("SELECT COUNT(*) FROM morrow_exchange_order WHERE user_id=?",Long.class,user);var rows=jdbc.queryForList(select()+" WHERE x.user_id=? ORDER BY x.exchange_order_id DESC LIMIT ? OFFSET ?",user,size,(page-1)*size);return Map.of("list",rows.stream().map(this::view).toList(),"total",total,"pageNum",page,"pageSize",size,"pages",(total+size-1)/size);}
 public Map<String,Object> detail(long order){return view(load(order,BusinessAccess.consumer()));}
 @GlobalTransactional(name="point-exchange-cancel",rollbackFor=Exception.class) @Transactional(rollbackFor=Exception.class)
 public Map<String,Object> cancel(long exchangeOrder,JsonNode body,String key){
  var identity=BusinessAccess.identity(0);long user=identity.getUserId();key(key);fields(body,Set.of("version","reason"),"version","reason");int version=version(body);String reason=text(body,"reason",1,500);guard(user);String digest=hash(exchangeOrder+"|"+canonical(body));var replay=replay(user,key,"CANCEL",digest);if(replay!=null)return replay;
  var row=load(exchangeOrder,user);long order=n(row,"order_id");jdbc.update("INSERT IGNORE INTO order_aftersale_fulfillment_guard(order_id) VALUES(?)",order);jdbc.queryForList("SELECT order_id FROM order_aftersale_fulfillment_guard WHERE order_id=? FOR UPDATE",order);var owned=orders.getOrderByOrderIdAndUserId(order,user);if(owned.getVersion()!=version)throw ApiV1Exception.rejected("VERSION_CONFLICT");if(!Integer.valueOf(2).equals(owned.getStatus()) || !Integer.valueOf(1).equals(owned.getIsPayed()))throw ApiV1Exception.rejected("ORDER_STATE_CONFLICT");
  var input=new AftersaleApplyRequest();input.setOrderId(Long.toString(order));input.setVersion(version);input.setType("REFUND_ONLY");input.setReasonCode("OTHER");input.setDescription(reason);input.setEvidenceFileIds(List.of());input.setRefundFreightFee(0L);var line=new AftersaleApplyRequest.Line();line.setOrderItemId(row.get("order_item_id").toString());line.setQuantity(Math.toIntExact(n(row,"quantity")));line.setRefundGoodsFee(0L);input.setItems(List.of(line));
  var after=aftersales.apply(identity,input,"exchange-cancel-"+hash(user+"|"+key));approval.approveExchangeCancellation(Long.parseLong(after.getAftersaleId()),user);var response=view(load(exchangeOrder,user));remember(user,key,"CANCEL",digest,exchangeOrder,response);return response;
 }
 private void snapshot(long user,long order,long item,long shop,int quantity,String quote){
  var snapshot=new OrderSettlementSnapshot();snapshot.setOrderId(order);snapshot.setUserId(user);snapshot.setShopId(shop);snapshot.setQuoteId(quote);snapshot.setGoodsFee(0L);snapshot.setDiscountFee(0L);snapshot.setPointsFee(0L);snapshot.setFreightFee(0L);snapshot.setPayableFee(0L);snapshot.setSource("POINT_EXCHANGE_SNAPSHOT");snapshot.setFreightBasisJson("{\"purpose\":\"POINT_EXCHANGE\",\"freightFee\":0}");if(checkout.insertOrderSettlementSnapshot(snapshot)!=1)throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
  var allocation=new OrderItemSettlementSnapshot();allocation.setOrderId(order);allocation.setOrderItemId(item);allocation.setUserId(user);allocation.setShopId(shop);allocation.setQuantity(quantity);allocation.setGrossGoodsFee(0L);allocation.setPaidGoodsFee(0L);allocation.setQuoteId(quote);allocation.setSource("POINT_EXCHANGE_SNAPSHOT");if(checkout.insertOrderItemSettlementSnapshots(List.of(allocation))!=1)throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
  jdbc.update("INSERT INTO order_item_marketing_allocation(order_item_id,order_id,user_id,shop_id,quote_id,goods_fee,shop_coupon_fee,platform_coupon_fee,points_fee,paid_goods_fee) VALUES(?,?,?,?,?,0,0,0,0,0)",item,order,user,shop,quote);
 }
 private String select(){return "SELECT x.*,o.status AS native_status,o.version AS native_version,DATE_FORMAT(x.created_at,'%Y-%m-%dT%H:%i:%s.%fZ') AS created_time FROM morrow_exchange_order x JOIN `order` o ON o.order_id=x.order_id";}
 private Map<String,Object> load(long order,long user){var rows=jdbc.queryForList(select()+" WHERE x.exchange_order_id=? AND x.user_id=?",order,user);if(rows.isEmpty())throw ApiV1Exception.rejected("NOT_FOUND");return rows.get(0);}
 private Map<String,Object> view(Map<String,Object> row){int status=Math.toIntExact(n(row,"native_status"));String state=switch(status){case 2->"WAIT_SHIPMENT";case 3->"SHIPPED";case 5->"COMPLETED";case 6->"CANCELLED";default->"PROCESSING";};if(status==2 || status==6){long pending=jdbc.queryForObject("SELECT COUNT(*) FROM order_aftersale WHERE order_id=? AND status IN ('PENDING_REVIEW','REFUNDING')",Long.class,row.get("order_id"));long rightsPending=jdbc.queryForObject("SELECT COUNT(*) FROM order_marketing_refund_outbox WHERE payment_group_id=? AND status<>'SENT'",Long.class,row.get("payment_group_id"));if(pending>0 || rightsPending>0)state="CANCELLING";}
  Map<String,Object> out=new LinkedHashMap<>();out.put("exchangeOrderId",row.get("exchange_order_id").toString());out.put("orderId",row.get("order_id").toString());out.put("pointsUsed",row.get("points_used"));out.put("freightFee",0L);out.put("freightPaymentGroupId",null);out.put("status",state);out.put("createdAt",row.get("created_time"));out.put("version",row.get("native_version"));out.put("orderType","POINT_EXCHANGE");return out;
 }
 private void guard(long user){jdbc.update("INSERT IGNORE INTO morrow_exchange_user_guard(user_id) VALUES(?)",user);jdbc.queryForMap("SELECT user_id FROM morrow_exchange_user_guard WHERE user_id=? FOR UPDATE",user);}
 private Map<String,Object> replay(long user,String key,String action,String digest){var rows=jdbc.queryForList("SELECT action,request_digest,CAST(response_json AS CHAR) AS response FROM morrow_exchange_order_operation WHERE user_id=? AND business_key=?",user,key);if(rows.isEmpty())return null;var old=rows.get(0);if(!action.equals(old.get("action")) || !digest.equals(old.get("request_digest")))throw ApiV1Exception.rejected("IDEMPOTENCY_CONFLICT");try{return json.readValue(old.get("response").toString(),Map.class);}catch(Exception ex){throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");}}
 private void remember(long user,String key,String action,String digest,long order,Object result){jdbc.update("INSERT INTO morrow_exchange_order_operation(user_id,business_key,action,request_digest,exchange_order_id,response_json) VALUES(?,?,?,?,?,CAST(? AS JSON))",user,key,action,digest,order,encode(result));}
 private void ensure(ServerResponseEntity<?> response){if(response==null || !response.isSuccess())throw ApiV1Exception.rejected(response!=null && Set.of("POINTS_INSUFFICIENT","PRODUCT_UNAVAILABLE","OUT_OF_STOCK","PURCHASE_LIMIT","PRICE_CHANGED","IDEMPOTENCY_CONFLICT","NOT_FOUND").contains(response.getCode())?response.getCode():"SERVICE_UNAVAILABLE");}
 private void requireState(ServerResponseEntity<Map<String,Object>> response,String state){ensure(response);if(response.getData()==null || !state.equals(response.getData().get("status")))throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");}
 private long n(Map<String,Object> row,String name){return ((Number)row.get(name)).longValue();}
 private String canonical(JsonNode value){try{return json.writer().with(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS).writeValueAsString(json.convertValue(value,Object.class));}catch(Exception ex){throw new IllegalStateException(ex);}}
 private String encode(Object value){try{return json.writeValueAsString(value);}catch(Exception ex){throw new IllegalStateException(ex);}}
 private String hash(String value){try{return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8)));}catch(Exception ex){throw new IllegalStateException(ex);}}
}
