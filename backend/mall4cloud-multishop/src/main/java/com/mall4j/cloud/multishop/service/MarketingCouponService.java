package com.mall4j.cloud.multishop.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.api.auth.constant.SysTypeEnum;
import com.mall4j.cloud.api.leaf.feign.SegmentFeignClient;
import com.mall4j.cloud.api.multishop.dto.MarketingCouponLine;
import com.mall4j.cloud.api.multishop.dto.MarketingCouponQuoteRequest;
import com.mall4j.cloud.api.multishop.dto.MarketingCouponReservationRequest;
import com.mall4j.cloud.api.multishop.dto.MarketingCouponRefundRequest;
import com.mall4j.cloud.api.multishop.dto.MarketingCouponRefundCoverageDTO;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.AuthUserContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.mall4j.cloud.api.product.feign.ProductFeignClient;
import org.springframework.beans.factory.annotation.Autowired;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.*;
import java.util.regex.Pattern;

/** Coupon definitions and immutable consumer instances. Every write is serialized on its source row. */
@Service
public class MarketingCouponService {
    @Autowired private ProductFeignClient productFeignClient;

    @Transactional(readOnly=true)
    public Map<String,Object> availableForProduct(Long spuId, Integer pageNum, Integer pageSize, Long userId) {
        int p=pageNum==null?1:pageNum, size=pageSize==null?20:pageSize;
        pageBounds(p,size);
        if(spuId==null || spuId<=0)throw ApiV1Exception.rejected("VALIDATION_FAILED");
        var availability=productFeignClient.getSpuSaleability(spuId);
        if(availability==null || !availability.isSuccess() || availability.getData()==null)throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        var product=availability.getData();
        if(!Objects.equals(product.getSpuId(),spuId) || product.getShopId()==null || !"ON_SALE".equals(product.getSaleStatus()))throw ApiV1Exception.rejected("NOT_FOUND");
        String where=" FROM morrow_marketing_coupon WHERE status IN ('ACTIVE','SCHEDULED') AND starts_at<=UTC_TIMESTAMP(3) AND expires_at>UTC_TIMESTAMP(3) AND (owner_scope='PLATFORM' OR (owner_scope='SHOP' AND shop_id=?)) AND (JSON_LENGTH(eligible_spu_ids_json)=0 OR JSON_CONTAINS(eligible_spu_ids_json,JSON_QUOTE(?)))";
        long total=Objects.requireNonNull(jdbc.queryForObject("SELECT COUNT(*)"+where,Long.class,product.getShopId(),String.valueOf(spuId)));
        var rows=jdbc.queryForList("SELECT *"+where+" ORDER BY starts_at,coupon_id LIMIT ? OFFSET ?",product.getShopId(),String.valueOf(spuId),size,(p-1)*size);
        List<Map<String,Object>> result=new ArrayList<>();
        for(var row:rows) {
            var projection=couponProjection(row);
            projection.remove("claimedCount");
            if(userId!=null) {
                long claimed=Objects.requireNonNull(jdbc.queryForObject("SELECT COUNT(*) FROM morrow_marketing_coupon_instance WHERE coupon_id=? AND user_id=?",Long.class,number(row.get("coupon_id")),userId));
                boolean underLimit=claimed<number(row.get("per_user_limit"));
                boolean available=number(row.get("claimed_quantity"))<number(row.get("total_quantity"));
                projection.put("claimedCount",claimed);projection.put("canClaim",underLimit && available);
                projection.put("reason",!underLimit?"已达到领取上限":!available?"已领完":null);
            }
            result.add(projection);
        }
        return pageProjection(result,total,p,size);
    }
    private static final Pattern ID=Pattern.compile("^[1-9][0-9]{0,18}$");
    private static final Pattern KEY=Pattern.compile("^[A-Za-z0-9_-]{16,128}$");
    private static final DateTimeFormatter UTC=DateTimeFormatter.ISO_INSTANT;
    private static final Set<String> WRITE_FIELDS=Set.of("name","scope","thresholdFee","discountFee","totalQuantity","perUserLimit","startsAt","expiresAt","eligibleSpuIds");
    private static final Set<String> STATUS=Set.of("DRAFT","SCHEDULED","ACTIVE","ENDED","DISABLED");
    private final JdbcTemplate jdbc; private final ObjectMapper json; private final SegmentFeignClient leaf;
    public MarketingCouponService(JdbcTemplate jdbc,ObjectMapper json,SegmentFeignClient leaf){this.jdbc=jdbc;this.json=json;this.leaf=leaf;}

    public long merchantShopId(){UserInfoInTokenBO u=AuthUserContext.get();if(u==null||u.getUserId()==null||!Objects.equals(u.getSysType(),SysTypeEnum.MULTISHOP.value())||u.getTenantId()==null||u.getTenantId()<=0)throw ApiV1Exception.rejected("FORBIDDEN");return u.getTenantId();}
    public long platformActor(){UserInfoInTokenBO u=AuthUserContext.get();if(u==null||u.getUserId()==null||!Objects.equals(u.getSysType(),SysTypeEnum.PLATFORM.value()))throw ApiV1Exception.rejected("FORBIDDEN");return u.getUserId();}

    @Transactional(rollbackFor=Exception.class)
    public Map<String,Object> create(String endpointScope,Long shopId,long actor,JsonNode body){
        CouponInput in=readWrite(body,false,endpointScope);
        long id=nextId("mall4cloud-marketing-coupon");
        jdbc.update("INSERT INTO morrow_marketing_coupon(coupon_id,owner_scope,shop_id,name,threshold_fee,discount_fee,total_quantity,claimed_quantity,per_user_limit,starts_at,expires_at,eligible_spu_ids_json,status,version,created_by) VALUES(?,?,?,?,?,?,?,0,?,?,?,CAST(? AS JSON),'DRAFT',1,?)",
                id,endpointScope,shopId,in.name,in.threshold,in.discount,in.totalQuantity,in.limit,LocalDateTime.ofInstant(in.startsAt,ZoneOffset.UTC),LocalDateTime.ofInstant(in.expiresAt,ZoneOffset.UTC),writeJson(in.spus),actor);
        return detail(endpointScope,shopId,id);
    }

    @Transactional(rollbackFor=Exception.class)
    public Map<String,Object> update(String endpointScope,Long shopId,long actor,JsonNode body){
        CouponInput in=readWrite(body,true,endpointScope); long id=in.id;
        Map<String,Object> current=ownedCoupon(endpointScope,shopId,id,true);
        if(number(current.get("version"))!=in.version)throw ApiV1Exception.rejected("VERSION_CONFLICT");
        if(!"DRAFT".equals(current.get("status"))||number(current.get("claimed_quantity"))>0)throw ApiV1Exception.rejected("RESOURCE_IN_USE");
        if(in.totalQuantity<number(current.get("claimed_quantity")))throw ApiV1Exception.fieldError("VALIDATION_FAILED","totalQuantity","不能低于已领取数量");
        int changed=jdbc.update("UPDATE morrow_marketing_coupon SET name=?,threshold_fee=?,discount_fee=?,total_quantity=?,per_user_limit=?,starts_at=?,expires_at=?,eligible_spu_ids_json=CAST(? AS JSON),version=version+1,updated_at=UTC_TIMESTAMP(3) WHERE coupon_id=? AND owner_scope=? AND ((shop_id IS NULL AND ? IS NULL) OR shop_id=?) AND version=?",
                in.name,in.threshold,in.discount,in.totalQuantity,in.limit,LocalDateTime.ofInstant(in.startsAt,ZoneOffset.UTC),LocalDateTime.ofInstant(in.expiresAt,ZoneOffset.UTC),writeJson(in.spus),id,endpointScope,shopId,shopId,in.version);
        if(changed!=1)throw ApiV1Exception.rejected("VERSION_CONFLICT");
        return detail(endpointScope,shopId,id);
    }

    @Transactional(rollbackFor=Exception.class)
    public void delete(String scope,Long shopId,long couponId,long version){
        Map<String,Object> row=ownedCoupon(scope,shopId,couponId,true);
        if(number(row.get("version"))!=version)throw ApiV1Exception.rejected("VERSION_CONFLICT");
        if(number(row.get("claimed_quantity"))>0)throw ApiV1Exception.rejected("RESOURCE_IN_USE");
        if(jdbc.update("UPDATE morrow_marketing_coupon SET status='DISABLED',version=version+1 WHERE coupon_id=? AND version=?",couponId,version)!=1)throw ApiV1Exception.rejected("VERSION_CONFLICT");
    }

    @Transactional(rollbackFor=Exception.class)
    public Map<String,Object> publish(String scope,Long shopId,long actor,long couponId,long version,String key){
        requireKey(key); requireVersion(version);
        Map<String,Object> row=ownedCoupon(scope,shopId,couponId,true);
        Map<String,Object> request=Map.of("version",version);Map<String,Object> replay=operationReplay("publish",scope,shopId,couponId,actor,key,request);if(replay!=null)return replay;
        if(number(row.get("version"))!=version)throw ApiV1Exception.rejected("VERSION_CONFLICT");
        if(!"DRAFT".equals(row.get("status")))throw ApiV1Exception.rejected("RESOURCE_CONFLICT");
        String status=publishedStatus(toInstant(row.get("starts_at")),toInstant(row.get("expires_at")));
        if("ENDED".equals(status))throw ApiV1Exception.rejected("RESOURCE_EXPIRED");
        Map<String,Object> result=detail(scope,shopId,couponId); result.put("status",status); result.put("version",version+1);
        return runOperation("publish",scope,shopId,couponId,actor,key,request,result,()->{
            if(jdbc.update("UPDATE morrow_marketing_coupon SET status=?,version=version+1 WHERE coupon_id=? AND version=?",status,couponId,version)!=1)throw ApiV1Exception.rejected("VERSION_CONFLICT");
        });
    }

