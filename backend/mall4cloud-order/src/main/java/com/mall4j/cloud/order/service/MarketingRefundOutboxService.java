package com.mall4j.cloud.order.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.api.multishop.dto.MarketingCouponRefundCoverageDTO;
import com.mall4j.cloud.api.multishop.dto.MarketingCouponRefundQueryRequest;
import com.mall4j.cloud.api.multishop.dto.MarketingCouponRefundRequest;
import com.mall4j.cloud.api.multishop.feign.CouponFeignClient;
import com.mall4j.cloud.api.order.vo.MarketingRefundResultVO;
import com.mall4j.cloud.api.user.dto.PointsRefundLineDTO;
import com.mall4j.cloud.api.user.dto.PointsRefundQueryRequest;
import com.mall4j.cloud.api.user.dto.PointsRefundRequest;
import com.mall4j.cloud.api.user.feign.PointsFeignClient;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.order.model.AftersaleRefundAuthorization;
import io.seata.core.context.RootContext;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.*;

/** A committed cash refund and its immutable rights intention survive independent service failures. */
@Service
public class MarketingRefundOutboxService {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final PointsFeignClient points;
    private final CouponFeignClient coupons;
    @Autowired private ApplicationEventPublisher events;

    public record CompensationReady() {}

    public MarketingRefundOutboxService(JdbcTemplate jdbc, ObjectMapper json, PointsFeignClient points, CouponFeignClient coupons) {
        this.jdbc=jdbc; this.json=json; this.points=points; this.coupons=coupons;
    }

    @Transactional(rollbackFor=Exception.class)
    public void beginPaid(long userId,String group,long paidGoods) {
        validateLines(groupLines(userId,group),userId,paidGoods);
        jdbc.update("INSERT IGNORE INTO order_marketing_paid_state(payment_group_id,user_id,original_paid_goods_fee) VALUES(?,?,?)",group,userId,paidGoods);
        Map<String,Object> row=paidState(group,userId,true);
        if(number(row,"original_paid_goods_fee")!=paidGoods) throw rejected();
    }

    @Transactional(rollbackFor=Exception.class)
    public void completePaid(long userId,String group) {
        paidState(group,userId,true);
        if(jdbc.update("UPDATE order_marketing_paid_state SET status='READY' WHERE payment_group_id=? AND user_id=?",group,userId)!=1) throw rejected();
    }

    /** Does not consult the feature flag: existing liabilities must still recover after a switch is disabled. */
    public boolean hasPaidMarketing(long userId,String group) {
        return !jdbc.queryForList("SELECT user_id FROM order_marketing_paid_state WHERE payment_group_id=? AND user_id=?",group,userId).isEmpty();
    }

    public boolean requiresPaidSettlement(List<Long> orderIds) {
        if(orderIds==null||orderIds.isEmpty())return false;
        String marks=String.join(",",Collections.nCopies(orderIds.size(),"?"));
        List<Object> parameters=new ArrayList<>(orderIds);parameters.addAll(orderIds);
        Long count=jdbc.queryForObject("SELECT (SELECT COUNT(*) FROM effective_order_item_marketing_allocation WHERE order_id IN ("+marks+") AND (points_fee>0 OR shop_coupon_fee>0 OR platform_coupon_fee>0)) + (SELECT COUNT(*) FROM order_marketing_paid_state s JOIN checkout_payment_group_order g ON g.payment_group_id=s.payment_group_id WHERE g.active=1 AND g.order_id IN ("+marks+"))",Long.class,parameters.toArray());
        return count!=null&&count>0;
    }

    public void requireRefundSnapshot(long userId,String group,long orderId,String quoteId) {
        Map<String,Object> paid=paidState(group,userId,false);
        if(!"READY".equals(paid.get("status")))throw rejected();
        List<Map<String,Object>> rows=groupLines(userId,group);
        validateLines(rows,userId,number(paid,"original_paid_goods_fee"));
        if(rows.stream().noneMatch(r->number(r,"order_id")==orderId && Objects.equals(r.get("quote_id"),quoteId)))throw rejected();
    }

