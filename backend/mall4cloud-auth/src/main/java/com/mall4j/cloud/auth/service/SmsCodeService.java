package com.mall4j.cloud.auth.service;

import com.anji.captcha.model.common.ResponseModel;
import com.anji.captcha.model.vo.CaptchaVO;
import com.anji.captcha.service.CaptchaService;
import com.mall4j.cloud.auth.dto.SmsCodeConsumeRequest;
import com.mall4j.cloud.auth.dto.SmsSendRequest;
import com.mall4j.cloud.auth.dto.SmsSendResult;
import com.mall4j.cloud.auth.service.sms.SmsSender;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.util.PrincipalUtil;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

@Service
public class SmsCodeService {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final long OTP_TTL_SECONDS = 600;
    private static final long OTP_TOMBSTONE_TTL_SECONDS = 1200;
    private static final String RATE_LIMIT_LUA =
            "if redis.call('EXISTS',KEYS[1])==1 then return 0 end; " +
            "local limits={tonumber(ARGV[4]),tonumber(ARGV[5]),tonumber(ARGV[6]),tonumber(ARGV[7])}; " +
            "for i=2,5 do local v=tonumber(redis.call('GET',KEYS[i]) or '0'); " +
            "local max=limits[i-1]; if v>=max then local t=redis.call('TTL',KEYS[i]); return -(t>0 and t or 1) end end; " +
            "redis.call('SET',KEYS[1],'1','EX',ARGV[1]); " +
            "for i=2,5 do local v=redis.call('INCR',KEYS[i]); if v==1 then " +
            "local ttl=ARGV[3]; if i==2 or i==4 then ttl=ARGV[2] end; redis.call('EXPIRE',KEYS[i],ttl); end end; return 1";
    private static final String CREATE_OTP_LUA = "redis.call('HSET',KEYS[1],'phoneHash',ARGV[1],'scene',ARGV[2]," +
            "'codeHash',ARGV[3],'expiresAt',ARGV[4],'consumed','0','failedAttempts','0'); " +
            "redis.call('EXPIRE',KEYS[1],ARGV[5]); return 1";
    private static final String CONSUME_OTP_LUA = "if redis.call('EXISTS',KEYS[1])==0 then return -2 end; " +
            "if redis.call('HGET',KEYS[1],'phoneHash')~=ARGV[1] or redis.call('HGET',KEYS[1],'scene')~=ARGV[2] then return -1 end; " +
            "local expiry=tonumber(redis.call('HGET',KEYS[1],'expiresAt') or '0'); " +
            "if tonumber(ARGV[3])>=expiry then return -2 end; " +
            "if redis.call('HGET',KEYS[1],'consumed')=='1' then return -1 end; " +
            "if redis.call('HGET',KEYS[1],'codeHash')~=ARGV[4] then " +
            "local n=redis.call('HINCRBY',KEYS[1],'failedAttempts',1); if n>=5 then redis.call('HSET',KEYS[1],'consumed','1'); redis.call('HDEL',KEYS[1],'codeHash'); end; return -1 end; " +
            "redis.call('HSET',KEYS[1],'consumed','1'); redis.call('HDEL',KEYS[1],'codeHash'); return 1";
    private static final DefaultRedisScript<Long> RATE_LIMIT_SCRIPT = new DefaultRedisScript<>(RATE_LIMIT_LUA, Long.class);
    private static final DefaultRedisScript<Long> CREATE_OTP_SCRIPT = new DefaultRedisScript<>(CREATE_OTP_LUA, Long.class);
    private static final DefaultRedisScript<Long> CONSUME_OTP_SCRIPT = new DefaultRedisScript<>(CONSUME_OTP_LUA, Long.class);
    private static final DefaultRedisScript<Long> CONSUME_BOUND_SCRIPT = new DefaultRedisScript<>(
            "if redis.call('EXISTS',KEYS[1])==0 then return -2 end; " +
            "if redis.call('HGET',KEYS[1],'phoneHash')~=ARGV[1] or redis.call('HGET',KEYS[1],'scene')~=ARGV[2] then return -1 end; " +
            "if redis.call('HGET',KEYS[1],'consumed')=='1' then if redis.call('HGET',KEYS[1],'boundOperation')==ARGV[5] and redis.call('HGET',KEYS[1],'boundProof')==ARGV[4] then return 1 end; return -1 end; " +
            "if tonumber(ARGV[3])>=tonumber(redis.call('HGET',KEYS[1],'expiresAt') or '0') then return -2 end; " +
            "if redis.call('HGET',KEYS[1],'codeHash')~=ARGV[4] then local n=redis.call('HINCRBY',KEYS[1],'failedAttempts',1); if n>=5 then redis.call('HSET',KEYS[1],'consumed','1'); redis.call('HDEL',KEYS[1],'codeHash'); end; return -1 end; " +
            "redis.call('HSET',KEYS[1],'consumed','1','boundOperation',ARGV[5],'boundProof',ARGV[4]); redis.call('HDEL',KEYS[1],'codeHash'); return 1",Long.class);
    private static final List<String> ALLOWED_SCENES = List.of("REGISTER", "LOGIN", "RESET_PASSWORD", "CHANGE_PHONE",
            "PAYMENT_PASSWORD", "BIND_WECHAT", "ACTIVATE_MERCHANT");