    @Transactional(rollbackFor=Exception.class)
    public Map<String,Object> disable(String scope,Long shopId,long actor,long couponId,long version,String reason,String key){
        requireKey(key); requireVersion(version); if(reason==null||reason.isBlank()||reason.length()>500)throw ApiV1Exception.fieldError("VALIDATION_FAILED","reason","请填写不超过500字的停发原因");
        Map<String,Object> row=ownedCoupon(scope,shopId,couponId,true);
        Map<String,Object> request=Map.of("version",version,"reason",reason);Map<String,Object> replay=operationReplay("disable",scope,shopId,couponId,actor,key,request);if(replay!=null)return replay;
        if(number(row.get("version"))!=version)throw ApiV1Exception.rejected("VERSION_CONFLICT");
        Map<String,Object> result=detail(scope,shopId,couponId); result.put("status","DISABLED"); result.put("version",version+1);
        return runOperation("disable",scope,shopId,couponId,actor,key,request,result,()->{
            if(jdbc.update("UPDATE morrow_marketing_coupon SET status='DISABLED',version=version+1 WHERE coupon_id=? AND version=?",couponId,version)!=1)throw ApiV1Exception.rejected("VERSION_CONFLICT");
        });
    }

    @Transactional(readOnly=true)
    public Map<String,Object> page(String scope,Long shopId,int pageNum,int pageSize,String keyword,String status){
        pageBounds(pageNum,pageSize); if(status!=null&&!STATUS.contains(status))throw ApiV1Exception.fieldError("VALIDATION_FAILED","status","状态无效");
        String where=" WHERE owner_scope=? AND ((shop_id IS NULL AND ? IS NULL) OR shop_id=?)"; List<Object> args=new ArrayList<>(List.of(scope,shopId==null?0L:shopId,shopId==null?0L:shopId));
        // Platform rows use explicit owner_scope and NULL shop_id; avoid NULL equality in the predicate.
        where=" WHERE owner_scope=? AND ((?=0 AND shop_id IS NULL) OR shop_id=?)"; args=new ArrayList<>(List.of(scope,shopId==null?0L:shopId,shopId==null?0L:shopId));
        if(keyword!=null&&!keyword.isBlank()){where+=" AND name LIKE ?";args.add("%"+keyword.trim()+"%");}
        if(status!=null){where+=" AND status=?";args.add(status);}
        long total=Objects.requireNonNull(jdbc.queryForObject("SELECT COUNT(*) FROM morrow_marketing_coupon"+where,Long.class,args.toArray()));
        List<Object> queryArgs=new ArrayList<>(args);queryArgs.add(pageSize);queryArgs.add((pageNum-1)*pageSize);
        List<Map<String,Object>> rows=jdbc.queryForList("SELECT * FROM morrow_marketing_coupon"+where+" ORDER BY coupon_id DESC LIMIT ? OFFSET ?",queryArgs.toArray());
        List<Map<String,Object>> list=rows.stream().map(this::couponProjection).toList();return pageProjection(list,total,pageNum,pageSize);
    }

    @Transactional(readOnly=true)
    public Map<String,Object> detail(String scope,Long shopId,long couponId){return couponProjection(ownedCoupon(scope,shopId,couponId,false));}

    @Transactional(readOnly=true)
    public Map<String,Object> publicPage(int pageNum,int pageSize,Long shopId){
        pageBounds(pageNum,pageSize);String where=" WHERE status IN ('ACTIVE','SCHEDULED') AND expires_at>UTC_TIMESTAMP(3) AND starts_at<=UTC_TIMESTAMP(3)";
        List<Object> args=new ArrayList<>();if(shopId!=null){where+=" AND (owner_scope='PLATFORM' OR shop_id=?)";args.add(shopId);}
        long total=Objects.requireNonNull(jdbc.queryForObject("SELECT COUNT(*) FROM morrow_marketing_coupon"+where,Long.class,args.toArray()));
        args.add(pageSize);args.add((pageNum-1)*pageSize);
        List<Map<String,Object>> rows=jdbc.queryForList("SELECT * FROM morrow_marketing_coupon"+where+" ORDER BY starts_at,coupon_id LIMIT ? OFFSET ?",args.toArray());
        return pageProjection(rows.stream().map(this::couponProjection).toList(),total,pageNum,pageSize);
    }

    @Transactional(rollbackFor=Exception.class)
    public Map<String,Object> claim(long couponId,long userId,String key){
        requireKey(key); requireUser(userId);
        lockIntent("coupon-claim-"+digest(userId+"|"+key),"CLAIM",couponId,userId,Map.of("couponId",couponId));
        List<Map<String,Object>> replay=jdbc.queryForList("SELECT coupon_instance_id,coupon_id,coupon_snapshot_json,status,reserved_trade_id,used_at FROM morrow_marketing_coupon_instance WHERE user_id=? AND claim_idempotency_key=? FOR UPDATE",userId,key);
        if(!replay.isEmpty()){
            if(number(replay.get(0).get("coupon_id"))!=couponId)throw ApiV1Exception.rejected("IDEMPOTENCY_CONFLICT");
            return mineProjection(replay.get(0),number(replay.get(0).get("coupon_instance_id")));
        }
        Map<String,Object> coupon=ownedCouponAny(couponId,true);
        Instant start=toInstant(coupon.get("starts_at")),end=toInstant(coupon.get("expires_at"));
        if(!"ACTIVE".equals(publishedStatus(start,end,Objects.toString(coupon.get("status"))))||number(coupon.get("claimed_quantity"))>=number(coupon.get("total_quantity")))throw ApiV1Exception.rejected("COUPON_UNAVAILABLE");
        long claimed=Objects.requireNonNull(jdbc.queryForObject("SELECT COUNT(*) FROM morrow_marketing_coupon_instance WHERE coupon_id=? AND user_id=?",Long.class,couponId,userId));
        if(claimed>=number(coupon.get("per_user_limit")))throw ApiV1Exception.rejected("COUPON_CLAIM_LIMIT");
        long instanceId=nextId("mall4cloud-marketing-coupon-instance");
        Map<String,Object> snapshot=couponProjection(coupon);String snapshotJson=writeJson(snapshot);
        jdbc.update("INSERT INTO morrow_marketing_coupon_instance(coupon_instance_id,coupon_id,user_id,claim_idempotency_key,coupon_snapshot_json,status) VALUES(?,?,?,?,CAST(? AS JSON),'AVAILABLE')",instanceId,couponId,userId,key,snapshotJson);
        if(jdbc.update("UPDATE morrow_marketing_coupon SET claimed_quantity=claimed_quantity+1 WHERE coupon_id=? AND claimed_quantity<total_quantity",couponId)!=1)throw ApiV1Exception.rejected("COUPON_UNAVAILABLE");
        jdbc.update("INSERT INTO morrow_marketing_coupon_ledger(event_key,coupon_instance_id,user_id,entry_type) VALUES(?,?,?,'CLAIM')","coupon-claim-"+instanceId,instanceId,userId);
        Map<String,Object> row=new HashMap<>();row.put("coupon_id",couponId);row.put("coupon_snapshot_json",snapshotJson);row.put("status","AVAILABLE");return mineProjection(row,instanceId);
    }

    @Transactional(rollbackFor=Exception.class)
    public Map<String,Object> mine(long userId,int pageNum,int pageSize,String state){
        requireUser(userId);pageBounds(pageNum,pageSize);Set<String> allowed=Set.of("AVAILABLE","RESERVED","USED","EXPIRED");if(state!=null&&!allowed.contains(state))throw ApiV1Exception.fieldError("VALIDATION_FAILED","instanceStatus","状态无效");
        expireAvailableInstances(userId);
        String where=" WHERE user_id=?"+(state==null?"":" AND status=?");List<Object> args=new ArrayList<>();args.add(userId);if(state!=null)args.add(state);
        long total=Objects.requireNonNull(jdbc.queryForObject("SELECT COUNT(*) FROM morrow_marketing_coupon_instance"+where,Long.class,args.toArray()));
        List<Object> queryArgs=new ArrayList<>(args);queryArgs.add(pageSize);queryArgs.add((pageNum-1)*pageSize);
        List<Map<String,Object>> rows=jdbc.queryForList("SELECT coupon_instance_id,coupon_id,coupon_snapshot_json,status,reserved_trade_id,used_at FROM morrow_marketing_coupon_instance"+where+" ORDER BY claimed_at DESC,coupon_instance_id DESC LIMIT ? OFFSET ?",queryArgs.toArray());
        List<Map<String,Object>> list=rows.stream().map(r->mineProjection(r,number(r.get("coupon_instance_id")))).toList();return pageProjection(list,total,pageNum,pageSize);
    }