    @Transactional(propagation=Propagation.MANDATORY,rollbackFor=Exception.class)
    public void enqueue(AftersaleRefundAuthorization auth,String refundId) {
        String group=auth.getPaymentGroupId();long userId=auth.getUserId();
        // Ordinary cash orders keep their existing path and never depend on new rights RPCs.
        if(!hasPaidMarketing(userId,group))return;
        Map<String,Object> paid=paidState(group,userId,true);
        String key="marketing-refund-"+refundId;
        List<Map<String,Object>> existing=jdbc.queryForList("SELECT user_id,payment_group_id FROM order_marketing_refund_outbox WHERE refund_id=?",refundId);
        if(!existing.isEmpty()) {
            if(number(existing.get(0),"user_id")!=userId||!group.equals(existing.get(0).get("payment_group_id")))throw rejected();
            return;
        }
        List<Map<String,Object>> lines=groupLines(userId,group);
        long originalCash=number(paid,"original_paid_goods_fee");validateLines(lines,userId,originalCash);
        List<PointsRefundLineDTO> pointLines=new ArrayList<>();
        Map<String,Coverage> coverage=new TreeMap<>();long returnedCash=0;
        for(Map<String,Object> line:lines) {
            long quantity=number(line,"quantity"),refundedQuantity=number(line,"refunded_quantity");
            long cash=number(line,"paid_goods_fee"),refundedCash=number(line,"refunded_cash_fee");
            if(refundedQuantity<0||refundedQuantity>quantity||refundedCash<0||refundedCash>cash)throw rejected();
            returnedCash=Math.addExact(returnedCash,refundedCash);
            long originalPoints=Math.addExact(number(line,"points_fee"),number(line,"exchange_points"));
            if(originalPoints>0)pointLines.add(new PointsRefundLineDTO(Long.toString(number(line,"order_item_id")),
                    refundedQuantity==0?0:ConsumerAftersaleService.feeForUnitRange(originalPoints,Math.toIntExact(quantity),0,Math.toIntExact(refundedQuantity))));
            // Coverage includes zero-cent allocations too; every originally covered line must be fully refunded.
            for(String column:List.of("shop_coupon_instance_id","platform_coupon_instance_id")) {
                Object id=line.get(column);if(id==null)continue;
                Coverage c=coverage.computeIfAbsent(id.toString(),unused->new Coverage());
                long goods=number(line,"goods_fee");c.original=Math.addExact(c.original,goods);
                long refundedGoods=refundedQuantity==0?0:ConsumerAftersaleService.feeForUnitRange(goods,Math.toIntExact(quantity),0,Math.toIntExact(refundedQuantity));
                c.refunded=Math.addExact(c.refunded,refundedGoods);
                c.complete&=refundedQuantity==quantity&&refundedCash==cash;
            }
        }
        List<MarketingCouponRefundCoverageDTO> couponLines=coverage.entrySet().stream()
                .map(e->new MarketingCouponRefundCoverageDTO(e.getKey(),e.getValue().original,e.getValue().refunded,e.getValue().complete)).toList();
        Payload body=new Payload(new PointsRefundRequest(userId,key,refundId,group,List.copyOf(pointLines),originalCash,returnedCash),
                new MarketingCouponRefundRequest(userId,key,refundId,group,couponLines));
        if (jdbc.update("INSERT INTO order_marketing_refund_outbox(business_key,refund_id,payment_group_id,user_id,payload_json) VALUES(?,?,?,?,?)",
                key,refundId,group,userId,write(body)) != 1) throw rejected();
        if (events != null && !RootContext.inGlobalTransaction()) events.publishEvent(new CompensationReady());
    }

    @Transactional(readOnly=true)
    public List<Long> dueIds() {
        // A deferred refund must not fill every page with its own blocked successors.
        return jdbc.queryForList("""
                SELECT o.outbox_id FROM order_marketing_refund_outbox o
                WHERE o.status IN ('PENDING','UNKNOWN') AND o.next_attempt_at<=UTC_TIMESTAMP(3)
                  AND NOT EXISTS (SELECT 1 FROM order_marketing_refund_outbox prior_row
                      WHERE prior_row.payment_group_id=o.payment_group_id
                        AND prior_row.outbox_id<o.outbox_id AND prior_row.status<>'SENT')
                ORDER BY o.outbox_id LIMIT 50
                """,Long.class);
    }

