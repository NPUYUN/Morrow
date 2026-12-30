package com.mall4j.cloud.payment.service.checkout;

import com.fasterxml.jackson.databind.JsonNode;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.payment.model.CheckoutPaymentAttempt;
import io.seata.spring.annotation.GlobalLock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import java.time.Instant;
import java.util.*;
import static com.mall4j.cloud.common.util.BusinessInput.*;

/** A durable TEST provider with explicit outcomes for each original business. */
@Service
public class PersistentTestChannelService {
    private final JdbcTemplate jdbc;
    @Value("${morrow.payment.adapter:disabled}") private String adapter;
    @Value("${morrow.payment.test-control-enabled:false}") private boolean controlEnabled;
    public PersistentTestChannelService(JdbcTemplate jdbc){this.jdbc=jdbc;}
    public boolean enabled(){return "test".equalsIgnoreCase(adapter);}
    private void require(){if(!enabled())throw ApiV1Exception.rejected("PAYMENT_CHANNEL_UNAVAILABLE");}
    @Transactional @GlobalLock(lockRetryTimes=0)
    public PaymentProviderResult create(CheckoutPaymentAttempt attempt){
        require();
        if(!Set.of("ALIPAY","WECHAT","PAYPAL").contains(attempt.getChannel()) || !"TEST".equals(attempt.getMode()) || !"CNY".equals(attempt.getCurrency()))throw ApiV1Exception.rejected("PAYMENT_CHANNEL_UNAVAILABLE");
        jdbc.update("INSERT IGNORE INTO morrow_test_payment(attempt_id,user_id,channel,amount_fee,currency,provider_no) VALUES(?,?,?,?,?,?)",attempt.getAttemptId(),attempt.getUserId(),attempt.getChannel(),attempt.getPayableFee(),attempt.getCurrency(),attempt.getAttemptId().replace("-",""));
        var row=payment(attempt.getAttemptId());bindings(row,attempt);return result(row,false);
    }
    @Transactional @GlobalLock(lockRetryTimes=0)
    public PaymentProviderResult query(CheckoutPaymentAttempt attempt){require();var row=payment(attempt.getAttemptId());if(row==null)return unknown("TEST 渠道未发现原支付意图");bindings(row,attempt);return result(row,false);}
    @Transactional @GlobalLock(lockRetryTimes=0)
    public PaymentProviderResult close(CheckoutPaymentAttempt attempt){
        require();var row=payment(attempt.getAttemptId());if(row==null)return new PaymentProviderResult("CLOSED","CNY",null,null,null,null);bindings(row,attempt);
        if(Set.of("SUCCEEDED","FAILED","CLOSED","UNKNOWN").contains(row.get("status").toString()))return result(row,false);
        jdbc.update("UPDATE morrow_test_payment SET status='CLOSED',version=version+1 WHERE attempt_id=? AND status IN ('PENDING','PROCESSING') AND version<2147483647",attempt.getAttemptId());return result(payment(attempt.getAttemptId()),false);
    }
    // The original payment row serializes all refund amounts for that payment.
    // A missing refund ID must not gap-lock unrelated TEST refunds until their INSERT.
    @Transactional(isolation=Isolation.READ_COMMITTED) @GlobalLock(lockRetryTimes=0)
    public PaymentProviderResult refund(CheckoutPaymentAttempt attempt,String refundId,long amount,String currency,boolean create){
        require();if(refundId==null || refundId.length()>128 || amount<=0 || !"CNY".equals(currency))throw ApiV1Exception.rejected("VALIDATION_FAILED");
        var paid=payment(attempt.getAttemptId());if(paid==null || !"SUCCEEDED".equals(paid.get("status")))return unknown("TEST 原付款未确认成功");bindings(paid,attempt);
        var previous=refundRow(refundId);
        if(previous!=null){
            refundBindings(previous,attempt,amount,currency);
            if(create && "FAILED".equals(previous.get("status"))) {
                long claimed=jdbc.queryForObject("SELECT COALESCE(SUM(amount_fee),0) FROM morrow_test_refund WHERE attempt_id=? AND status<>'FAILED'",Long.class,attempt.getAttemptId());
                if(amount>((Number)paid.get("amount_fee")).longValue()-claimed)throw ApiV1Exception.rejected("REFUND_EXCEEDS_PAID");
                jdbc.update("UPDATE morrow_test_refund SET status='PENDING',version=version+1 WHERE refund_id=? AND status='FAILED' AND version<2147483647",refundId);
                previous=refundRow(refundId);
            }
            return result(previous,true);
        }
        if(!create)return unknown("TEST 渠道未发现原退款意图；查询不会创建新退款");
        long claimed=jdbc.queryForObject("SELECT COALESCE(SUM(amount_fee),0) FROM morrow_test_refund WHERE attempt_id=? AND status<>'FAILED'",Long.class,attempt.getAttemptId());
        if(amount>((Number)paid.get("amount_fee")).longValue()-claimed)throw ApiV1Exception.rejected("REFUND_EXCEEDS_PAID");
        jdbc.update("INSERT INTO morrow_test_refund(refund_id,attempt_id,amount_fee,currency) VALUES(?,?,?,?)",refundId,attempt.getAttemptId(),amount,currency);return result(refundRow(refundId),true);
    }
    @Transactional @GlobalLock(lockRetryTimes=0)
    public Map<String,Object> paymentControl(long user,String attempt,JsonNode body,String key){control();return change(user,ownedPayment(user,attempt),"PAYMENT",attempt,body,key);}
    @Transactional @GlobalLock(lockRetryTimes=0)
    public Map<String,Object> refundControl(long user,String refund,JsonNode body,String key){control();return change(user,ownedRefund(user,refund),"REFUND",refund,body,key);}
    @Transactional @GlobalLock(lockRetryTimes=0)
    public Map<String,Object> paymentState(long user,String attempt){control();return view(ownedPayment(user,attempt),false);}
    @Transactional @GlobalLock(lockRetryTimes=0)
    public Map<String,Object> refundState(long user,String refund){control();return view(ownedRefund(user,refund),true);}
    private Map<String,Object> change(long user,Map<String,Object> row,String kind,String resource,JsonNode body,String key){
        key(key);fields(body,Set.of("outcome","version"),"outcome","version");String outcome=text(body,"outcome",1,16);int expected=version(body);
        if(!Set.of("PENDING","SUCCEEDED","FAILED","UNKNOWN").contains(outcome))throw field("outcome","测试结果无效");
        String business=kind+"-"+BalanceService.hash(user+"|"+key),digest=BalanceService.hash(resource+"|"+outcome+"|"+expected);
        // Under InnoDB REPEATABLE READ the refund ownership lookup can pin an older
        // snapshot before we wait for the payment lock. Claim the unique key in the
        // same transaction as the outcome and use a current read for a replay.
        int inserted = jdbc.update("INSERT IGNORE INTO morrow_test_payment_event" +
                "(business_key,request_hash,user_id,resource_id,outcome) VALUES(?,?,?,?,?)",
                business, digest, user, resource, outcome);
        if (inserted == 0) {
            var stored = jdbc.queryForList("SELECT request_hash FROM morrow_test_payment_event " +
                    "WHERE business_key=? AND user_id=? FOR UPDATE", String.class, business, user);
            if (stored.size() != 1) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
            if (!digest.equals(stored.get(0))) throw ApiV1Exception.rejected("IDEMPOTENCY_CONFLICT");
            return view(row, "REFUND".equals(kind));
        }
        if(((Number)row.get("version")).intValue()!=expected)throw ApiV1Exception.rejected("VERSION_CONFLICT");
        if(Set.of("SUCCEEDED","CLOSED","FAILED").contains(row.get("status").toString()) && !outcome.equals(row.get("status")))throw ApiV1Exception.rejected("ORDER_STATE_CONFLICT");
        int changed = "PAYMENT".equals(kind)
                ? jdbc.update("UPDATE morrow_test_payment SET status=?,version=version+1," +
                        "paid_at=CASE WHEN ?='SUCCEEDED' THEN COALESCE(paid_at,UTC_TIMESTAMP(3)) ELSE paid_at END " +
                        "WHERE attempt_id=? AND version=?", outcome, outcome, resource, expected)
                : jdbc.update("UPDATE morrow_test_refund SET status=?,version=version+1 " +
                        "WHERE refund_id=? AND version=?", outcome, resource, expected);
        if (changed != 1) throw ApiV1Exception.rejected("VERSION_CONFLICT");
        return view("PAYMENT".equals(kind)?payment(resource):refundRow(resource),"REFUND".equals(kind));
    }
    private void control(){require();if(!controlEnabled)throw ApiV1Exception.rejected("FORBIDDEN");}
    private Map<String,Object> ownedRefund(long user,String refund) {
        var rows=jdbc.queryForList("SELECT attempt_id FROM morrow_test_refund WHERE refund_id=?",String.class,refund);
        if(rows.isEmpty())throw ApiV1Exception.rejected("NOT_FOUND");
        // Keep the same payment-before-refund lock order as refund creation.
        ownedPayment(user, rows.get(0));
        var row = refundRow(refund);
        if (row == null || !rows.get(0).equals(row.get("attempt_id"))) throw ApiV1Exception.rejected("NOT_FOUND");
        return row;
    }
    private Map<String,Object> ownedPayment(long user,String attempt){var row=payment(attempt);if(row==null || ((Number)row.get("user_id")).longValue()!=user)throw ApiV1Exception.rejected("NOT_FOUND");return row;}
    private Map<String,Object> payment(String attempt){var rows=jdbc.queryForList("SELECT *,DATE_FORMAT(paid_at,'%Y-%m-%dT%H:%i:%s.%fZ') AS paid_time FROM morrow_test_payment WHERE attempt_id=? FOR UPDATE",attempt);return rows.isEmpty()?null:rows.get(0);}
    private Map<String,Object> refundRow(String refund){var rows=jdbc.queryForList("SELECT * FROM morrow_test_refund WHERE refund_id=? FOR UPDATE",refund);return rows.isEmpty()?null:rows.get(0);}
    private void bindings(Map<String,Object> row,CheckoutPaymentAttempt attempt){if(((Number)row.get("user_id")).longValue()!=attempt.getUserId() || !attempt.getChannel().equals(row.get("channel")) || ((Number)row.get("amount_fee")).longValue()!=attempt.getPayableFee() || !attempt.getCurrency().equals(row.get("currency")))throw ApiV1Exception.rejected("IDEMPOTENCY_CONFLICT");}
    private void refundBindings(Map<String,Object> row,CheckoutPaymentAttempt attempt,long amount,String currency){if(!attempt.getAttemptId().equals(row.get("attempt_id")) || amount!=((Number)row.get("amount_fee")).longValue() || !currency.equals(row.get("currency")))throw ApiV1Exception.rejected("IDEMPOTENCY_CONFLICT");}
    private PaymentProviderResult result(Map<String,Object> row,boolean refund){String status=row.get("status").toString();return new PaymentProviderResult(status,row.get("currency").toString(),refund || "SUCCEEDED".equals(status)?((Number)row.get("amount_fee")).longValue():null,refund?row.get("refund_id").toString():row.get("provider_no").toString(),!refund && row.get("paid_time")!=null?java.util.Date.from(Instant.parse(row.get("paid_time").toString())):null,"FAILED".equals(status)?"本笔 TEST 业务已确认失败":null);}
    private Map<String,Object> view(Map<String,Object> row,boolean refund){return Map.of(refund?"refundId":"attemptId",row.get(refund?"refund_id":"attempt_id"),"status",row.get("status"),"amountFee",row.get("amount_fee"),"currency",row.get("currency"),"version",row.get("version"),"mode","TEST");}
    private PaymentProviderResult unknown(String message){return new PaymentProviderResult("UNKNOWN","CNY",null,null,null,message);}
}