    @Transactional(rollbackFor=Exception.class)
    public Map<String,Object> preview(MarketingCouponQuoteRequest request){
        if(request==null||request.userId()==null||request.userId()<=0||request.lines()==null||request.lines().isEmpty()||request.lines().size()>1000)throw ApiV1Exception.fieldError("VALIDATION_FAILED","body","优惠券预览参数不完整");
        List<MarketingCouponLine> lines=request.lines();Map<Long,List<Integer>> byShop=new LinkedHashMap<>();long gross=0;
        for(int i=0;i<lines.size();i++){MarketingCouponLine l=lines.get(i);if(l==null||l.shopId()==null||l.shopId()<0||l.spuId()==null||l.spuId()<=0||l.skuId()==null||l.skuId()<=0||l.count()==null||l.count()<1||l.goodsFee()==null||l.goodsFee()<0||l.goodsFee()>1_000_000_000_000L)throw ApiV1Exception.fieldError("VALIDATION_FAILED","lines["+i+"]","商品费用事实无效");byShop.computeIfAbsent(l.shopId(),x->new ArrayList<>()).add(i);gross=Math.addExact(gross,l.goodsFee());}
        Map<String,String> selectedShops=new LinkedHashMap<>(request.shopCouponIds()==null?Map.of():request.shopCouponIds());
        String selectedPlatform=request.platformCouponId();
        if(request.couponId()!=null&&!request.couponId().isBlank()) {
            if(selectedPlatform!=null&&!selectedPlatform.isBlank()||!selectedShops.isEmpty())
                throw ApiV1Exception.fieldError("VALIDATION_FAILED","couponId","旧版couponId不能与v1优惠券字段同时使用");
            long legacyId=parseId(request.couponId(),"couponId");
            Map<String,Object> legacy=snapshot(loadAvailableInstance(legacyId,request.userId()));
            if("PLATFORM".equals(legacy.get("scope"))) selectedPlatform=request.couponId();
            else if("SHOP".equals(legacy.get("scope"))&&legacy.get("shopId")!=null) selectedShops.put(legacy.get("shopId").toString(),request.couponId());
            else throw ApiV1Exception.rejected("COUPON_UNAVAILABLE");
        }
        if(selectedShops.size()>byShop.size())throw ApiV1Exception.fieldError("VALIDATION_FAILED","shopCouponIds","店铺券超过本次店铺数");
        for(String key:selectedShops.keySet()){long shop=parseId(key,"shopCouponIds");if(!byShop.containsKey(shop))throw ApiV1Exception.fieldError("VALIDATION_FAILED","shopCouponIds."+key,"券必须对应本次交易店铺");}
        Map<Integer,Long> shopLineDiscount=new HashMap<>();Map<Integer,Long> allLineDiscount=new HashMap<>();Map<String,Long> couponDiscounts=new LinkedHashMap<>();List<Map<String,Object>> selected=new ArrayList<>();
        for(var entry:selectedShops.entrySet()){
            long shop=parseId(entry.getKey(),"shopCouponIds"),instanceId=parseId(entry.getValue(),"shopCouponIds."+entry.getKey());
            Map<String,Object> instance=loadAvailableInstance(instanceId,request.userId());Map<String,Object> coupon=snapshot(instance);
            if(!"SHOP".equals(coupon.get("scope"))||!Objects.equals(coupon.get("shopId"),Long.toString(shop)))throw ApiV1Exception.rejected("COUPON_UNAVAILABLE");
            long eligible=eligibleTotal(lines,byShop.get(shop),coupon,shopLineDiscount,false);long threshold=number(coupon.get("thresholdFee"));
            if(eligible<=0||eligible<threshold)throw ApiV1Exception.rejected("COUPON_UNAVAILABLE");
            long discount=Math.min(number(coupon.get("discountFee")),eligible);allocateLineDiscount(discount,lines,byShop.get(shop),coupon,shopLineDiscount,false);
            String iid=Long.toString(instanceId);couponDiscounts.put(iid,discount);selected.add(instanceForQuote(coupon,iid,"SHOP"));
        }
        if(selectedPlatform!=null&&!selectedPlatform.isBlank()){
            long instanceId=parseId(selectedPlatform,"platformCouponId");Map<String,Object> instance=loadAvailableInstance(instanceId,request.userId());Map<String,Object> coupon=snapshot(instance);
            if(!"PLATFORM".equals(coupon.get("scope"))||coupon.get("shopId")!=null)throw ApiV1Exception.rejected("COUPON_UNAVAILABLE");
            allLineDiscount.putAll(shopLineDiscount);
            long eligible=0;for(int i=0;i<lines.size();i++){MarketingCouponLine line=lines.get(i);if(isEligible(coupon,line.spuId()))eligible=Math.addExact(eligible,Math.max(0,line.goodsFee()-allLineDiscount.getOrDefault(i,0L)));}
            if(eligible<=0||eligible<number(coupon.get("thresholdFee")))throw ApiV1Exception.rejected("COUPON_UNAVAILABLE");
            long discount=Math.min(number(coupon.get("discountFee")),eligible);
            allocateLineDiscount(discount,lines,allIndexes(lines.size()),coupon,allLineDiscount,true);
            couponDiscounts.put(Long.toString(instanceId),discount);selected.add(instanceForQuote(coupon,Long.toString(instanceId),"PLATFORM"));
        } else allLineDiscount.putAll(shopLineDiscount);
        Map<String,Long> shopTotal=new LinkedHashMap<>();Map<String,Long> shopOnly=new LinkedHashMap<>();Map<String,Long> platformOnly=new LinkedHashMap<>();Map<String,Long> shopByLine=new LinkedHashMap<>();Map<String,Long> platformByLine=new LinkedHashMap<>();Map<String,Long> shopEligibleByLine=new LinkedHashMap<>();Map<String,Long> platformEligibleByLine=new LinkedHashMap<>();
        for(int i=0;i<lines.size();i++){String shop=Long.toString(lines.get(i).shopId());long total=allLineDiscount.getOrDefault(i,0L);shopTotal.merge(shop,total,Math::addExact);}
        // Coupon source split is accumulated from each selected coupon's eligible lines.
        for(Long shopKey:byShop.keySet()){
            long shopDiscount=0;
            String instance=selectedShops.get(Long.toString(shopKey));
            if(instance!=null)shopDiscount=couponDiscounts.getOrDefault(instance,0L);
            shopOnly.put(Long.toString(shopKey),shopDiscount);
            platformOnly.put(Long.toString(shopKey),shopTotal.getOrDefault(Long.toString(shopKey),0L)-shopDiscount);
        }
        for(int i=0;i<lines.size();i++){
            String lineKey=Integer.toString(i);long shopFee=shopLineDiscount.getOrDefault(i,0L);long totalFee=allLineDiscount.getOrDefault(i,0L);
            shopByLine.put(lineKey,shopFee);platformByLine.put(lineKey,totalFee-shopFee);
            String shopInstance=selectedShops.get(Long.toString(lines.get(i).shopId()));boolean shopEligible=false;
            if(shopInstance!=null){Map<String,Object> selectedShop=selected.stream().filter(c->Objects.equals(c.get("couponInstanceId"),shopInstance)).findFirst().orElse(null);shopEligible=selectedShop!=null&&isEligible(selectedShop,lines.get(i).spuId());}
            shopEligibleByLine.put(lineKey,shopEligible?lines.get(i).goodsFee():0L);
            long lineSpuId=lines.get(i).spuId();
            boolean platformEligible=selected.stream().anyMatch(c->"PLATFORM".equals(c.get("scope"))&&isEligible(c,lineSpuId));
            long afterShop=Math.max(0,lines.get(i).goodsFee()-shopFee);
            platformEligibleByLine.put(Integer.toString(i),platformEligible?afterShop:0L);
        }
        long discount=shopTotal.values().stream().mapToLong(Long::longValue).reduce(0L,Math::addExact);
        Map<String,Object> out=new LinkedHashMap<>();out.put("discountFee",discount);out.put("discountByShop",shopTotal);out.put("shopCouponFeeByShop",shopOnly);out.put("platformCouponFeeByShop",platformOnly);out.put("shopCouponDiscountByLine",shopByLine);out.put("platformCouponDiscountByLine",platformByLine);out.put("shopEligibleByLine",shopEligibleByLine);out.put("platformEligibleByLine",platformEligibleByLine);out.put("discountByCouponInstance",couponDiscounts);out.put("selectedCoupons",selected);
        if(selected.isEmpty())out.put("availableCoupons",quoteCandidates(request.userId(),lines));else out.put("availableCoupons",selected);
        if(discount>gross)throw ApiV1Exception.rejected("COUPON_UNAVAILABLE");return out;
    }