    /**
     * Rebuilds an omitted rights intention only from an aftersale already committed as completed
     * with a trusted successful refund event (or the internal zero-cash settlement event). This
     * closes the race where the refund completed before its paid-marketing marker became READY,
     * and also repairs old missing outbox rows without creating another cash refund.
     */
    @Transactional(rollbackFor=Exception.class)
    public int recoverOneMissingCompletedRefund() {
        List<Map<String,Object>> rows=jdbc.queryForList("""
                SELECT a.refund_id AS refund_id,r.user_id AS user_id,r.payment_group_id AS payment_group_id
                FROM order_aftersale_refund_authorization r
                JOIN order_aftersale a ON a.aftersale_id=r.aftersale_id
                  AND a.order_id=r.order_id AND a.user_id=r.user_id AND a.shop_id=r.shop_id
                  AND a.refund_authorization_id=r.authorization_id
                JOIN order_marketing_paid_state p ON p.payment_group_id=r.payment_group_id
                  AND p.user_id=r.user_id AND p.status='READY'
                WHERE a.status='COMPLETED' AND a.refund_id IS NOT NULL
                  AND (EXISTS(SELECT 1 FROM order_aftersale_refund_result_event e
                        WHERE e.authorization_id=r.authorization_id AND e.refund_id=a.refund_id AND e.status='SUCCEEDED')
                    OR (r.amount_fee=0 AND a.refund_id=CONCAT('zero-',r.authorization_id)
                        AND EXISTS(SELECT 1 FROM order_aftersale_event e
                          WHERE e.aftersale_id=a.aftersale_id AND e.code='ZERO_RIGHTS_SETTLED' AND e.actor_type='SYSTEM')))
                  AND NOT EXISTS(SELECT 1 FROM order_marketing_refund_outbox o WHERE o.refund_id=a.refund_id)
                ORDER BY r.authorized_at,r.authorization_id LIMIT 1
                """);
        if(rows.isEmpty())return 0;
        Map<String,Object> row=rows.get(0);
        AftersaleRefundAuthorization auth=new AftersaleRefundAuthorization();
        auth.setPaymentGroupId(Objects.toString(row.get("payment_group_id"),null));
        auth.setUserId(number(row,"user_id"));
        enqueue(auth,Objects.toString(row.get("refund_id"),null));
        return 1;
    }

    public List<String> pendingPaidGroups() {
        return jdbc.queryForList("SELECT payment_group_id FROM order_marketing_paid_state WHERE status='PENDING' ORDER BY created_at LIMIT 20",String.class);
    }

    public List<Long> orderIds(String group) {
        return jdbc.queryForList("SELECT order_id FROM checkout_payment_group_order WHERE payment_group_id=? AND active=1 ORDER BY order_id",Long.class,group);
    }

    public PaidRights paidRights(long userId,String group) {
        List<Map<String,Object>> rows=groupLines(userId,group);long total=0;Set<String> ids=new HashSet<>();
        for(Map<String,Object> row:rows){total=Math.addExact(total,number(row,"points_fee"));
            for(String field:List.of("shop_coupon_instance_id","platform_coupon_instance_id"))if(row.get(field)!=null)ids.add(row.get(field).toString());}
        return new PaidRights(total,ids.size());
    }