    private final StringRedisTemplate redis;
    private final CaptchaService captchaService;
    private final SmsSender sender;
    private final String hmacSecret;

    public SmsCodeService(StringRedisTemplate redis, CaptchaService captchaService, SmsSender sender,
                          @Value("${morrow.auth.sms.hmac-key:}") String hmacSecret) {
        this.redis = redis;
        this.captchaService = captchaService;
        this.sender = sender;
        this.hmacSecret = hmacSecret;
    }

    public SendOutcome send(SmsSendRequest request, String clientIp) {
        if (request == null) throw ApiV1Exception.fieldError("VALIDATION_FAILED", "body", "请求体不能为空");
        if (!request.getUnknownFields().isEmpty()) field(request.getUnknownFields().get(0), "请求包含未定义字段");
        validatePhone(request.getPhone());
        if (request.getScene() == null || !ALLOWED_SCENES.contains(request.getScene())) field("scene", "scene不在接口允许范围内");
        if (request.getCaptchaVerification() == null || request.getCaptchaVerification().isBlank()
                || request.getCaptchaVerification().length() > 4096) field("captchaVerification", "请完成图形验证");
        ensureHmacConfigured();
        if (!sender.isAvailableFor(request.getPhone())) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        // Verify before claiming rate-limit slots so arbitrary invalid proofs cannot exhaust a phone's quota.
        consumeCaptchaProof(request.getCaptchaVerification());

        Long rate;
        try {
            rate = redis.execute(RATE_LIMIT_SCRIPT, rateKeys(request.getPhone(), request.getScene(), clientIp, hmacSecret),
                    "60", "3600", "86400", "5", "10", "30", "100");
        }
        catch (RuntimeException exception) { throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE"); }
        if (rate == null) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        if (rate != 1L) throw ApiV1Exception.rejected("SMS_RATE_LIMITED");

        String requestId = UUID.randomUUID().toString().replace("-", "");
        String code = String.format(Locale.ROOT, "%06d", RANDOM.nextInt(1_000_000));
        long expiresAt = Instant.now().plusSeconds(OTP_TTL_SECONDS).getEpochSecond();
        try {
            Long created = redis.execute(CREATE_OTP_SCRIPT, List.of(otpKey(requestId)), digest("phone:" + request.getPhone(), hmacSecret),
                    request.getScene(), codeHash(request.getPhone(), request.getScene(), requestId, code),
                    Long.toString(expiresAt), Long.toString(OTP_TOMBSTONE_TTL_SECONDS));
            if (created == null || created != 1L) throw new IllegalStateException("OTP state was not created");
            sender.send(request.getPhone(), code, requestId);
        }
        catch (RuntimeException exception) {
            // Preserve the OTP record on a provider timeout: dispatch may have succeeded,
            // so the caller must treat the result as unknown and use the same requestId if known.
            throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        }
        return new SendOutcome(new SmsSendResult(requestId, 60, 600), sender.mode());
    }

    /** Internal Feign entry; only the auth service consumes codes, never a browser-provided identity. */
    public void consume(SmsCodeConsumeRequest request) {
        if (request == null) throw ApiV1Exception.rejected("SMS_CODE_INVALID");
        validatePhone(request.getPhone());
        if (request.getScene() == null || !ALLOWED_SCENES.contains(request.getScene())) throw ApiV1Exception.rejected("SMS_CODE_INVALID");
        if (request.getRequestId() == null || !request.getRequestId().matches("^[A-Za-z0-9_-]{1,80}$")
                || request.getCode() == null || !request.getCode().matches("^[0-9]{6}$")) {
            throw ApiV1Exception.rejected("SMS_CODE_INVALID");
        }
        ensureHmacConfigured();
        Long result;
        try {
            result = redis.execute(CONSUME_OTP_SCRIPT, List.of(otpKey(request.getRequestId())),
                    digest("phone:" + request.getPhone(), hmacSecret), request.getScene(), Long.toString(Instant.now().getEpochSecond()),
                    codeHash(request.getPhone(), request.getScene(), request.getRequestId(), request.getCode()));
        }
        catch (RuntimeException exception) { throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE"); }
        if (result == null) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        if (result == -2L) throw ApiV1Exception.rejected("SMS_CODE_EXPIRED");
        if (result != 1L) throw ApiV1Exception.rejected("SMS_CODE_INVALID");
    }

    private void consumeCaptchaProof(String proof) {
        String consumedKey = "morrow:auth:captcha:proof-consumed:" + digest("captcha-proof:" + proof, hmacSecret);
        Boolean first;
        try { first = redis.opsForValue().setIfAbsent(consumedKey, "1", 10, TimeUnit.MINUTES); }
        catch (RuntimeException exception) { throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE"); }
        if (first == null) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        if (!Boolean.TRUE.equals(first)) throw ApiV1Exception.rejected("CAPTCHA_INVALID");
        try {
            CaptchaVO captchaVO = new CaptchaVO();
            captchaVO.setCaptchaType("blockPuzzle");
            captchaVO.setCaptchaVerification(proof);
            ResponseModel response = captchaService.verification(captchaVO);
            if (response == null || !response.isSuccess()) throw ApiV1Exception.rejected("CAPTCHA_INVALID");
        }
        catch (ApiV1Exception exception) { throw exception; }
        catch (RuntimeException exception) { throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE"); }
    }
    /** Only the same authenticated activation intent can recover a consumed OTP after a DB rollback. */
    public void consumeForMerchantActivation(SmsCodeConsumeRequest request,String operationHmac) {
        if(request==null || !"ACTIVATE_MERCHANT".equals(request.getScene()) || operationHmac==null || !operationHmac.matches("[a-f0-9]{64}"))throw ApiV1Exception.rejected("SMS_CODE_INVALID");
        consumeBound(request,operationHmac);
    }
    public void consumeForBoundIntent(SmsCodeConsumeRequest request,String operationHmac){
        if(request==null || !("CHANGE_PHONE".equals(request.getScene()) || "BIND_WECHAT".equals(request.getScene())) || operationHmac==null || !operationHmac.matches("[a-f0-9]{64}"))throw ApiV1Exception.rejected("SMS_CODE_INVALID");
        consumeBound(request,operationHmac);
    }
    private void consumeBound(SmsCodeConsumeRequest request,String operationHmac){
        validatePhone(request.getPhone());ensureHmacConfigured();
        if(request.getRequestId()==null || !request.getRequestId().matches("[A-Za-z0-9_-]{1,80}") || request.getCode()==null || !request.getCode().matches("[0-9]{6}"))throw ApiV1Exception.rejected("SMS_CODE_INVALID");
        Long result;try{result=redis.execute(CONSUME_BOUND_SCRIPT,List.of(otpKey(request.getRequestId())),digest("phone:"+request.getPhone(),hmacSecret),request.getScene(),Long.toString(Instant.now().getEpochSecond()),codeHash(request.getPhone(),request.getScene(),request.getRequestId(),request.getCode()),operationHmac);}catch(RuntimeException unavailable){throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");}
        if(result==null)throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");if(result==-2L)throw ApiV1Exception.rejected("SMS_CODE_EXPIRED");if(result!=1L)throw ApiV1Exception.rejected("SMS_CODE_INVALID");
    }
    public String activationDigest(String request){ensureHmacConfigured();return digest("merchant-activation:"+request,hmacSecret);}

    static List<String> rateKeys(String phone, String scene, String clientIp, String hmacSecret) {
        String phoneHash = digest("phone:" + phone, hmacSecret);
        String ipHash = digest("ip:" + (clientIp == null || clientIp.isBlank() ? "unknown" : clientIp), hmacSecret);
        // The cooldown is phone-wide: rotating scenes must not bypass the one-send-per-minute rule.
        return List.of("morrow:auth:sms:phone:" + phoneHash + ":cooldown",
                "morrow:auth:sms:phone:" + phoneHash + ":hour",
                "morrow:auth:sms:phone:" + phoneHash + ":day",
                "morrow:auth:sms:ip:" + ipHash + ":hour",
                "morrow:auth:sms:ip:" + ipHash + ":day");
    }

    private String codeHash(String phone, String scene, String requestId, String code) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(hmacSecret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return java.util.HexFormat.of().formatHex(mac.doFinal((phone + "\n" + scene + "\n" + requestId + "\n" + code)
                    .getBytes(StandardCharsets.UTF_8)));
        }
        catch (Exception exception) { throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE"); }
    }

    private static String digest(String value, String secret) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return java.util.HexFormat.of().formatHex(mac.doFinal(value.getBytes(StandardCharsets.UTF_8)));
        }
        catch (Exception exception) { throw new IllegalStateException("SHA-256 unavailable"); }
    }

    private void ensureHmacConfigured() {
        if (hmacSecret == null || hmacSecret.length() < 32) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
    }

    private void validatePhone(String phone) {
        if (!PrincipalUtil.isMobile(phone)) field("phone", "手机号格式不正确");
    }

    private String otpKey(String requestId) { return "morrow:auth:sms:request:" + requestId; }
    private void field(String name, String message) { throw ApiV1Exception.fieldError("VALIDATION_FAILED", name, message); }

    public record SendOutcome(SmsSendResult result, String mode) { }
}