    @Transactional(rollbackFor=Exception.class)
    public Map<String,Object> reserve(MarketingCouponReservationRequest request){
        if(request==null||request.userId()==null||request.userId()<=0||request.paymentGroupId()==null
                ||!request.paymentGroupId().matches("[A-Za-z0-9_-]{1,100}")
                ||request.requestDigest()==null||!request.requestDigest().matches("[0-9a-fA-F]{64}"))
            throw ApiV1Exception.fieldError("VALIDATION_FAILED","body","券预占参数无效");
        String normalizedDigest=request.requestDigest().toLowerCase(Locale.ROOT);
        String key=request.businessKey();if(key==null||!key.matches("[A-Za-z0-9_-]{1,100}"))throw ApiV1Exception.fieldError("VALIDATION_FAILED","businessKey","业务键无效");
        // A durable group intent serializes concurrent first submissions, even when
        // they choose different instances. Lock it before any instance/state check.
        Map<String,Object> intent=new LinkedHashMap<>();intent.put("businessKey",key);intent.put("requestDigest",normalizedDigest);
        intent.put("couponId",request.couponId());intent.put("platformCouponId",request.platformCouponId());
        intent.put("shopCouponIds",request.shopCouponIds());intent.put("discountByShop",request.discountByShop());
        intent.put("discountByCouponInstance",request.discountByCouponInstance());intent.put("lines",request.lines());
        lockIntent(reservationIntentKey(request.userId(),request.paymentGroupId()),"RESERVE",request.userId(),request.userId(),intent);
        Map<String,String> shops=new LinkedHashMap<>(request.shopCouponIds()==null?Map.of():request.shopCouponIds());
        String platform=request.platformCouponId();
        if(request.couponId()!=null&&!request.couponId().isBlank()){
            if(platform!=null&&!platform.isBlank()||!shops.isEmpty())throw ApiV1Exception.fieldError("VALIDATION_FAILED","couponId","旧版couponId不能与v1优惠券字段同时使用");
            long legacyId=parseId(request.couponId(),"couponId");Map<String,Object> legacy=snapshot(loadInstance(legacyId,request.userId(),false));
            if("PLATFORM".equals(legacy.get("scope")))platform=Long.toString(legacyId);
            else if("SHOP".equals(legacy.get("scope"))&&legacy.get("shopId")!=null)shops.put(Objects.toString(legacy.get("shopId")),Long.toString(legacyId));
            else throw ApiV1Exception.rejected("COUPON_UNAVAILABLE");
        }
        if(shops.size()>100)throw ApiV1Exception.fieldError("VALIDATION_FAILED","shopCouponIds","店铺券选择数量超出范围");
        List<Long> ids=new ArrayList<>();if(platform!=null&&!platform.isBlank())ids.add(parseId(platform,"platformCouponId"));
        Map<Long,String> expectedShopById=new HashMap<>();
        for(Map.Entry<String,String> entry:shops.entrySet()){
            long shopId=parseId(entry.getKey(),"shopCouponIds"),instanceId=parseId(entry.getValue(),"shopCouponIds."+entry.getKey());
            if(expectedShopById.putIfAbsent(instanceId,Long.toString(shopId))!=null)throw ApiV1Exception.fieldError("VALIDATION_FAILED","shopCouponIds","不能重复选择同一券实例");
            ids.add(instanceId);
        }
        if(new HashSet<>(ids).size()!=ids.size())throw ApiV1Exception.fieldError("VALIDATION_FAILED","shopCouponIds","不能重复选择同一券实例");
        for(long id:ids){Map<String,Object> instance=loadInstance(id,request.userId(),false);Map<String,Object> terms=snapshot(instance);
            if(platform!=null&&!platform.isBlank()&&id==parseId(platform,"platformCouponId")){
                if(!"PLATFORM".equals(terms.get("scope"))||terms.get("shopId")!=null)throw ApiV1Exception.rejected("COUPON_UNAVAILABLE");
            }else{
                String expectedShop=expectedShopById.get(id);
                if(!"SHOP".equals(terms.get("scope"))||expectedShop==null||!expectedShop.equals(Objects.toString(terms.get("shopId"),null)))throw ApiV1Exception.rejected("COUPON_UNAVAILABLE");
            }
        }
        Map<String,Long> discounts=request.discountByCouponInstance()==null?Map.of():request.discountByCouponInstance();
        Set<String> selectedIds=ids.stream().map(String::valueOf).collect(java.util.stream.Collectors.toSet());
        if(!discounts.keySet().equals(selectedIds)||discounts.values().stream().anyMatch(v->v==null||v<0))throw ApiV1Exception.fieldError("VALIDATION_FAILED","discountByCouponInstance","券金额分摊与实例不一致");
        ids.sort(Long::compareTo);List<Map<String,Object>> existing=jdbc.queryForList("SELECT coupon_instance_id,business_key,request_digest,status,discount_fee FROM morrow_marketing_coupon_reservation WHERE payment_group_id=? AND user_id=? ORDER BY coupon_instance_id FOR UPDATE",request.paymentGroupId(),request.userId());
        if(!existing.isEmpty()){
            Set<Long> oldIds=existing.stream().map(r->number(r.get("coupon_instance_id"))).collect(java.util.stream.Collectors.toSet());
            if(!oldIds.equals(new HashSet<>(ids))||existing.size()!=ids.size()||existing.stream().anyMatch(r->{long id=number(r.get("coupon_instance_id"));return !Objects.equals(r.get("request_digest"),normalizedDigest)||!Objects.equals(r.get("business_key"),key+"-"+id)||number(r.get("discount_fee"))!=discounts.getOrDefault(Long.toString(id),-1L);}))throw ApiV1Exception.rejected("IDEMPOTENCY_CONFLICT");
            Set<String> states=existing.stream().map(r->Objects.toString(r.get("status"))).collect(java.util.stream.Collectors.toSet());
            return Map.of("status",states.size()==1?states.iterator().next():"UNKNOWN","count",existing.size());
        }
        if(ids.isEmpty())return Map.of("status","NOT_REQUIRED","count",0);
        if(request.lines()==null||request.lines().isEmpty())throw ApiV1Exception.fieldError("VALIDATION_FAILED","lines","首次预占必须提供服务端商品费用事实");
        // All contenders lock instances in the same order. Recompute the eligible
        // basis under those locks instead of trusting a caller-supplied discount.
        for(long id:ids)loadInstance(id,request.userId(),true);
        Map<String,Object> verified=preview(new MarketingCouponQuoteRequest(request.userId(),null,platform,shops,request.lines()));
        if(!Objects.equals(verified.get("discountByCouponInstance"),discounts)
                ||!Objects.equals(verified.get("discountByShop"),request.discountByShop()))
            throw ApiV1Exception.rejected("COUPON_UNAVAILABLE");
        for(long id:ids){
            String business=key+"-"+id;long fee=discounts.get(Long.toString(id));
            if(!jdbc.queryForList("SELECT reservation_id FROM morrow_marketing_coupon_reservation WHERE business_key=? FOR UPDATE",business).isEmpty())
                throw ApiV1Exception.rejected("IDEMPOTENCY_CONFLICT");
            jdbc.update("INSERT INTO morrow_marketing_coupon_reservation(business_key,request_digest,user_id,payment_group_id,coupon_instance_id,discount_fee,status) VALUES(?,?,?,?,?,?,'RESERVED')",business,normalizedDigest,request.userId(),request.paymentGroupId(),id,fee);
            int reserved=replacementSource.get()==null?0:jdbc.update("UPDATE morrow_marketing_coupon_instance SET reserved_trade_id=?,version=version+1 WHERE coupon_instance_id=? AND user_id=? AND status='RESERVED' AND reserved_trade_id=?",request.paymentGroupId(),id,request.userId(),replacementSource.get());
            if(reserved==0&&jdbc.update("UPDATE morrow_marketing_coupon_instance SET status='RESERVED',reserved_trade_id=?,version=version+1 WHERE coupon_instance_id=? AND user_id=? AND status='AVAILABLE'",request.paymentGroupId(),id,request.userId())!=1)throw ApiV1Exception.rejected("COUPON_UNAVAILABLE");
            jdbc.update("INSERT INTO morrow_marketing_coupon_ledger(event_key,coupon_instance_id,user_id,entry_type,payment_group_id) VALUES(?,?,?,'RESERVE',?)","coupon-reserve-"+request.paymentGroupId()+"-"+id,id,request.userId(),request.paymentGroupId());
        }
        return Map.of("status",ids.isEmpty()?"NOT_REQUIRED":"RESERVED","count",ids.size());
    }

    private List<Map<String,Object>> quoteCandidates(long user,List<MarketingCouponLine> lines){
        List<Map<String,Object>> result=new ArrayList<>();
        Object mine=mine(user,1,100,"AVAILABLE").get("list");if(mine instanceof List<?> list)for(Object raw:list)if(raw instanceof Map<?,?> row){Map<String,Object> copy=new LinkedHashMap<>();row.forEach((key,value)->copy.put(key.toString(),value));result.add(copy);}
        if(replacementSource.get()!=null)for(var row:jdbc.queryForList("SELECT coupon_instance_id,coupon_snapshot_json FROM morrow_marketing_coupon_instance WHERE user_id=? AND status='RESERVED' AND reserved_trade_id=? ORDER BY coupon_instance_id",user,replacementSource.get())){var terms=snapshot(row);terms.put("couponInstanceId",row.get("coupon_instance_id").toString());result.add(terms);}
        for(var coupon:result){long eligible=0;for(var line:lines)if(("PLATFORM".equals(coupon.get("scope"))||Objects.equals(Objects.toString(coupon.get("shopId"),null),line.shopId().toString()))&&isEligible(coupon,line.spuId()))eligible=Math.addExact(eligible,line.goodsFee());boolean allowed=eligible>0&&eligible>=number(coupon.get("thresholdFee"));coupon.put("available",allowed);coupon.put("unavailableReason",allowed?null:"未达到适用范围或使用门槛");}
        return result;
    }

    private final ThreadLocal<String> replacementSource=new ThreadLocal<>();
    private void sourceGroup(String group){if(group==null||!group.matches("[A-Za-z0-9_-]{1,80}"))throw ApiV1Exception.rejected("VALIDATION_FAILED");}
    @Transactional(rollbackFor=Exception.class)
    public Map<String,Object> replacementPreview(String source,MarketingCouponQuoteRequest quote){sourceGroup(source);if(quote==null)throw ApiV1Exception.rejected("VALIDATION_FAILED");try{replacementSource.set(source);return preview(quote);}finally{replacementSource.remove();}}
    @Transactional(rollbackFor=Exception.class)
    public Map<String,Object> replacementReserve(String source,MarketingCouponReservationRequest request){
        sourceGroup(source);if(request==null||request.userId()==null||request.userId()<=0||request.paymentGroupId()==null||!request.paymentGroupId().matches("[A-Za-z0-9_-]{1,80}")||source.equals(request.paymentGroupId())||request.requestDigest()==null||!request.requestDigest().matches("[0-9a-f]{64}"))throw ApiV1Exception.rejected("VALIDATION_FAILED");
        var old=jdbc.queryForList("SELECT reservation_id,coupon_instance_id,status FROM morrow_marketing_coupon_reservation WHERE user_id=? AND payment_group_id=? ORDER BY coupon_instance_id FOR UPDATE",request.userId(),source);
        var prior=jdbc.queryForList("SELECT target_group,request_digest FROM morrow_coupon_reservation_transfer WHERE user_id=? AND source_group=? FOR UPDATE",request.userId(),source);
        if(!prior.isEmpty()){var row=prior.get(0);if(!request.paymentGroupId().equals(row.get("target_group"))||!request.requestDigest().equals(row.get("request_digest")))throw ApiV1Exception.rejected("IDEMPOTENCY_CONFLICT");return queryResult(request.userId(),request.paymentGroupId());}
        for(var row:old){if(!"RESERVED".equals(row.get("status"))&&!"RELEASED".equals(row.get("status")))throw ApiV1Exception.rejected("VERSION_CONFLICT");loadInstance(number(row.get("coupon_instance_id")),request.userId(),true);}
        Map<String,Object> result;
        try{replacementSource.set(source);result=reserve(request);}finally{replacementSource.remove();}
        for(var row:old){if(!"RESERVED".equals(row.get("status")))continue;long instance=number(row.get("coupon_instance_id"));var current=loadInstance(instance,request.userId(),true);
            if(source.equals(current.get("reserved_trade_id"))){var terms=snapshot(current);String state=toInstant(terms.get("expiresAt")).isAfter(Instant.now())?"AVAILABLE":"EXPIRED";if(jdbc.update("UPDATE morrow_marketing_coupon_instance SET status=?,reserved_trade_id=NULL,version=version+1 WHERE coupon_instance_id=? AND user_id=? AND status='RESERVED' AND reserved_trade_id=?",state,instance,request.userId(),source)!=1)throw ApiV1Exception.rejected("VERSION_CONFLICT");}
            if(jdbc.update("UPDATE morrow_marketing_coupon_reservation SET status='TRANSFERRED' WHERE reservation_id=? AND status='RESERVED'",row.get("reservation_id"))!=1)throw ApiV1Exception.rejected("VERSION_CONFLICT");
        }
        jdbc.update("INSERT INTO morrow_coupon_reservation_transfer(user_id,source_group,target_group,request_digest,reservation_count) VALUES(?,?,?,?,?)",request.userId(),source,request.paymentGroupId(),request.requestDigest(),request.discountByCouponInstance()==null?0:request.discountByCouponInstance().size());
        return result;
    }