    @Transactional(rollbackFor=Exception.class)
    public boolean dispatchOne(long id) {
        // All deliveries for a group use the same lock and preserve per-domain idempotent watermarks.
        List<Map<String,Object>> candidates=jdbc.queryForList("SELECT payment_group_id,user_id FROM order_marketing_refund_outbox WHERE outbox_id=?",id);
        if(candidates.isEmpty())return false;
        Map<String,Object> first=candidates.get(0);Map<String,Object> paid=paidState(first.get("payment_group_id").toString(),number(first,"user_id"),true);
        List<Long> earliest=jdbc.queryForList("SELECT outbox_id FROM order_marketing_refund_outbox WHERE payment_group_id=? AND status<>'SENT' ORDER BY outbox_id LIMIT 1",Long.class,first.get("payment_group_id"));
        if(earliest.isEmpty()||earliest.get(0)!=id)return false;
        // Another instance may already have deferred the row since the candidate scan.
        List<Map<String,Object>> rows=jdbc.queryForList("SELECT * FROM order_marketing_refund_outbox WHERE outbox_id=? AND status IN ('PENDING','UNKNOWN') AND next_attempt_at<=UTC_TIMESTAMP(3) FOR UPDATE",id);
        if(rows.isEmpty())return false;
        Map<String,Object> row=rows.get(0);
        if(!"READY".equals(paid.get("status"))){defer(id,"PAID_MARKETING_PENDING");return false;}
        try {
            Payload body=json.readValue(text(row.get("payload_json")),Payload.class);
            Map<String,Object> pointResult=confirmed(points.queryRefundResult(new PointsRefundQueryRequest(body.points.userId(),body.points.businessKey())));
            if(pointResult==null)pointResult=confirmed(points.applyRefund(body.points));
            if(pointResult==null){defer(id,"POINTS_RESULT_UNCONFIRMED");return false;}
            if(!Objects.equals(pointResult.get("businessKey"),body.points.businessKey())
                    ||!Objects.equals(pointResult.get("refundId"),body.points.refundId())
                    ||!Objects.equals(pointResult.get("paymentGroupId"),body.points.paymentGroupId())
                    ||!(pointResult.get("refundedPoints") instanceof Number rp)||rp.longValue()<0
                    ||!(pointResult.get("reversedRewardPoints") instanceof Number rr)||rr.longValue()<0)
                throw rejected();
            Map<String,Object> couponResult=confirmed(coupons.queryRefundResult(new MarketingCouponRefundQueryRequest(body.coupons.userId(),body.coupons.businessKey())));
            if(couponResult==null)couponResult=confirmed(coupons.applyRefund(body.coupons));
            if(couponResult==null){defer(id,"COUPON_RESULT_UNCONFIRMED");return false;}
            if(!Objects.equals(couponResult.get("businessKey"),body.coupons.businessKey())
                    ||!Objects.equals(couponResult.get("refundId"),body.coupons.refundId())
                    ||!Objects.equals(couponResult.get("paymentGroupId"),body.coupons.paymentGroupId())
                    ||!(couponResult.get("returnedCouponIds") instanceof List<?> returned)
                    ||new HashSet<>(returned).size()!=returned.size()
                    ||returned.stream().anyMatch(v->!(v instanceof String idValue)||body.coupons.coupons().stream().noneMatch(c->c.couponInstanceId().equals(idValue))))
                throw rejected();
            Map<String,Object> result=new LinkedHashMap<>();result.put("points",pointResult);result.put("coupons",couponResult);
            if(jdbc.update("UPDATE order_marketing_refund_outbox SET status='SENT',result_json=?,attempts=attempts+1,last_error_code=NULL WHERE outbox_id=?",write(result),id)!=1)throw rejected();
            return true;
        } catch(Exception error) {
            // Never persist raw Feign bodies, tokens, private URLs or channel credentials.
            defer(id,"RIGHTS_RESULT_UNKNOWN");
            return false;
        }
    }

    @Transactional(readOnly=true)
    public MarketingRefundResultVO result(String refundId,long userId) {
        List<Map<String,Object>> rows=jdbc.queryForList("SELECT status,result_json FROM order_marketing_refund_outbox WHERE refund_id=? AND user_id=?",refundId,userId);
        if(rows.isEmpty())return new MarketingRefundResultVO("PENDING",null,null,null);
        Map<String,Object> row=rows.get(0);
        if(!"SENT".equals(row.get("status")))return new MarketingRefundResultVO(row.get("status").toString(),null,null,null);
        try {
            var r=json.readTree(text(row.get("result_json")));var p=r.path("points");var c=r.path("coupons");
            List<String> returned=new ArrayList<>();c.path("returnedCouponIds").forEach(v->returned.add(v.asText()));
            return new MarketingRefundResultVO("COMPLETED",p.path("refundedPoints").asLong(),p.path("reversedRewardPoints").asLong(),List.copyOf(returned));
        }catch(Exception e){throw rejected();}
    }

