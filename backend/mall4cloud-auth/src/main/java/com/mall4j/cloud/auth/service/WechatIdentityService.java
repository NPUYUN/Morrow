package com.mall4j.cloud.auth.service;
import com.fasterxml.jackson.databind.*;
import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.auth.dto.SmsCodeConsumeRequest;
import com.mall4j.cloud.auth.mapper.AuthAccountMapper;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.util.BeanUtil;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import static com.mall4j.cloud.common.util.BusinessInput.*;
/** Only the fixed WeChat HTTPS endpoint may establish a subject. Raw provider identifiers and session keys are never returned or logged. */
@Service
public class WechatIdentityService {
    @Value("${morrow.wechat.enabled:false}") private boolean enabled;
    @Value("${morrow.wechat.app-id:}") private String appId;
    @Value("${morrow.wechat.app-secret:}") private String secret;
    private final StringRedisTemplate redis;private final JdbcTemplate jdbc;private final ObjectMapper json;private final SmsCodeService sms;private final AuthAccountMapper accounts;
    private final HttpClient http=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NEVER).build();
    public record Login(UserInfoInTokenBO identity,String ticket){}
    public WechatIdentityService(StringRedisTemplate redis,JdbcTemplate jdbc,ObjectMapper json,SmsCodeService sms,AuthAccountMapper accounts){this.redis=redis;this.jdbc=jdbc;this.json=json;this.sms=sms;this.accounts=accounts;}
    public Login login(JsonNode input,String client){
        fields(input,Set.of("code"),"code");String code=text(input,"code",1,256);configured();rate(client);
        String subject=exchange(code);var bound=jdbc.queryForList("SELECT user_id FROM consumer_wechat_binding WHERE app_id=? AND subject_hash=?",Long.class,appId,subject);
        if(!bound.isEmpty())return new Login(identity(bound.get(0)),null);
        byte[] random=new byte[32];new java.security.SecureRandom().nextBytes(random);String ticket=Base64.getUrlEncoder().withoutPadding().encodeToString(random);
        try{redis.opsForValue().set("morrow:wechat:bind:"+hash(ticket),json.writeValueAsString(Map.of("appId",appId,"subject",subject,"expiresAt",Instant.now().plusSeconds(300).getEpochSecond())),Duration.ofMinutes(5));}
        catch(Exception unavailable){throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");}
        return new Login(null,ticket);
    }
    @Transactional(rollbackFor=Exception.class)
    public UserInfoInTokenBO bind(JsonNode input,String key,String client){
        fields(input,Set.of("bindTicket","phone","smsRequestId","code"),"bindTicket","phone","smsRequestId","code");key(key);
        String ticket=text(input,"bindTicket",16,128),phone=text(input,"phone",11,11),request=text(input,"smsRequestId",16,128),code=text(input,"code",6,6);
        if(!phone.matches("1[3-9][0-9]{9}") || !code.matches("[0-9]{6}"))throw field("body","手机号或验证码格式无效");configured();rate(client);
        String ticketHash=hash(ticket),digest=sms.activationDigest("wechat-bind|"+ticketHash+"|"+key+"|"+phone+"|"+request+"|"+code);
        var previous=jdbc.queryForList("SELECT * FROM consumer_wechat_bind_operation WHERE ticket_hash=? FOR UPDATE",ticketHash);
        if(!previous.isEmpty())return replay(previous.get(0),digest,key);
        JsonNode proof;try{String raw=redis.opsForValue().get("morrow:wechat:bind:"+ticketHash);proof=raw==null?null:json.readTree(raw);}catch(Exception unavailable){throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");}
        if(proof==null || !appId.equals(proof.path("appId").asText()) || proof.path("expiresAt").asLong()<=Instant.now().getEpochSecond() || !proof.path("subject").asText().matches("[a-f0-9]{64}"))throw ApiV1Exception.rejected("WECHAT_CODE_INVALID");
        long expires=proof.get("expiresAt").asLong();
        jdbc.update("INSERT IGNORE INTO consumer_wechat_bind_operation(ticket_hash,idempotency_key,request_digest,expires_at) VALUES(?,?,?,FROM_UNIXTIME(?))",ticketHash,key,digest,expires);
        var operation=jdbc.queryForMap("SELECT * FROM consumer_wechat_bind_operation WHERE ticket_hash=? FOR UPDATE",ticketHash);
        if(!digest.equals(operation.get("request_digest")) || !key.equals(operation.get("idempotency_key")))throw ApiV1Exception.rejected("IDEMPOTENCY_CONFLICT");
        if(operation.get("user_id")!=null)return replay(operation,digest,key);
        if(Boolean.TRUE.equals(redis.hasKey("auth:login:locked:0:"+hash(phone))))throw ApiV1Exception.rejected("ACCOUNT_LOCKED");
        var smsProof=new SmsCodeConsumeRequest();smsProof.setPhone(phone);smsProof.setRequestId(request);smsProof.setCode(code);smsProof.setScene("BIND_WECHAT");sms.consumeForBoundIntent(smsProof,digest);
        var account=accounts.getAuthAccountInVerifyByInputUserName(2,phone,0);if(account==null)throw ApiV1Exception.rejected("ACCOUNT_NOT_FOUND");
        var active=jdbc.queryForList("SELECT user_id FROM auth_account WHERE user_id=? AND sys_type=0 AND status=1 AND username=? FOR UPDATE",Long.class,account.getUserId(),phone);if(active.size()!=1)throw ApiV1Exception.rejected("ACCOUNT_DISABLED");
        var existing=jdbc.queryForList("SELECT user_id,subject_hash FROM consumer_wechat_binding WHERE app_id=? AND (subject_hash=? OR user_id=?) FOR UPDATE",appId,proof.get("subject").asText(),account.getUserId());
        if(!existing.isEmpty() && (existing.size()!=1 || !Objects.equals(((Number)existing.get(0).get("user_id")).longValue(),account.getUserId()) || !proof.get("subject").asText().equals(existing.get(0).get("subject_hash"))))throw ApiV1Exception.rejected("RESOURCE_CONFLICT");
        if(existing.isEmpty())try{jdbc.update("INSERT INTO consumer_wechat_binding(app_id,subject_hash,user_id) VALUES(?,?,?)",appId,proof.get("subject").asText(),account.getUserId());}catch(org.springframework.dao.DuplicateKeyException conflict){throw ApiV1Exception.rejected("RESOURCE_CONFLICT");}
        jdbc.update("UPDATE consumer_wechat_bind_operation SET user_id=? WHERE ticket_hash=? AND user_id IS NULL",account.getUserId(),ticketHash);
        return identity(account.getUserId());
    }
    private UserInfoInTokenBO replay(Map<String,Object> operation,String digest,String key){
        if(!digest.equals(operation.get("request_digest")) || !key.equals(operation.get("idempotency_key")))throw ApiV1Exception.rejected("IDEMPOTENCY_CONFLICT");
        var expiry=jdbc.queryForObject("SELECT expires_at>UTC_TIMESTAMP(3) FROM consumer_wechat_bind_operation WHERE ticket_hash=?",Boolean.class,operation.get("ticket_hash"));if(!Boolean.TRUE.equals(expiry) || operation.get("user_id")==null)throw ApiV1Exception.rejected("WECHAT_CODE_INVALID");
        return identity(((Number)operation.get("user_id")).longValue());
    }
    private UserInfoInTokenBO identity(long user){var account=accounts.getByUserIdAndType(user,0);if(account==null || !Integer.valueOf(1).equals(account.getStatus()))throw ApiV1Exception.rejected("ACCOUNT_DISABLED");return BeanUtil.map(account,UserInfoInTokenBO.class);}
    public Map<String,Object> binding(long user){configured();var rows=jdbc.queryForList("SELECT subject_hash FROM consumer_wechat_binding WHERE app_id=? AND user_id=?",String.class,appId,user);return rows.isEmpty()?Map.of("bound",false):Map.of("bound",true,"appId",appId,"subjectHash",rows.get(0));}
    private void configured(){if(!enabled || appId==null || !appId.matches("wx[a-zA-Z0-9]{16}") || secret==null || secret.isBlank())throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");}
    private void rate(String client){try{String key="morrow:wechat:rate:"+hash(client);Long n=redis.opsForValue().increment(key);if(n==null)throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");if(n==1)redis.expire(key,Duration.ofMinutes(1));if(n>30)throw ApiV1Exception.rejected("RATE_LIMITED");}catch(ApiV1Exception ex){throw ex;}catch(Exception ex){throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");}}
    protected String exchange(String code){
        try{String query="appid="+URLEncoder.encode(appId,StandardCharsets.UTF_8)+"&secret="+URLEncoder.encode(secret,StandardCharsets.UTF_8)+"&js_code="+URLEncoder.encode(code,StandardCharsets.UTF_8)+"&grant_type=authorization_code";var request=HttpRequest.newBuilder(URI.create("https://api.weixin.qq.com/sns/jscode2session?"+query)).timeout(Duration.ofSeconds(5)).GET().build();var response=http.send(request,HttpResponse.BodyHandlers.ofInputStream());
            try(var stream=response.body()){byte[] bytes=stream.readNBytes(4097);if(response.statusCode()!=200 || bytes.length>4096)throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");var data=json.readTree(bytes);int error=data.path("errcode").asInt(0);if(error!=0)throw ApiV1Exception.rejected(error==40029 || error==40163?"WECHAT_CODE_INVALID":error==45011?"RATE_LIMITED":"SERVICE_UNAVAILABLE");String openid=data.path("openid").asText();if(!openid.matches("[A-Za-z0-9_-]{16,128}") || data.path("session_key").asText().isBlank())throw ApiV1Exception.rejected("WECHAT_CODE_INVALID");return hash(appId+"\n"+openid);}
        }catch(ApiV1Exception ex){throw ex;}catch(InterruptedException ex){Thread.currentThread().interrupt();throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");}catch(Exception ex){throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");}
    }
    private String hash(String value){try{return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));}catch(Exception ex){throw new IllegalStateException(ex);}}
}