    /** Moves unchanged reserved coupon instances atomically within the coupon service. */
    @Transactional(rollbackFor=Exception.class)
    public Map<String,Object> transferReservation(long userId,String sourceGroup,String targetGroup,String requestDigest) {
        requireUser(userId);
        if(sourceGroup==null || targetGroup==null || !sourceGroup.matches("[A-Za-z0-9_-]{1,80}") || !targetGroup.matches("[A-Za-z0-9_-]{1,80}") || sourceGroup.equals(targetGroup)
                || requestDigest==null || !requestDigest.matches("[0-9a-fA-F]{64}"))throw ApiV1Exception.rejected("VALIDATION_FAILED");
        String normalized=requestDigest.toLowerCase(Locale.ROOT);
        // Serialize against reserve/settle on the source and target intent rows.
        var intent=new LinkedHashMap<String,Object>();intent.put("sourceGroup",sourceGroup);intent.put("targetGroup",targetGroup);intent.put("requestDigest",normalized);
        lockIntent("coupon-transfer-"+digest(userId+"|"+sourceGroup),"TRANSFER",userId,userId,intent);
        jdbc.queryForList("SELECT business_key FROM morrow_marketing_idempotent_operation WHERE business_key IN (?,?) ORDER BY business_key FOR UPDATE",reservationIntentKey(userId,sourceGroup),reservationIntentKey(userId,targetGroup));
        var prior=jdbc.queryForList("SELECT target_group,request_digest,reservation_count FROM morrow_coupon_reservation_transfer WHERE user_id=? AND source_group=? FOR UPDATE",userId,sourceGroup);
        if(!prior.isEmpty()) {
            var row=prior.get(0);if(!targetGroup.equals(row.get("target_group")) || !normalized.equals(row.get("request_digest")))throw ApiV1Exception.rejected("IDEMPOTENCY_CONFLICT");
            var result=queryResult(userId,targetGroup);
            if(((List<?>)result.get("reservations")).size()!=number(row.get("reservation_count")))throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
            return result;
        }
        var old=jdbc.queryForList("SELECT reservation_id,coupon_instance_id,discount_fee,status FROM morrow_marketing_coupon_reservation WHERE user_id=? AND payment_group_id=? ORDER BY coupon_instance_id FOR UPDATE",userId,sourceGroup);
        if(old.isEmpty())return Map.of("status","NOT_REQUIRED","count",0);
        if(!jdbc.queryForList("SELECT reservation_id FROM morrow_marketing_coupon_reservation WHERE user_id=? AND payment_group_id=? FOR UPDATE",userId,targetGroup).isEmpty())throw ApiV1Exception.rejected("VERSION_CONFLICT");
        for(var row:old) {
            long id=number(row.get("coupon_instance_id"));
            var instance=loadInstance(id,userId,true);
            if(!"RESERVED".equals(row.get("status")) || !"RESERVED".equals(instance.get("status")) || !sourceGroup.equals(instance.get("reserved_trade_id")))throw ApiV1Exception.rejected("VERSION_CONFLICT");
            String key="ct-"+digest(userId+"|"+sourceGroup+"|"+targetGroup+"|"+id);
            jdbc.update("INSERT INTO morrow_marketing_coupon_reservation(business_key,request_digest,user_id,payment_group_id,coupon_instance_id,discount_fee,status) VALUES(?,?,?,?,?,?,'RESERVED')",key,normalized,userId,targetGroup,id,number(row.get("discount_fee")));
            if(jdbc.update("UPDATE morrow_marketing_coupon_reservation SET status='TRANSFERRED' WHERE reservation_id=? AND status='RESERVED'",row.get("reservation_id"))!=1 || jdbc.update("UPDATE morrow_marketing_coupon_instance SET reserved_trade_id=?,version=version+1 WHERE coupon_instance_id=? AND user_id=? AND status='RESERVED' AND reserved_trade_id=?",targetGroup,id,userId,sourceGroup)!=1)throw ApiV1Exception.rejected("VERSION_CONFLICT");
        }
        jdbc.update("INSERT INTO morrow_coupon_reservation_transfer(user_id,source_group,target_group,request_digest,reservation_count) VALUES(?,?,?,?,?)",userId,sourceGroup,targetGroup,normalized,old.size());
        return Map.of("status","RESERVED","count",old.size());
    }

    @Transactional(rollbackFor=Exception.class)
    public Map<String,Object> confirmPaid(long userId,String group,String eventKey){return settleReservations(userId,group,eventKey,true);}
    @Transactional(rollbackFor=Exception.class)
    public Map<String,Object> releaseUnpaid(long userId,String group,String eventKey){return settleReservations(userId,group,eventKey,false);}

    @Transactional(readOnly=true)
    public Map<String,Object> queryResult(long userId,String group){
        if(userId<=0||group==null||!group.matches("[A-Za-z0-9_-]{1,100}"))throw ApiV1Exception.fieldError("VALIDATION_FAILED","paymentGroupId","支付组查询参数无效");
        List<Map<String,Object>> rows=jdbc.queryForList("SELECT coupon_instance_id,discount_fee,status,request_digest,business_key FROM morrow_marketing_coupon_reservation WHERE user_id=? AND payment_group_id=? ORDER BY coupon_instance_id",userId,group);
        if(rows.isEmpty())return Map.of("status","NOT_FOUND","paymentGroupId",group,"reservations",List.of());
        List<Map<String,Object>> reservations=rows.stream().map(r->{Map<String,Object> v=new LinkedHashMap<>();v.put("couponInstanceId",text(r.get("coupon_instance_id")));v.put("discountFee",number(r.get("discount_fee")));v.put("status",r.get("status"));v.put("requestDigest",r.get("request_digest"));v.put("businessKey",r.get("business_key"));return v;}).toList();
        Set<String> states=reservations.stream().map(r->Objects.toString(r.get("status"))).collect(java.util.stream.Collectors.toSet());
        return Map.of("status",states.size()==1?states.iterator().next():"UNKNOWN","paymentGroupId",group,"reservations",reservations);
    }

