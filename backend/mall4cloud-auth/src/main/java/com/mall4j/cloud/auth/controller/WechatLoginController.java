package com.mall4j.cloud.auth.controller;
import com.fasterxml.jackson.databind.JsonNode;
import com.mall4j.cloud.auth.service.WechatIdentityService;
import com.mall4j.cloud.auth.service.ConsumerLoginIssuer;
import com.mall4j.cloud.api.rbac.feign.PermissionFeignClient;
import com.mall4j.cloud.api.rbac.dto.ClearUserPermissionsCacheDTO;
import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.response.v1.*;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.util.List;
@RestController
public class WechatLoginController {
    private final WechatIdentityService service;private final ConsumerLoginIssuer issuer;private final PermissionFeignClient permissions;
    @Value("${mall4cloud.auth.login.require-https:true}") private boolean requireHttps;
    public WechatLoginController(WechatIdentityService service,ConsumerLoginIssuer issuer,PermissionFeignClient permissions){this.service=service;this.issuer=issuer;this.permissions=permissions;}
    private void transport(HttpServletRequest request){if(requireHttps && !request.isSecure() && !"https".equalsIgnoreCase(request.getHeader("X-Forwarded-Proto")))throw ApiV1Exception.rejected("FORBIDDEN");}
    @PostMapping("/ua/wechat/login") public Object login(@RequestBody JsonNode input,HttpServletRequest request){transport(request);var result=service.login(input,SmsController.trustedClientAddress(request));if(result.ticket()!=null)return ResponseEntity.status(403).body(new ApiError("PHONE_BIND_REQUIRED","请验证手机号完成微信绑定",null,ApiContractSupport.requestId(request),new ApiErrorDetails(List.of(),List.of(),false,"REJECTED",null,result.ticket())));return token(result.identity(),request);}
    @PostMapping("/ua/wechat/bind-phone") public Object bind(@RequestBody JsonNode input,@RequestHeader(value="Idempotency-Key",required=false) String key,HttpServletRequest request){transport(request);return token(service.bind(input,key,SmsController.trustedClientAddress(request)),request);}
    private Object token(UserInfoInTokenBO identity,HttpServletRequest request){var clear=new ClearUserPermissionsCacheDTO();clear.setUserId(identity.getUserId());clear.setSysType(0);var response=permissions.clearUserPermissionsCache(clear);if(response==null || !response.isSuccess())throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");return ServerResponseEntity.success(issuer.issue(identity,request));}
}
