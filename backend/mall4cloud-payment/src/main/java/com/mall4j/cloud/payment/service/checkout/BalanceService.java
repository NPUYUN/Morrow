package com.mall4j.cloud.payment.service.checkout;

import com.fasterxml.jackson.databind.JsonNode;
import com.mall4j.cloud.api.auth.dto.PaymentAuthorizationRequest;
import com.mall4j.cloud.api.auth.feign.PaymentCredentialFeignClient;
import com.mall4j.cloud.api.user.feign.MemberFeignClient;
import com.mall4j.cloud.common.security.BusinessAccess;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.payment.model.CheckoutPaymentAttempt;
import io.seata.spring.annotation.GlobalLock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;
import static com.mall4j.cloud.common.util.BusinessInput.*;

@Service
public class BalanceService {
    private final JdbcTemplate jdbc;private final PaymentCredentialFeignClient credentials;private final MemberFeignClient members;private final BusinessAccess access;
    @Value("${morrow.balance.enabled:true}") private boolean enabled;
    @Value("${morrow.balance.test-credit-enabled:false}") private boolean testCreditEnabled;
    public BalanceService(JdbcTemplate jdbc,PaymentCredentialFeignClient credentials,MemberFeignClient members,BusinessAccess access){this.jdbc=jdbc;this.credentials=credentials;this.members=members;this.access=access;}
    public boolean enabled(){return enabled;}
    @Transactional public Map<String,Object> account(long user) {
        if(user<=0) throw ApiV1Exception.rejected("NOT_FOUND");ensure(user);
        var row=jdbc.queryForMap("SELECT balance_fee,reserved_fee,version FROM morrow_balance_account WHERE user_id=?",user);
        var configured=credentials.configured(user);if(configured==null || !configured.isSuccess() || configured.getData()==null) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        long balance=number(row.get("balance_fee")),reserved=number(row.get("reserved_fee"));
        return Map.of("balanceFee",balance,"availableFee",balance-reserved,"reservedFee",reserved,"paymentPasswordSet",configured.getData(),"version",row.get("version"),"mode","TEST","currency","CNY");
    }
    public Map<String,Object> platformAccount(long user){access.require(2,"/p/balance/accounts/"+user,1);return account(user);}
    public Map<String,Object> ledger(long user,int page,int size) {
        com.mall4j.cloud.common.util.BusinessInput.page(page,size);
        long total=jdbc.queryForObject("SELECT COUNT(*) FROM morrow_balance_ledger WHERE user_id=?",Long.class,user);
        var list=jdbc.query("SELECT entry_id,type,delta_fee,balance_after_fee,reserved_after_fee,business_key,reason,created_at FROM morrow_balance_ledger WHERE user_id=? ORDER BY entry_id DESC LIMIT ? OFFSET ?",(rs,n)->Map.<String,Object>of("entryId",Long.toString(rs.getLong(1)),"type",rs.getString(2),"deltaFee",rs.getLong(3),"balanceAfterFee",rs.getLong(4),"reservedAfterFee",rs.getLong(5),"businessId",rs.getString(6),"remark",rs.getString(7),"createdAt",rs.getObject(8,java.time.LocalDateTime.class).toInstant(java.time.ZoneOffset.UTC).toString()),user,size,(page-1)*size);
        return Map.of("list",list,"total",total,"pageNum",page,"pageSize",size,"pages",(total+size-1)/size);
    }
    @Transactional @GlobalLock(lockRetryTimes=0)
    public Map<String,Object> credit(JsonNode body,String key) {
        if(!testCreditEnabled) throw ApiV1Exception.rejected("FORBIDDEN");var actor=access.require(2,"/p/balance/test-credits",2);key(key);
        fields(body,Set.of("userId","amountFee","reason","version"),"userId","amountFee","reason","version");
        long user=id(body,"userId"),amount=com.mall4j.cloud.common.util.BusinessInput.number(body,"amountFee",1,1_000_000_000L);int version=version(body);String reason=text(body,"reason",1,200);
        var member=members.identity(user);if(member==null || !member.isSuccess() || member.getData()==null || !member.getData().active()) throw ApiV1Exception.rejected("NOT_FOUND");
        ensure(user);var account=lock(user);String business="test-credit-"+hash(actor.getUserId()+"|"+key),digest=hash(user+"|"+amount+"|"+reason+"|"+version);
        var old=jdbc.queryForList("SELECT request_hash FROM morrow_balance_ledger WHERE business_key=?",business);
        if(!old.isEmpty()){if(!digest.equals(old.get(0).get("request_hash")))throw ApiV1Exception.rejected("IDEMPOTENCY_CONFLICT");return account(user);}
        if(number(account.get("version"))!=version)throw ApiV1Exception.rejected("VERSION_CONFLICT");
        change(user,amount,0);record(user,business,"TEST_CREDIT",amount,0,digest,actor.getUserId(),reason);return account(user);
    }
    /** Shares the payment fence with dispatch/close before placing any wallet hold. */
    @Transactional @GlobalLock(lockRetryTimes=0)
    public void reserve(CheckoutPaymentAttempt attempt,String password) {
        if(!enabled)throw ApiV1Exception.rejected("PAYMENT_CHANNEL_UNAVAILABLE");
        var fences=jdbc.queryForList("SELECT fence_state FROM checkout_payment_fence WHERE payment_group_id=? AND user_id=? FOR UPDATE",attempt.getPaymentGroupId(),attempt.getUserId());
        if(fences.isEmpty() || !"OPEN".equals(fences.get(0).get("fence_state")))throw ApiV1Exception.rejected("PAYMENT_GROUP_CLOSED");
        var attempts=jdbc.queryForList("SELECT status FROM checkout_payment_attempt WHERE attempt_id=? AND user_id=? FOR UPDATE",attempt.getAttemptId(),attempt.getUserId());
        if(attempts.isEmpty() || !"CREATING".equals(attempts.get(0).get("status")))return;
        long user=attempt.getUserId();ensure(user);var account=lock(user);var hold=hold(attempt.getAttemptId());
        if(hold!=null){bindings(hold,attempt);if("RELEASED".equals(hold.get("status")))throw ApiV1Exception.rejected("PAYMENT_GROUP_CLOSED");return;}
        if(number(account.get("balance_fee"))-number(account.get("reserved_fee"))<attempt.getPayableFee())throw ApiV1Exception.rejected("BALANCE_INSUFFICIENT");
        PaymentAuthorizationRequest request=new PaymentAuthorizationRequest();request.setUserId(user);request.setIntentId(attempt.getAttemptId());request.setAmountFee(attempt.getPayableFee());request.setCurrency("CNY");request.setPassword(password);
        var proof=credentials.authorize(request);request.setPassword(null);
        if(proof==null || !proof.isSuccess() || proof.getData()==null)throw ApiV1Exception.rejected(proof!=null && Set.of("ACCOUNT_LOCKED","PAYMENT_PASSWORD_INVALID").contains(proof.getCode())?proof.getCode():"SERVICE_UNAVAILABLE");
        request.setProof(proof.getData());var consumed=credentials.consume(request);
        if(consumed==null || !consumed.isSuccess() || !Boolean.TRUE.equals(consumed.getData()))throw ApiV1Exception.rejected("PAYMENT_PASSWORD_INVALID");
        jdbc.update("INSERT INTO morrow_balance_hold(attempt_id,user_id,payment_group_id,amount_fee,status,proof_hash) VALUES(?,?,?,?,'RESERVED',?)",attempt.getAttemptId(),user,attempt.getPaymentGroupId(),attempt.getPayableFee(),hash(proof.getData()));
        change(user,0,attempt.getPayableFee());record(user,"reserve-"+attempt.getAttemptId(),"RESERVE",0,attempt.getPayableFee(),hash(attempt.getAttemptId()),null,"支付意图预留");
    }
    @Transactional @GlobalLock(lockRetryTimes=0)
    public PaymentProviderResult capture(CheckoutPaymentAttempt attempt) {
        lock(attempt.getUserId());var hold=hold(attempt.getAttemptId());if(hold==null)return new PaymentProviderResult("FAILED","CNY",null,null,null,"余额尚未授权，请核对支付密码后重新发起");bindings(hold,attempt);
        if("DEBITED".equals(hold.get("status")))return paid(attempt,hold);
        if("RELEASED".equals(hold.get("status")))return new PaymentProviderResult("CLOSED","CNY",null,null,null,null);
        long amount=attempt.getPayableFee();change(attempt.getUserId(),-amount,-amount);
        jdbc.update("UPDATE morrow_balance_hold SET status='DEBITED',paid_at=UTC_TIMESTAMP(3) WHERE attempt_id=? AND status='RESERVED'",attempt.getAttemptId());
        record(attempt.getUserId(),"payment-"+attempt.getAttemptId(),"PAYMENT",-amount,-amount,hash(attempt.getAttemptId()),null,"余额支付");return paid(attempt,hold(attempt.getAttemptId()));
    }
    @Transactional @GlobalLock(lockRetryTimes=0)
    public PaymentProviderResult query(CheckoutPaymentAttempt attempt) {
        ensure(attempt.getUserId());lock(attempt.getUserId());var hold=hold(attempt.getAttemptId());if(hold==null)return unknown("余额支付未完成授权");bindings(hold,attempt);
        if("DEBITED".equals(hold.get("status")))return paid(attempt,hold);
        return new PaymentProviderResult("RELEASED".equals(hold.get("status"))?"CLOSED":"PENDING","CNY",null,null,null,null);
    }
    @Transactional @GlobalLock(lockRetryTimes=0)
    public PaymentProviderResult close(CheckoutPaymentAttempt attempt) {
        ensure(attempt.getUserId());lock(attempt.getUserId());var hold=hold(attempt.getAttemptId());
        if(hold==null)return new PaymentProviderResult("CLOSED","CNY",null,null,null,null);bindings(hold,attempt);
        if("DEBITED".equals(hold.get("status")))return paid(attempt,hold);
        if("RESERVED".equals(hold.get("status"))){change(attempt.getUserId(),0,-attempt.getPayableFee());jdbc.update("UPDATE morrow_balance_hold SET status='RELEASED' WHERE attempt_id=?",attempt.getAttemptId());record(attempt.getUserId(),"release-"+attempt.getAttemptId(),"RELEASE",0,-attempt.getPayableFee(),hash(attempt.getAttemptId()),null,"释放未付款预留");}
        return new PaymentProviderResult("CLOSED","CNY",null,null,null,null);
    }
    @Transactional @GlobalLock(lockRetryTimes=0)
    public PaymentProviderResult refund(CheckoutPaymentAttempt attempt,String refundId,long amount,String currency,boolean create) {
        if(amount<=0 || !"CNY".equals(currency))throw ApiV1Exception.rejected("VALIDATION_FAILED");
        lock(attempt.getUserId());var hold=hold(attempt.getAttemptId());if(hold==null || !"DEBITED".equals(hold.get("status")))return unknown("原余额扣款尚未确认");bindings(hold,attempt);
        String business="refund-"+refundId,digest=hash(attempt.getAttemptId()+"|"+amount+"|"+currency);
        var rows=jdbc.queryForList("SELECT request_hash FROM morrow_balance_ledger WHERE business_key=?",business);
        if(!rows.isEmpty()){if(!digest.equals(rows.get(0).get("request_hash")))throw ApiV1Exception.rejected("IDEMPOTENCY_CONFLICT");return new PaymentProviderResult("SUCCEEDED","CNY",amount,refundId,null,null);}
        if(!create)return unknown("未发现该余额退款原意图");
        if(amount>number(hold.get("amount_fee"))-number(hold.get("refunded_fee")))throw ApiV1Exception.rejected("REFUND_EXCEEDS_PAID");
        change(attempt.getUserId(),amount,0);jdbc.update("UPDATE morrow_balance_hold SET refunded_fee=refunded_fee+? WHERE attempt_id=?",amount,attempt.getAttemptId());record(attempt.getUserId(),business,"REFUND",amount,0,digest,null,"原余额支付退回");return new PaymentProviderResult("SUCCEEDED","CNY",amount,refundId,null,null);
    }
    private void ensure(long user){jdbc.update("INSERT IGNORE INTO morrow_balance_account(user_id) VALUES(?)",user);}
    private Map<String,Object> lock(long user){return jdbc.queryForMap("SELECT balance_fee,reserved_fee,version FROM morrow_balance_account WHERE user_id=? FOR UPDATE",user);}
    private Map<String,Object> hold(String id){var rows=jdbc.queryForList("SELECT *,DATE_FORMAT(paid_at,'%Y-%m-%dT%H:%i:%s.%fZ') AS paid_time FROM morrow_balance_hold WHERE attempt_id=? FOR UPDATE",id);return rows.isEmpty()?null:rows.get(0);}
    private void bindings(Map<String,Object> hold,CheckoutPaymentAttempt attempt){if(number(hold.get("user_id"))!=attempt.getUserId() || number(hold.get("amount_fee"))!=attempt.getPayableFee() || !attempt.getPaymentGroupId().equals(hold.get("payment_group_id")))throw ApiV1Exception.rejected("IDEMPOTENCY_CONFLICT");}
    private void change(long user,long delta,long reserved){
        if(jdbc.update("UPDATE morrow_balance_account SET balance_fee=balance_fee+?,reserved_fee=reserved_fee+?,version=version+1 WHERE user_id=? AND balance_fee+?>=0 AND reserved_fee+?>=0 AND balance_fee+?>=reserved_fee+? AND balance_fee+?<=1000000000000 AND version<2147483647",delta,reserved,user,delta,reserved,delta,reserved,delta)!=1)throw ApiV1Exception.rejected("BALANCE_INSUFFICIENT");
    }
    private void record(long user,String key,String type,long delta,long reserved,String digest,Long actor,String reason){var account=lock(user);jdbc.update("INSERT INTO morrow_balance_ledger(business_key,user_id,type,delta_fee,reserved_delta,balance_after_fee,reserved_after_fee,request_hash,actor_id,reason) VALUES(?,?,?,?,?,?,?,?,?,?)",key,user,type,delta,reserved,account.get("balance_fee"),account.get("reserved_fee"),digest,actor,reason);}
    private PaymentProviderResult paid(CheckoutPaymentAttempt attempt,Map<String,Object> hold){return new PaymentProviderResult("SUCCEEDED","CNY",attempt.getPayableFee(),attempt.getAttemptId().replace("-",""),java.util.Date.from(Instant.parse(hold.get("paid_time").toString())),null);}
    private PaymentProviderResult unknown(String message){return new PaymentProviderResult("UNKNOWN","CNY",null,null,null,message);}
    private long number(Object value){return ((Number)value).longValue();}
    public static String hash(String text){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));}catch(Exception ex){throw new IllegalStateException(ex);}}
}