    /** Applies only confirmed, cumulative refund facts supplied by the order service.
     * A partial refund records coverage, but never makes a used coupon spendable. */
    @Transactional(rollbackFor=Exception.class)
    public Map<String,Object> applyRefund(MarketingCouponRefundRequest request) {
        List<MarketingCouponRefundCoverageDTO> coverage = validateRefund(request);
        long userId = request.userId();
        String group = request.paymentGroupId();
        Map<String,Object> intent = new LinkedHashMap<>();
        intent.put("userId", userId); intent.put("businessKey", request.businessKey());
        intent.put("refundId", request.refundId()); intent.put("paymentGroupId", group);
        intent.put("coupons", coverage);
        String requestDigest = digest(canonicalJson(intent));
        // Intent locks exist before the result row. The second anchor prevents the
        // same channel refund from being rebound to a new key/body/user/group.
        lockIntent("coupon-refund-" + digest(request.businessKey()), "REFUND", userId, userId, intent);
        lockIntent("coupon-refund-event-" + digest(request.refundId()), "REFUND_EVENT", userId, userId, intent);
        List<Map<String,Object>> old = jdbc.queryForList("SELECT request_digest,response_json FROM morrow_marketing_coupon_refund_operation WHERE business_key=? FOR UPDATE", request.businessKey());
        if (!old.isEmpty()) {
            if (!requestDigest.equals(old.get(0).get("request_digest"))) throw ApiV1Exception.rejected("IDEMPOTENCY_CONFLICT");
            return parseJsonMap(old.get(0).get("response_json"));
        }

        if (!coverage.isEmpty()) jdbc.queryForList("SELECT business_key FROM morrow_marketing_idempotent_operation WHERE business_key=? FOR UPDATE", reservationIntentKey(userId, group));
        // Points-only compensation has no coupon business state to read or mutate.
        List<Map<String,Object>> reservations = coverage.isEmpty() ? List.of() : jdbc.queryForList("SELECT reservation_id,coupon_instance_id,discount_fee,status FROM morrow_marketing_coupon_reservation WHERE user_id=? AND payment_group_id=? ORDER BY coupon_instance_id FOR UPDATE", userId, group);
        if (reservations.isEmpty() && !coverage.isEmpty()) return Map.of("status", "NOT_FOUND", "paymentGroupId", group);
        Map<Long,MarketingCouponRefundCoverageDTO> byInstance = new TreeMap<>();
        for (MarketingCouponRefundCoverageDTO item : coverage) byInstance.put(parseId(item.couponInstanceId(), "couponInstanceId"), item);
        Set<Long> originalIds = new TreeSet<>();
        for (Map<String,Object> row : reservations) originalIds.add(number(row.get("coupon_instance_id")));
        if (!originalIds.equals(byInstance.keySet())) throw ApiV1Exception.fieldError("VALIDATION_FAILED", "coupons", "必须提供原支付组全部券实例的退款覆盖事实");

        List<Map<String,Object>> results = new ArrayList<>();
        List<String> returnedCouponIds = new ArrayList<>();
        int returnedCount = 0;
        for (Map<String,Object> reservation : reservations) {
            long reservationId = number(reservation.get("reservation_id"));
            long instanceId = number(reservation.get("coupon_instance_id"));
            MarketingCouponRefundCoverageDTO item = byInstance.get(instanceId);
            String state = Objects.toString(reservation.get("status"));
            if (!Set.of("USED", "RETURNED").contains(state)) throw ApiV1Exception.rejected("VERSION_CONFLICT");
            if (item.originalCoveredGoodsFee() < number(reservation.get("discount_fee")))
                throw ApiV1Exception.fieldError("VALIDATION_FAILED", "coupons", "原覆盖商品金额不能低于原券抵扣金额");
            List<Map<String,Object>> prior = jdbc.queryForList("SELECT original_covered_goods_fee,refunded_covered_goods_fee,all_covered_items_refunded,returned_at FROM morrow_marketing_coupon_refund_state WHERE reservation_id=? FOR UPDATE", reservationId);
            if (prior.isEmpty()) {
                if ("RETURNED".equals(state)) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
                jdbc.update("INSERT INTO morrow_marketing_coupon_refund_state(reservation_id,user_id,payment_group_id,coupon_instance_id,original_covered_goods_fee,refunded_covered_goods_fee,all_covered_items_refunded) VALUES(?,?,?,?,?,0,FALSE)", reservationId, userId, group, instanceId, item.originalCoveredGoodsFee());
            } else if (number(prior.get(0).get("original_covered_goods_fee")) != item.originalCoveredGoodsFee()) {
                throw ApiV1Exception.rejected("IDEMPOTENCY_CONFLICT");
            }
            long previousFee = prior.isEmpty() ? 0 : number(prior.get(0).get("refunded_covered_goods_fee"));
            boolean previousFull = !prior.isEmpty() && booleanValue(prior.get(0).get("all_covered_items_refunded"));
            boolean returned = !prior.isEmpty() && prior.get(0).get("returned_at") != null;
            if (returned != "RETURNED".equals(state)) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
            long cumulativeFee = Math.max(previousFee, item.cumulativeRefundedCoveredGoodsFee());
            boolean fullyRefunded = previousFull || item.allCoveredItemsRefunded();
            if (!returned && fullyRefunded) {
                Map<String,Object> instance = loadInstance(instanceId, userId, true);
                if (!"USED".equals(instance.get("status")) || !group.equals(instance.get("reserved_trade_id")))
                    throw ApiV1Exception.rejected("VERSION_CONFLICT");
                String next = toInstant(snapshot(instance).get("expiresAt")).isAfter(Instant.now()) ? "AVAILABLE" : "EXPIRED";
                if (jdbc.update("UPDATE morrow_marketing_coupon_reservation SET status='RETURNED' WHERE reservation_id=? AND user_id=? AND payment_group_id=? AND status='USED'", reservationId, userId, group) != 1)
                    throw ApiV1Exception.rejected("VERSION_CONFLICT");
                if (jdbc.update("UPDATE morrow_marketing_coupon_instance SET status=?,reserved_trade_id=NULL,used_at=NULL,version=version+1 WHERE coupon_instance_id=? AND user_id=? AND status='USED' AND reserved_trade_id=?", next, instanceId, userId, group) != 1)
                    throw ApiV1Exception.rejected("VERSION_CONFLICT");
                String event = "coupon-return-" + digest(group + "|" + instanceId);
                jdbc.update("INSERT INTO morrow_marketing_coupon_ledger(event_key,coupon_instance_id,user_id,entry_type,payment_group_id) VALUES(?,?,?,'RETURN',?)", event, instanceId, userId, group);
                if ("EXPIRED".equals(next)) jdbc.update("INSERT INTO morrow_marketing_coupon_ledger(event_key,coupon_instance_id,user_id,entry_type,payment_group_id) VALUES(?,?,?,'EXPIRE',?)", event + "-expired", instanceId, userId, group);
                jdbc.update("UPDATE morrow_marketing_coupon_refund_state SET returned_at=UTC_TIMESTAMP(3) WHERE reservation_id=? AND returned_at IS NULL", reservationId);
                returned = true;
                returnedCount++;
                returnedCouponIds.add(Long.toString(instanceId));
            }
            if (jdbc.update("UPDATE morrow_marketing_coupon_refund_state SET refunded_covered_goods_fee=?,all_covered_items_refunded=? WHERE reservation_id=?", cumulativeFee, fullyRefunded, reservationId) != 1)
                throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
            Map<String,Object> result = new LinkedHashMap<>();
            result.put("couponInstanceId", Long.toString(instanceId));
            result.put("originalCoveredGoodsFee", item.originalCoveredGoodsFee());
            result.put("cumulativeRefundedCoveredGoodsFee", cumulativeFee);
            result.put("allCoveredItemsRefunded", fullyRefunded);
            result.put("status", returned ? "RETURNED" : "USED");
            results.add(result);
        }
        Map<String,Object> response = new LinkedHashMap<>();
        response.put("status", reservations.isEmpty() ? "NOT_REQUIRED" : "SUCCEEDED");
        response.put("businessKey", request.businessKey()); response.put("refundId", request.refundId());
        response.put("paymentGroupId", group); response.put("returnedCount", returnedCount);
        response.put("returnedCouponIds", returnedCouponIds);
        response.put("coupons", results);
        String responseJson = writeJson(response);
        jdbc.update("INSERT INTO morrow_marketing_coupon_refund_operation(business_key,refund_id,user_id,payment_group_id,request_digest,response_json) VALUES(?,?,?,?,?,CAST(? AS JSON))", request.businessKey(), request.refundId(), userId, group, requestDigest, responseJson);
        return parseJsonMap(responseJson);
    }

    @Transactional(readOnly=true)
    public Map<String,Object> queryRefundResult(long userId, String businessKey) {
        requireUser(userId); requireRefundKey(businessKey, "businessKey", 128);
        List<Map<String,Object>> rows = jdbc.queryForList("SELECT response_json FROM morrow_marketing_coupon_refund_operation WHERE business_key=? AND user_id=?", businessKey, userId);
        return rows.isEmpty() ? Map.of("status", "NOT_FOUND", "businessKey", businessKey) : parseJsonMap(rows.get(0).get("response_json"));
    }

    private List<MarketingCouponRefundCoverageDTO> validateRefund(MarketingCouponRefundRequest request) {
        if (request == null || request.userId() == null || request.userId() <= 0 || request.coupons() == null || request.coupons().size() > 101)
            throw ApiV1Exception.fieldError("VALIDATION_FAILED", "body", "返券参数不完整");
        requireRefundKey(request.businessKey(), "businessKey", 128);
        requireRefundKey(request.refundId(), "refundId", 100);
        if (request.paymentGroupId() == null || !request.paymentGroupId().matches("[A-Za-z0-9_-]{1,100}"))
            throw ApiV1Exception.fieldError("VALIDATION_FAILED", "paymentGroupId", "支付组参数无效");
        TreeMap<Long,MarketingCouponRefundCoverageDTO> ordered = new TreeMap<>();
        for (MarketingCouponRefundCoverageDTO item : request.coupons()) {
            if (item == null || item.originalCoveredGoodsFee() == null || item.originalCoveredGoodsFee() <= 0 || item.originalCoveredGoodsFee() > 100_000_000_000_000L
                    || item.cumulativeRefundedCoveredGoodsFee() == null || item.cumulativeRefundedCoveredGoodsFee() < 0
                    || item.cumulativeRefundedCoveredGoodsFee() > item.originalCoveredGoodsFee() || item.allCoveredItemsRefunded() == null
                    || item.allCoveredItemsRefunded() && !item.cumulativeRefundedCoveredGoodsFee().equals(item.originalCoveredGoodsFee()))
                throw ApiV1Exception.fieldError("VALIDATION_FAILED", "coupons", "券退款累计覆盖事实无效");
            if (ordered.putIfAbsent(parseId(item.couponInstanceId(), "couponInstanceId"), item) != null)
                throw ApiV1Exception.fieldError("VALIDATION_FAILED", "coupons", "券实例不能重复");
        }
        return List.copyOf(ordered.values());
    }

    private static void requireRefundKey(String value, String field, int max) {
        if (value == null || !value.matches("[A-Za-z0-9_:-]{1," + max + "}"))
            throw ApiV1Exception.fieldError("VALIDATION_FAILED", field, "业务标识格式无效");
    }

    private static boolean booleanValue(Object value) {
        return Boolean.TRUE.equals(value) || value instanceof Number number && number.longValue() != 0 || "true".equalsIgnoreCase(Objects.toString(value));
    }

