package com.mall4j.cloud.auth.service;
import com.fasterxml.jackson.databind.*;
import com.mall4j.cloud.api.user.dto.ConsumerMessageEvent;
import com.mall4j.cloud.api.user.feign.ConsumerMessageFeignClient;
import com.mall4j.cloud.auth.dto.SmsCodeConsumeRequest;
import com.mall4j.cloud.auth.manager.TokenStore;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.security.BusinessAccess;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.scheduling.annotation.Scheduled;
import java.time.Instant;
import java.util.*;
import static com.mall4j.cloud.common.util.BusinessInput.*;
@Service
public class ConsumerPhoneService {
    private final JdbcTemplate jdbc;private final SmsCodeService sms;private final TokenStore tokens;
    private final PaymentCredentialService payment;private final ConsumerMessageFeignClient messages;private final ObjectMapper json;
    public ConsumerPhoneService(JdbcTemplate jdbc,SmsCodeService sms,TokenStore tokens,PaymentCredentialService payment,ConsumerMessageFeignClient messages,ObjectMapper json){this.jdbc=jdbc;this.sms=sms;this.tokens=tokens;this.payment=payment;this.messages=messages;this.json=json;}
    public int version(long user){var versions=jdbc.queryForList("SELECT version FROM consumer_security_state WHERE user_id=?",Integer.class,user);return versions.isEmpty()?1:versions.get(0);}
    @Transactional(rollbackFor=Exception.class)
    public Map<String,Object> change(JsonNode input){
        var identity=BusinessAccess.identity(0);long user=identity.getUserId();
        if(identity.getUid()==null || identity.getUid()<1)throw ApiV1Exception.rejected("FORBIDDEN");
        fields(input,Set.of("newPhone","oldSmsRequestId","oldCode","newSmsRequestId","newCode","version"),"newPhone","oldSmsRequestId","oldCode","newSmsRequestId","newCode","version");
        String phone=text(input,"newPhone",11,11),oldRequest=text(input,"oldSmsRequestId",1,80),oldCode=text(input,"oldCode",6,6),newRequest=text(input,"newSmsRequestId",1,80),newCode=text(input,"newCode",6,6);int expected=com.mall4j.cloud.common.util.BusinessInput.version(input);
        if(!phone.matches("1[3-9][0-9]{9}") || !oldCode.matches("[0-9]{6}") || !newCode.matches("[0-9]{6}"))throw field("body","手机号或验证码格式无效");
        String digest=sms.activationDigest("phone-change|"+user+"|"+expected+"|"+phone+"|"+oldRequest+"|"+oldCode+"|"+newRequest+"|"+newCode);
        var accountRows=jdbc.queryForList("SELECT uid,username,status FROM auth_account WHERE user_id=? AND sys_type=0 FOR UPDATE",user);
        if(accountRows.size()!=1 || ((Number)accountRows.get(0).get("status")).intValue()!=1)throw ApiV1Exception.rejected("FORBIDDEN");var account=accountRows.get(0);
        var old=jdbc.queryForList("SELECT request_digest,result_masked_phone,result_version FROM consumer_phone_change WHERE user_id=? AND source_version=?",user,expected);
        if(!old.isEmpty()){if(!digest.equals(old.get(0).get("request_digest")))throw ApiV1Exception.rejected("VERSION_CONFLICT");return result(user,old.get(0).get("result_masked_phone").toString(),((Number)old.get(0).get("result_version")).intValue());}
        var state=jdbc.queryForList("SELECT version FROM consumer_security_state WHERE user_id=? FOR UPDATE",Integer.class,user);
        if(state.isEmpty())jdbc.update("INSERT INTO consumer_security_state(user_id,version) VALUES(?,1)",user);
        int current=state.isEmpty()?1:state.get(0);if(current!=expected)throw ApiV1Exception.rejected("VERSION_CONFLICT");
        String previous=account.get("username").toString();if(!previous.matches("1[3-9][0-9]{9}") || previous.equals(phone))throw field("newPhone","请选择不同的有效手机号");
        consume(previous,oldRequest,oldCode,digest);consume(phone,newRequest,newCode,digest);
        if(jdbc.queryForObject("SELECT COUNT(*) FROM auth_account WHERE username=? AND sys_type=0 AND user_id<>?",Long.class,phone,user)>0)throw ApiV1Exception.rejected("PHONE_ALREADY_REGISTERED");
        try {if(jdbc.update("UPDATE auth_account SET username=? WHERE uid=? AND user_id=? AND sys_type=0 AND username=? AND status=1",phone,account.get("uid"),user,previous)!=1)throw ApiV1Exception.rejected("VERSION_CONFLICT");}
        catch(org.springframework.dao.DuplicateKeyException duplicate){throw ApiV1Exception.rejected("PHONE_ALREADY_REGISTERED");}
        if(jdbc.update("UPDATE consumer_security_state SET version=version+1 WHERE user_id=? AND version=?",user,expected)!=1)throw ApiV1Exception.rejected("VERSION_CONFLICT");
        var event=new ConsumerMessageEvent("auth-phone-"+user+"-"+(expected+1),user,"SECURITY","登录手机号已更换","登录手机号已从 "+mask(previous)+" 更换为 "+mask(phone)+"，原登录会话已失效。","SECURITY",Long.toString(user),Instant.now().toString());
        String payload;try{payload=json.writeValueAsString(event);}catch(Exception ex){throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");}
        jdbc.update("INSERT INTO consumer_phone_change(user_id,source_version,request_digest,result_masked_phone,result_version,event_json) VALUES(?,?,?,?,?,CAST(? AS JSON))",user,expected,digest,mask(phone),expected+1,payload);
        // Revoke before commit; a failed DB commit may log out the owner but can never leave an old session valid after success.
        tokens.deleteAllToken("0",identity.getUid());
        return result(user,mask(phone),expected+1);
    }
    private void consume(String phone,String request,String code,String digest){var proof=new SmsCodeConsumeRequest();proof.setPhone(phone);proof.setScene("CHANGE_PHONE");proof.setRequestId(request);proof.setCode(code);sms.consumeForBoundIntent(proof,digest);}
    private Map<String,Object> result(long user,String masked,int version){return Map.of("maskedPhone",masked,"version",version,"paymentPasswordSet",payment.configured(user),"paymentPasswordVersion",payment.credentialVersion(user),"sessions",0);}
    private String mask(String phone){return phone.substring(0,3)+"****"+phone.substring(7);}
    @Scheduled(fixedDelay=10000,initialDelay=10000)
    public void dispatch(){
        for(var row:jdbc.queryForList("SELECT user_id,source_version,CAST(event_json AS CHAR) AS payload FROM consumer_phone_change WHERE delivery_status='PENDING' AND next_attempt_at<=UTC_TIMESTAMP(3) ORDER BY created_at LIMIT 20")){
            try {var event=json.readValue(row.get("payload").toString(),ConsumerMessageEvent.class);var response=messages.accept(event);if(response==null || !response.isSuccess() || response.getData()==null)throw new IllegalStateException();jdbc.update("UPDATE consumer_phone_change SET delivery_status='SENT',attempts=attempts+1 WHERE user_id=? AND source_version=? AND delivery_status='PENDING'",row.get("user_id"),row.get("source_version"));}
            catch(Exception unavailable){jdbc.update("UPDATE consumer_phone_change SET attempts=attempts+1,next_attempt_at=DATE_ADD(UTC_TIMESTAMP(3),INTERVAL 10 SECOND) WHERE user_id=? AND source_version=? AND delivery_status='PENDING'",row.get("user_id"),row.get("source_version"));}
        }
    }
}