    private List<Map<String,Object>> groupLines(long userId,String group) {
        return jdbc.queryForList("""
                SELECT m.*,oi.count AS quantity,ss.paid_goods_fee AS snapshot_paid_goods_fee,
                  ss.quote_id AS snapshot_quote_id,ss.source AS snapshot_source,ss.quantity AS snapshot_quantity,
                  ss.user_id AS snapshot_user_id,ss.shop_id AS snapshot_shop_id,ss.order_id AS snapshot_order_id,
                  COALESCE(r.quantity,0) AS refunded_quantity,COALESCE(r.fee,0) AS refunded_cash_fee,
                  COALESCE(x.points_used,0) AS exchange_points
                FROM checkout_payment_group_order pg
                JOIN order_item oi ON oi.order_id=pg.order_id AND oi.user_id=?
                LEFT JOIN effective_order_item_marketing_allocation m ON m.order_item_id=oi.order_item_id
                LEFT JOIN effective_order_item_settlement_snapshot ss ON ss.order_item_id=oi.order_item_id
                LEFT JOIN morrow_exchange_order x ON x.order_item_id=oi.order_item_id AND x.user_id=oi.user_id AND x.payment_group_id=pg.payment_group_id
                LEFT JOIN (SELECT order_item_id,SUM(quantity) AS quantity,SUM(refund_goods_fee) AS fee
                  FROM order_item_refund_ledger WHERE user_id=? AND status='SUCCEEDED' GROUP BY order_item_id) r
                  ON r.order_item_id=oi.order_item_id
                WHERE pg.payment_group_id=? AND pg.active=1 ORDER BY oi.order_item_id
                """,userId,userId,group);
    }

    private void validateLines(List<Map<String,Object>> rows,long userId,long originalCash) {
        if(rows.isEmpty())throw rejected();long total=0;
        for(Map<String,Object> row:rows) {
            if(row.get("order_item_id")==null||number(row,"user_id")!=userId||number(row,"quantity")<=0
                    ||row.get("quote_id")==null||row.get("snapshot_paid_goods_fee")==null
                    ||!Objects.equals(row.get("quote_id"),row.get("snapshot_quote_id"))
                    ||!OrderSettlementSources.trusted(row.get("snapshot_source") instanceof String source?source:null)
                    ||number(row,"quantity")!=number(row,"snapshot_quantity")
                    ||number(row,"user_id")!=number(row,"snapshot_user_id")
                    ||number(row,"shop_id")!=number(row,"snapshot_shop_id")
                    ||number(row,"order_id")!=number(row,"snapshot_order_id"))throw rejected();
            long cash=number(row,"paid_goods_fee"),pointsFee=number(row,"points_fee"),shop=number(row,"shop_coupon_fee"),platform=number(row,"platform_coupon_fee");
            if(cash<0||pointsFee<0||shop<0||platform<0||cash!=number(row,"snapshot_paid_goods_fee")
                    ||number(row,"goods_fee")!=Math.addExact(Math.addExact(cash,pointsFee),Math.addExact(shop,platform)))throw rejected();
            total=Math.addExact(total,cash);
        }
        if(total!=originalCash)throw rejected();
    }

    private Map<String,Object> paidState(String group,long userId,boolean lock) {
        List<Map<String,Object>> rows=jdbc.queryForList("SELECT * FROM order_marketing_paid_state WHERE payment_group_id=? AND user_id=?"+(lock?" FOR UPDATE":""),group,userId);
        if(rows.size()!=1)throw rejected();return rows.get(0);
    }
    private void defer(long id,String error) {
        jdbc.update("UPDATE order_marketing_refund_outbox SET status='UNKNOWN',attempts=attempts+1,last_error_code=?,next_attempt_at=? WHERE outbox_id=?",error,LocalDateTime.ofInstant(Instant.now().plusSeconds(10),ZoneOffset.UTC),id);
    }
    private Map<String,Object> confirmed(ServerResponseEntity<Map<String,Object>> response) {
        if(response==null||!response.isSuccess()||response.getData()==null)return null;
        return Set.of("SUCCEEDED","NOT_REQUIRED").contains(Objects.toString(response.getData().get("status"),""))?response.getData():null;
    }
    private String write(Object value){try{return json.writeValueAsString(value);}catch(Exception e){throw rejected();}}
    private static String text(Object value){return value instanceof byte[] bytes?new String(bytes,java.nio.charset.StandardCharsets.UTF_8):Objects.toString(value);}
    private static long number(Map<String,Object> row,String key){Object n=row.get(key);if(!(n instanceof Number))throw rejected();return ((Number)n).longValue();}
    private static ApiV1Exception rejected(){return ApiV1Exception.rejected("AFTERSALE_INELIGIBLE");}
    private static class Coverage {long original,refunded;boolean complete=true;}
    public record Payload(PointsRefundRequest points,MarketingCouponRefundRequest coupons) { }
    public record PaidRights(long pointsFee,int couponInstances) { }
}
