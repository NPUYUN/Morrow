package com.mall4j.cloud.auth.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.mall4j.cloud.api.auth.dto.PaymentAuthorizationRequest;
import com.mall4j.cloud.auth.dto.SmsCodeConsumeRequest;
import com.mall4j.cloud.auth.mapper.AuthAccountMapper;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.security.BusinessAccess;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import static com.mall4j.cloud.common.util.BusinessInput.*;

@Service
public class PaymentCredentialService {
    private final JdbcTemplate jdbc;private final PasswordEncoder encoder;private final SmsCodeService sms;
    private final AuthAccountMapper accounts;private final TransactionTemplate transactions;
    public PaymentCredentialService(JdbcTemplate jdbc,PasswordEncoder encoder,SmsCodeService sms,AuthAccountMapper accounts,PlatformTransactionManager manager) {
        this.jdbc=jdbc;this.encoder=encoder;this.sms=sms;this.accounts=accounts;this.transactions=new TransactionTemplate(manager);
    }
    public boolean configured(long user) { return jdbc.queryForObject("SELECT COUNT(*) FROM consumer_payment_credential WHERE user_id=?",Long.class,user)==1; }
    public int credentialVersion(long user) { var rows=jdbc.queryForList("SELECT version FROM consumer_payment_credential WHERE user_id=?",Integer.class,user);return rows.isEmpty()?0:rows.get(0); }
    @Transactional(rollbackFor=Exception.class)
    public void setPassword(JsonNode body) {
        long user=BusinessAccess.consumer();
        fields(body,Set.of("smsRequestId","smsCode","newPassword","version"),"smsRequestId","smsCode","newPassword","version");
        var account=accounts.getByUserIdAndType(user,0);
        if(account==null || !Integer.valueOf(1).equals(account.getStatus())) throw ApiV1Exception.rejected("FORBIDDEN");
        String password=text(body,"newPassword",6,20),requestId=text(body,"smsRequestId",1,80),code=text(body,"smsCode",6,6);
        if(!requestId.matches("[A-Za-z0-9_-]+") || !code.matches("[0-9]{6}")) throw field("smsCode","短信凭证无效");
        String invalid=ConsumerCredentialPolicy.validatePassword(account.getUsername(),password);if(invalid!=null) throw field("newPassword",invalid);
        int expected=(int)number(body,"version",0,Integer.MAX_VALUE-1);
        var consume=new SmsCodeConsumeRequest();consume.setPhone(account.getUsername());consume.setScene("PAYMENT_PASSWORD");consume.setRequestId(requestId);consume.setCode(code);
        // Stable auth account lock also serializes first initialization and proof invalidation.
        jdbc.queryForList("SELECT uid FROM auth_account WHERE user_id=? AND sys_type=0 FOR UPDATE",user);
        var versions=jdbc.queryForList("SELECT version FROM consumer_payment_credential WHERE user_id=? FOR UPDATE",Integer.class,user);
        if(expected!=(versions.isEmpty()?0:versions.get(0)))throw ApiV1Exception.rejected("VERSION_CONFLICT");
        sms.consume(consume);
        if(versions.isEmpty()) jdbc.update("INSERT INTO consumer_payment_credential(user_id,password_hash) VALUES(?,?)",user,encoder.encode(password));
        else if(jdbc.update("UPDATE consumer_payment_credential SET password_hash=?,version=version+1,failed_attempts=0,locked_until=NULL,updated_at=UTC_TIMESTAMP(3) WHERE user_id=? AND version<2147483647",encoder.encode(password),user)!=1) throw ApiV1Exception.rejected("VERSION_CONFLICT");
        jdbc.update("DELETE FROM consumer_payment_proof WHERE user_id=? AND consumed_at IS NULL",user);
    }
    public String authorize(PaymentAuthorizationRequest request) {
        validate(request);
        if(request.getPassword()==null || request.getPassword().length()<6 || request.getPassword().length()>20) throw ApiV1Exception.rejected("PAYMENT_PASSWORD_INVALID");
        String suspendedXid=io.seata.core.context.RootContext.unbind();
        Authorization result;
        try { result=transactions.execute(status->{
            var account=accounts.getByUserIdAndType(request.getUserId(),0);
            if(account==null || !Integer.valueOf(1).equals(account.getStatus())) return new Authorization(null,"FORBIDDEN");
            var rows=jdbc.queryForList("SELECT password_hash,failed_attempts,DATE_FORMAT(locked_until,'%Y-%m-%dT%H:%i:%s.%fZ') AS locked_until,version FROM consumer_payment_credential WHERE user_id=? FOR UPDATE",request.getUserId());
            if(rows.isEmpty()) return new Authorization(null,"PAYMENT_PASSWORD_INVALID");
            var row=rows.get(0);Instant now=Instant.now();
            if(row.get("locked_until")!=null && Instant.parse(row.get("locked_until").toString()).isAfter(now)) return new Authorization(null,"ACCOUNT_LOCKED");
            if(!encoder.matches(request.getPassword(),row.get("password_hash").toString())) {
                int prior=row.get("locked_until")!=null?0:((Number)row.get("failed_attempts")).intValue();int failures=prior+1;
                jdbc.update("UPDATE consumer_payment_credential SET failed_attempts=?,locked_until=? WHERE user_id=?",failures,failures>=5?LocalDateTime.ofInstant(now.plusSeconds(900),ZoneOffset.UTC):null,request.getUserId());
                return new Authorization(null,failures>=5?"ACCOUNT_LOCKED":"PAYMENT_PASSWORD_INVALID");
            }
            jdbc.update("UPDATE consumer_payment_credential SET failed_attempts=0,locked_until=NULL WHERE user_id=?",request.getUserId());
            var existing=jdbc.queryForList("SELECT amount_fee,currency,consumed_at FROM consumer_payment_proof WHERE user_id=? AND intent_id=? FOR UPDATE",request.getUserId(),request.getIntentId());
            if(!existing.isEmpty()) {
                if(((Number)existing.get(0).get("amount_fee")).longValue()!=request.getAmountFee() || !request.getCurrency().equals(existing.get(0).get("currency"))) return new Authorization(null,"IDEMPOTENCY_CONFLICT");
                // A remote consume may have committed before the wallet's local hold rolled back.
                // Rechecking the password and original bindings permits that same intent to recover.
                // Rotate its ephemeral proof, including consumed rows; the wallet's durable hold
                // and ledger still enforce at-most-once movement for the original attempt.
                jdbc.update("DELETE FROM consumer_payment_proof WHERE user_id=? AND intent_id=?",request.getUserId(),request.getIntentId());
            }
            byte[] random=new byte[32];new SecureRandom().nextBytes(random);String proof=Base64.getUrlEncoder().withoutPadding().encodeToString(random);
            jdbc.update("INSERT INTO consumer_payment_proof(proof_hash,user_id,intent_id,amount_fee,currency,credential_version,expires_at) VALUES(?,?,?,?,?,?,?)",hash(proof),request.getUserId(),request.getIntentId(),request.getAmountFee(),request.getCurrency(),row.get("version"),LocalDateTime.ofInstant(now.plusSeconds(120),ZoneOffset.UTC));
            return new Authorization(proof,null);
        }); } finally { if(suspendedXid!=null) io.seata.core.context.RootContext.bind(suspendedXid); }
        if(result==null) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");if(result.error()!=null) throw ApiV1Exception.rejected(result.error());return result.proof();
    }
    @Transactional
    public boolean consume(PaymentAuthorizationRequest request) {
        validate(request);if(request.getProof()==null || !request.getProof().matches("[A-Za-z0-9_-]{43}")) throw ApiV1Exception.rejected("PAYMENT_PASSWORD_INVALID");
        var credential=jdbc.queryForList("SELECT version FROM consumer_payment_credential WHERE user_id=? FOR UPDATE",request.getUserId());
        if(credential.isEmpty()) throw ApiV1Exception.rejected("PAYMENT_PASSWORD_INVALID");
        var rows=jdbc.queryForList("SELECT consumed_at FROM consumer_payment_proof WHERE proof_hash=? AND user_id=? AND intent_id=? AND amount_fee=? AND currency=? AND credential_version=? AND expires_at>UTC_TIMESTAMP(3) FOR UPDATE",hash(request.getProof()),request.getUserId(),request.getIntentId(),request.getAmountFee(),request.getCurrency(),credential.get(0).get("version"));
        if(rows.isEmpty()) throw ApiV1Exception.rejected("PAYMENT_PASSWORD_INVALID");
        jdbc.update("UPDATE consumer_payment_proof SET consumed_at=COALESCE(consumed_at,UTC_TIMESTAMP(3)) WHERE proof_hash=?",hash(request.getProof()));return true;
    }
    private void validate(PaymentAuthorizationRequest request) {
        if(request==null || request.getUserId()==null || request.getUserId()<=0 || request.getIntentId()==null || !request.getIntentId().matches("[A-Za-z0-9_-]{1,80}") || request.getAmountFee()==null || request.getAmountFee()<=0 || request.getAmountFee()>1_000_000_000_000L || !"CNY".equals(request.getCurrency())) throw field("intent","支付意图无效");
    }
    private String hash(String value) { try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));}catch(Exception ex){throw new IllegalStateException(ex);} }
    private record Authorization(String proof,String error) { @Override public String toString(){return "Authorization[REDACTED]";} }
}