    private Map<String,Object> settleReservations(long userId,String group,String eventKey,boolean paid){
        requireUser(userId);
        if(group==null||!group.matches("[A-Za-z0-9_-]{1,100}")||eventKey==null||!eventKey.matches("[A-Za-z0-9_-]{1,128}"))throw ApiV1Exception.fieldError("VALIDATION_FAILED","eventKey","支付结算事件键无效");
        jdbc.queryForList("SELECT business_key FROM morrow_marketing_idempotent_operation WHERE business_key=? FOR UPDATE",reservationIntentKey(userId,group));
        List<Map<String,Object>> rows=jdbc.queryForList("SELECT reservation_id,coupon_instance_id,status AS reservation_status FROM morrow_marketing_coupon_reservation WHERE user_id=? AND payment_group_id=? ORDER BY coupon_instance_id FOR UPDATE",userId,group);
        if(rows.isEmpty())return Map.of("status","NOT_FOUND","count",0);
        int changed=0;
        for(Map<String,Object> row:rows){long reservationId=number(row.get("reservation_id")),instanceId=number(row.get("coupon_instance_id"));String status=Objects.toString(row.get("reservation_status"));
            // A refunded reservation still proves that its original payment was
            // consumed; late payment redelivery cannot touch a later use of it.
            if(paid&&Set.of("USED","RETURNED").contains(status)||!paid&&Set.of("RELEASED","TRANSFERRED").contains(status))continue;
            if(!"RESERVED".equals(status))throw ApiV1Exception.rejected("VERSION_CONFLICT");
            Map<String,Object> instance=loadInstance(instanceId,userId,true);
            if(!"RESERVED".equals(instance.get("status"))||!group.equals(instance.get("reserved_trade_id")))throw ApiV1Exception.rejected("VERSION_CONFLICT");
            String next=paid?"USED":toInstant(snapshot(instance).get("expiresAt")).isAfter(Instant.now())?"AVAILABLE":"EXPIRED";
            if(jdbc.update("UPDATE morrow_marketing_coupon_reservation SET status=? WHERE reservation_id=? AND status='RESERVED'",paid?"USED":"RELEASED",reservationId)!=1)throw ApiV1Exception.rejected("VERSION_CONFLICT");
            int updated=paid?jdbc.update("UPDATE morrow_marketing_coupon_instance SET status='USED',used_at=UTC_TIMESTAMP(3),version=version+1 WHERE coupon_instance_id=? AND user_id=? AND status='RESERVED' AND reserved_trade_id=?",instanceId,userId,group)
                    :jdbc.update("UPDATE morrow_marketing_coupon_instance SET status=?,reserved_trade_id=NULL,version=version+1 WHERE coupon_instance_id=? AND user_id=? AND status='RESERVED' AND reserved_trade_id=?",next,instanceId,userId,group);
            if(updated!=1)throw ApiV1Exception.rejected("VERSION_CONFLICT");
            jdbc.update("INSERT INTO morrow_marketing_coupon_ledger(event_key,coupon_instance_id,user_id,entry_type,payment_group_id) VALUES(?,?,?,?,?)",(paid?"coupon-use-":"coupon-release-")+group+"-"+instanceId,instanceId,userId,paid?"USE":"EXPIRED".equals(next)?"EXPIRE":"RELEASE",group);
            changed++;
        }
        return Map.of("status",paid?"USED":"RELEASED","count",changed);
    }

