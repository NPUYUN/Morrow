package com.mall4j.cloud.auth.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.api.auth.vo.TokenInfoVO;
import com.mall4j.cloud.api.rbac.dto.ClearUserPermissionsCacheDTO;
import com.mall4j.cloud.api.rbac.feign.PermissionFeignClient;
import com.mall4j.cloud.auth.dto.SmsCodeConsumeRequest;
import com.mall4j.cloud.auth.service.ConsumerLoginIssuer;
import com.mall4j.cloud.auth.mapper.AuthAccountMapper;
import com.mall4j.cloud.auth.service.SmsCodeService;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.util.BeanUtil;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.web.bind.annotation.*;
import java.util.*;
import static com.mall4j.cloud.common.util.BusinessInput.*;

@RestController
public class SmsLoginController {
    private final SmsCodeService sms;
    private final AuthAccountMapper accounts;
    private final ConsumerLoginIssuer issuer;
    private final PermissionFeignClient permissions;
    private final StringRedisTemplate redis;
    @Value("${mall4cloud.auth.login.require-https:true}") private boolean requireHttps;
    private static final DefaultRedisScript<Long> RATE=new DefaultRedisScript<>("local n=redis.call('INCR',KEYS[1]);if n==1 then redis.call('EXPIRE',KEYS[1],60) end;return n",Long.class);
    public SmsLoginController(SmsCodeService sms,AuthAccountMapper accounts,ConsumerLoginIssuer issuer,PermissionFeignClient permissions,StringRedisTemplate redis) {
        this.sms=sms;this.accounts=accounts;this.issuer=issuer;this.permissions=permissions;this.redis=redis;
    }
    @PostMapping("/ua/sms/login")
    public ServerResponseEntity<TokenInfoVO> login(@RequestBody JsonNode body,HttpServletRequest request) {
        if(requireHttps && !request.isSecure() && !"https".equalsIgnoreCase(request.getHeader("X-Forwarded-Proto"))) throw ApiV1Exception.rejected("FORBIDDEN");
        fields(body,Set.of("phone","smsRequestId","code"),"phone","smsRequestId","code");
        String phone=text(body,"phone",11,11),requestId=text(body,"smsRequestId",16,128),code=text(body,"code",6,6);
        if(!phone.matches("1[3-9][0-9]{9}") || !code.matches("[0-9]{6}")) throw field("body","手机号或验证码格式无效");
        String principalHash=hash(phone);
        try {
            Long rate=redis.execute(RATE,List.of("morrow:auth:sms-login:rate:"+hash(principalHash+"|"+SmsController.trustedClientAddress(request))));
            if(rate==null) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
            if(rate>30) throw ApiV1Exception.rejected("RATE_LIMITED");
            if(Boolean.TRUE.equals(redis.hasKey("auth:login:locked:0:"+principalHash))) throw ApiV1Exception.rejected("ACCOUNT_LOCKED");
        } catch(ApiV1Exception ex) { throw ex; }
        catch(RuntimeException ex) { throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE"); }
        var proof=new SmsCodeConsumeRequest();proof.setPhone(phone);proof.setRequestId(requestId);proof.setCode(code);proof.setScene("LOGIN");sms.consume(proof);
        var account=accounts.getAuthAccountInVerifyByInputUserName(2,phone,0);
        if(account==null || account.getUserId()==null || account.getUid()==null || !Integer.valueOf(0).equals(account.getSysType())) throw ApiV1Exception.rejected("ACCOUNT_NOT_FOUND");
        if(!Integer.valueOf(1).equals(account.getStatus())) throw ApiV1Exception.rejected("ACCOUNT_DISABLED");
        var identity=BeanUtil.map(account,UserInfoInTokenBO.class);
        var clear=new ClearUserPermissionsCacheDTO();clear.setUserId(identity.getUserId());clear.setSysType(0);
        var response=permissions.clearUserPermissionsCache(clear);
        if(response==null || !response.isSuccess()) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        return ServerResponseEntity.success(issuer.issue(identity, request));
    }
    private String hash(String value) {
        try {return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8)));}
        catch(Exception ex) {throw new IllegalStateException(ex);}
    }
}