    private Map<String,Object> loadInstance(long id,long userId,boolean lock){List<Map<String,Object>> rows=jdbc.queryForList("SELECT coupon_instance_id,coupon_id,user_id,coupon_snapshot_json,status,reserved_trade_id,used_at FROM morrow_marketing_coupon_instance WHERE coupon_instance_id=? AND user_id=?"+(lock?" FOR UPDATE":""),id,userId);if(rows.isEmpty())throw ApiV1Exception.rejected("NOT_FOUND");return rows.get(0);}
    private Map<String,Object> loadAvailableInstance(long id,long userId){Map<String,Object> row=loadInstance(id,userId,false);boolean held=replacementSource.get()!=null&&"RESERVED".equals(row.get("status"))&&replacementSource.get().equals(row.get("reserved_trade_id"));if(held)return row;if(!"AVAILABLE".equals(row.get("status")))throw ApiV1Exception.rejected("COUPON_UNAVAILABLE");Map<String,Object> snapshot=snapshot(row);Instant now=Instant.now();if(toInstant(snapshot.get("startsAt")).isAfter(now)||!toInstant(snapshot.get("expiresAt")).isAfter(now))throw ApiV1Exception.rejected("COUPON_UNAVAILABLE");return row;}
    private Map<String,Object> snapshot(Map<String,Object> instance){try{return json.readValue(instance.get("coupon_snapshot_json").toString(),new TypeReference<Map<String,Object>>(){});}catch(Exception e){throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");}}
    private long eligibleTotal(List<MarketingCouponLine> lines,List<Integer> indexes,Map<String,Object> coupon,Map<Integer,Long> discounts,boolean afterShop){long sum=0;for(int i:indexes){MarketingCouponLine l=lines.get(i);if(isEligible(coupon,l.spuId()))sum=Math.addExact(sum,Math.max(0,l.goodsFee()-(afterShop?discounts.getOrDefault(i,0L):0L)));}return sum;}
    private void allocateLineDiscount(long amount,List<MarketingCouponLine> lines,List<Integer> indexes,Map<String,Object> coupon,Map<Integer,Long> discounts,boolean afterShop){
        Map<Integer,Long> allocation=MarketingCouponAllocationPolicy.allocate(amount,lines,indexes,
                spuId->isEligible(coupon,spuId),discounts,afterShop);
        allocation.forEach((index,fee)->discounts.merge(index,fee,Math::addExact));
    }
    private boolean isEligible(Map<String,Object> coupon,long spuId){Object raw=coupon.get("eligibleSpuIds");if(!(raw instanceof List<?> ids)||ids.isEmpty())return true;return ids.contains(Long.toString(spuId));}
    private List<Integer> allIndexes(int count){List<Integer> a=new ArrayList<>();for(int i=0;i<count;i++)a.add(i);return a;}
    private Map<String,Object> instanceForQuote(Map<String,Object> coupon,String id,String scope){Map<String,Object> c=new LinkedHashMap<>(coupon);c.put("couponInstanceId",id);c.put("scope",scope);return c;}
    private Map<String,Object> runOperation(String action,String scope,Long shopId,long resourceId,long actor,String key,Map<String,Object> request,Map<String,Object> response,Runnable mutation){
        String business=operationKey(action,scope,shopId,resourceId,actor,key);String digest=digest(canonicalJson(request));
        List<Map<String,Object>> old=jdbc.queryForList("SELECT request_digest,response_json FROM morrow_marketing_idempotent_operation WHERE business_key=? FOR UPDATE",business);
        if(!old.isEmpty()){if(!digest.equals(old.get(0).get("request_digest")))throw ApiV1Exception.rejected("IDEMPOTENCY_CONFLICT");return parseJsonMap(old.get(0).get("response_json"));}
        mutation.run();jdbc.update("INSERT INTO morrow_marketing_idempotent_operation(business_key,request_digest,action,resource_id,actor_id,request_json,response_json) VALUES(?,?,?,?,?,CAST(? AS JSON),CAST(? AS JSON))",business,digest,action,resourceId,actor,writeJson(request),writeJson(response));return response;
    }
    private Map<String,Object> operationReplay(String action,String scope,Long shopId,long id,long actor,String key,Map<String,Object> request){String business=operationKey(action,scope,shopId,id,actor,key);List<Map<String,Object>> rows=jdbc.queryForList("SELECT request_digest,response_json FROM morrow_marketing_idempotent_operation WHERE business_key=? FOR UPDATE",business);if(rows.isEmpty())return null;if(!digest(canonicalJson(request)).equals(rows.get(0).get("request_digest")))throw ApiV1Exception.rejected("IDEMPOTENCY_CONFLICT");return parseJsonMap(rows.get(0).get("response_json"));}
    private String operationKey(String action,String scope,Long shopId,long id,long actor,String key){return "coupon-op-"+digest(action+"|"+scope+"|"+Objects.toString(shopId,"0")+"|"+id+"|"+actor+"|"+key);}
    private String reservationIntentKey(long userId,String group){return "coupon-reserve-"+digest(userId+"|"+group);}
    private void lockIntent(String business,String action,long resourceId,long actor,Object request){
        String requestJson=canonicalJson(request);
        String hash=digest(requestJson);
        jdbc.update("INSERT IGNORE INTO morrow_marketing_idempotent_operation(business_key,request_digest,action,resource_id,actor_id,request_json,response_json) VALUES(?,?,?,?,?,CAST(? AS JSON),CAST(? AS JSON))",business,hash,action,resourceId,actor,requestJson,"{}");
        List<Map<String,Object>> rows=jdbc.queryForList("SELECT request_digest FROM morrow_marketing_idempotent_operation WHERE business_key=? FOR UPDATE",business);
        if(rows.size()!=1)throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        if(!hash.equals(rows.get(0).get("request_digest")))throw ApiV1Exception.rejected("IDEMPOTENCY_CONFLICT");
    }
    private String canonicalJson(Object request){try{return json.writer().with(com.fasterxml.jackson.databind.SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS).writeValueAsString(request);}catch(Exception e){throw ApiV1Exception.rejected("VALIDATION_FAILED");}}
    private Map<String,Object> parseJsonMap(Object raw){try{return json.readValue(raw.toString(),new TypeReference<Map<String,Object>>(){});}catch(Exception e){throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");}}
    private Map<String,Object> ownedCoupon(String scope,Long shopId,long id,boolean lock){
        String sql="SELECT * FROM morrow_marketing_coupon WHERE coupon_id=? AND owner_scope=? AND ((?=0 AND shop_id IS NULL) OR shop_id=?)"+(lock?" FOR UPDATE":"");
        List<Map<String,Object>> rows=jdbc.queryForList(sql,id,scope,shopId==null?0L:shopId,shopId==null?0L:shopId);if(rows.isEmpty())throw ApiV1Exception.rejected("NOT_FOUND");return rows.get(0);
    }
    private Map<String,Object> ownedCouponAny(long id,boolean lock){String sql="SELECT * FROM morrow_marketing_coupon WHERE coupon_id=?"+(lock?" FOR UPDATE":"");List<Map<String,Object>> rows=jdbc.queryForList(sql,id);if(rows.isEmpty())throw ApiV1Exception.rejected("NOT_FOUND");return rows.get(0);}
    private void expireAvailableInstances(long userId){var candidates=jdbc.queryForList("SELECT coupon_id FROM morrow_marketing_coupon_instance WHERE user_id=? AND status='AVAILABLE' ORDER BY coupon_id,coupon_instance_id FOR UPDATE",userId);for(long coupon:candidates.stream().map(row->number(row.get("coupon_id"))).distinct().sorted().toList())jdbc.queryForList("SELECT coupon_id FROM morrow_marketing_coupon WHERE coupon_id=? FOR UPDATE",coupon);List<Map<String,Object>> rows=jdbc.queryForList("SELECT i.coupon_instance_id FROM morrow_marketing_coupon_instance i JOIN morrow_marketing_coupon c ON c.coupon_id=i.coupon_id WHERE i.user_id=? AND i.status='AVAILABLE' AND c.expires_at<=UTC_TIMESTAMP(3) ORDER BY i.coupon_instance_id",userId);for(Map<String,Object> row:rows){long id=number(row.get("coupon_instance_id"));if(jdbc.update("UPDATE morrow_marketing_coupon_instance SET status='EXPIRED',version=version+1 WHERE coupon_instance_id=? AND status='AVAILABLE'",id)==1)jdbc.update("INSERT IGNORE INTO morrow_marketing_coupon_ledger(event_key,coupon_instance_id,user_id,entry_type) VALUES(?,?,?,'EXPIRE')","coupon-expire-"+id,id,userId);}}
    private Map<String,Object> couponProjection(Map<String,Object> row){Map<String,Object> out=new LinkedHashMap<>();out.put("couponId",text(row.get("coupon_id")));out.put("name",row.get("name"));out.put("scope",row.get("owner_scope"));out.put("shopId",row.get("shop_id")==null?null:text(row.get("shop_id")));out.put("thresholdFee",number(row.get("threshold_fee")));out.put("discountFee",number(row.get("discount_fee")));out.put("startsAt",UTC.format(toInstant(row.get("starts_at"))));out.put("expiresAt",UTC.format(toInstant(row.get("expires_at"))));long total=number(row.get("total_quantity")),claimed=number(row.get("claimed_quantity"));out.put("remainingQuantity",Math.max(0,total-claimed));out.put("perUserLimit",number(row.get("per_user_limit")));out.put("eligibleSpuIds",readSpus(row.get("eligible_spu_ids_json")));out.put("claimedCount",claimed);out.put("status",publishedStatus(toInstant(row.get("starts_at")),toInstant(row.get("expires_at")),Objects.toString(row.get("status"))));out.put("version",number(row.get("version")));return out;}
    private Map<String,Object> mineProjection(Map<String,Object> row,long instanceId){Map<String,Object> out=new LinkedHashMap<>();try{out.putAll(json.readValue(row.get("coupon_snapshot_json").toString(),new TypeReference<Map<String,Object>>(){}));}catch(Exception e){throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");}out.put("couponInstanceId",Long.toString(instanceId));out.put("instanceStatus",row.get("status"));out.put("unavailableReason","EXPIRED".equals(row.get("status"))?"优惠券已过期":null);out.put("reservedTradeId",row.get("reserved_trade_id"));out.put("usedAt",row.get("used_at")==null?null:UTC.format(toInstant(row.get("used_at"))));return out;}
    private long findInstanceId(long userId,String key){return Objects.requireNonNull(jdbc.queryForObject("SELECT coupon_instance_id FROM morrow_marketing_coupon_instance WHERE user_id=? AND claim_idempotency_key=?",Long.class,userId,key));}
    private CouponInput readWrite(JsonNode body,boolean update,String scope){if(body==null||!body.isObject())throw ApiV1Exception.fieldError("VALIDATION_FAILED","body","必须为JSON对象");Set<String> fields=new HashSet<>(WRITE_FIELDS);if(update)fields.addAll(Set.of("couponId","version"));body.fieldNames().forEachRemaining(k->{if(!fields.contains(k))throw ApiV1Exception.fieldError("VALIDATION_FAILED",k,"不支持此字段");});for(String f:WRITE_FIELDS)if(!body.has(f))throw ApiV1Exception.fieldError("VALIDATION_FAILED",f,"字段必填");String name=string(body,"name",1,100);String actualScope=string(body,"scope",1,12);if(!scope.equals(actualScope))throw ApiV1Exception.fieldError("VALIDATION_FAILED","scope","券范围与当前管理站点不一致");long threshold=integer(body,"thresholdFee",0,1_000_000_000_000L),discount=integer(body,"discountFee",1,1_000_000_000_000L),quantity=integer(body,"totalQuantity",1,Integer.MAX_VALUE),limit=integer(body,"perUserLimit",1,100);Instant start=time(body,"startsAt"),end=time(body,"expiresAt");if(!end.isAfter(start))throw ApiV1Exception.fieldError("VALIDATION_FAILED","expiresAt","必须晚于startsAt");JsonNode ids=body.get("eligibleSpuIds");if(!ids.isArray()||ids.size()>1000)throw ApiV1Exception.fieldError("VALIDATION_FAILED","eligibleSpuIds","必须为不超过1000项的数组");List<String> spus=new ArrayList<>();Set<String> unique=new HashSet<>();for(JsonNode id:ids){if(!id.isTextual())throw ApiV1Exception.fieldError("VALIDATION_FAILED","eligibleSpuIds","商品ID必须为十进制字符串");String value=id.textValue();parseId(value,"eligibleSpuIds");if(!unique.add(value))throw ApiV1Exception.fieldError("VALIDATION_FAILED","eligibleSpuIds","商品ID不能重复");spus.add(value);}long id=update?parseId(string(body,"couponId",1,19),"couponId"):0;long version=update?integer(body,"version",1,Integer.MAX_VALUE):0;return new CouponInput(name,threshold,discount,Math.toIntExact(quantity),Math.toIntExact(limit),start,end,List.copyOf(spus),id,version);}
    private String publishedStatus(Instant start,Instant end){return publishedStatus(start,end,"ACTIVE");}
    private String publishedStatus(Instant start,Instant end,String stored){if("DISABLED".equals(stored)||"DRAFT".equals(stored))return stored;Instant now=Instant.now();if(!now.isBefore(end))return "ENDED";if(now.isBefore(start))return "SCHEDULED";return "ACTIVE";}
    private List<String> readSpus(Object raw){try{return json.readValue(raw.toString(),new TypeReference<List<String>>(){});}catch(Exception e){throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");}}
    private long nextId(String key){ServerResponseEntity<Long> r=leaf.getSegmentId(key);if(r==null||!r.isSuccess()||r.getData()==null||r.getData()<=0)throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");return r.getData();}
    private static Map<String,Object> pageProjection(List<Map<String,Object>> list,long total,int page,int size){Map<String,Object> m=new LinkedHashMap<>();m.put("list",list);m.put("total",total);m.put("pages",total==0?0:(total+size-1)/size);m.put("pageNum",page);m.put("pageSize",size);return m;}
    private static void pageBounds(int p,int s){if(p<1||p>500)throw ApiV1Exception.fieldError("VALIDATION_FAILED","pageNum","必须在1到500之间");if(s<1||s>100)throw ApiV1Exception.fieldError("VALIDATION_FAILED","pageSize","必须在1到100之间");}
    private static void requireKey(String k){if(k==null||!KEY.matcher(k).matches())throw ApiV1Exception.fieldError("VALIDATION_FAILED","Idempotency-Key","幂等键格式无效");}
    private static void requireVersion(long version){if(version<1||version>=Integer.MAX_VALUE)throw ApiV1Exception.fieldError("VALIDATION_FAILED","version","版本必须为可递增正整数");}
    private static void requireUser(long userId){if(userId<=0)throw ApiV1Exception.fieldError("VALIDATION_FAILED","userId","用户ID无效");}
    private static long parseId(String s,String f){try{if(s==null||!ID.matcher(s).matches())throw new NumberFormatException();return Long.parseLong(s);}catch(RuntimeException e){throw ApiV1Exception.fieldError("VALIDATION_FAILED",f,"必须为Long范围内正十进制字符串");}}
    private static String string(JsonNode n,String f,int min,int max){JsonNode v=n.get(f);if(v==null||!v.isTextual())throw ApiV1Exception.fieldError("VALIDATION_FAILED",f,"必须为字符串");String s=v.textValue().trim();int l=s.codePointCount(0,s.length());if(l<min||l>max||s.chars().anyMatch(Character::isISOControl))throw ApiV1Exception.fieldError("VALIDATION_FAILED",f,"长度或字符无效");return s;}
    private static long integer(JsonNode n,String f,long min,long max){JsonNode v=n.get(f);if(v==null||!v.isIntegralNumber()||!v.canConvertToLong()||v.longValue()<min||v.longValue()>max)throw ApiV1Exception.fieldError("VALIDATION_FAILED",f,"必须为范围内整数");return v.longValue();}
    private static Instant time(JsonNode n,String f){String s=string(n,f,1,35);try{return OffsetDateTime.parse(s).toInstant();}catch(RuntimeException e){try{return Instant.parse(s);}catch(RuntimeException ex){throw ApiV1Exception.fieldError("VALIDATION_FAILED",f,"必须为UTC ISO8601时间");}}}
    private static String writeJson(Object value){try{return new ObjectMapper().writeValueAsString(value);}catch(Exception e){throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");}}
    private static String digest(String value){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));}catch(Exception e){throw new IllegalStateException(e);}}
    private static long number(Object v){return v instanceof Number n?n.longValue():Long.parseLong(v.toString());}
    private static String text(Object v){return v.toString();}
    /** MySQL DATETIME is stored as UTC without an offset. Connector/J may expose
     * it as LocalDateTime, whereas H2 and other JDBC paths expose Timestamp. */
    static Instant toInstant(Object value) {
        Objects.requireNonNull(value, "Persisted coupon time is missing");
        if (value instanceof Instant instant) return instant;
        if (value instanceof LocalDateTime local) return local.toInstant(ZoneOffset.UTC);
        if (value instanceof OffsetDateTime offset) return offset.toInstant();
        // This helper reads DATETIME wall-clock values, not SQL TIMESTAMP instants.
        if (value instanceof java.sql.Timestamp timestamp) return timestamp.toLocalDateTime().toInstant(ZoneOffset.UTC);
        // java.sql.Date overrides Date.toInstant() with UnsupportedOperationException.
        if (value instanceof java.sql.Date date) return date.toLocalDate().atStartOfDay().toInstant(ZoneOffset.UTC);
        if (value instanceof java.util.Date date) return date.toInstant();
        String text = value.toString().replace(' ', 'T');
        try { return OffsetDateTime.parse(text).toInstant(); }
        catch (DateTimeParseException noOffset) {
            return LocalDateTime.parse(text).toInstant(ZoneOffset.UTC);
        }
    }
    private record CouponInput(String name,long threshold,long discount,int totalQuantity,int limit,Instant startsAt,Instant expiresAt,List<String> spus,long id,long version){}
}
